/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import javax.lang.model.SourceVersion;
import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Source local variables, as recorded by the compiler's debug tables. They
 * are used only when every load is reached solely by stores to its own
 * variable; otherwise the method keeps one carrier per JVM slot.
 */
final class LocalNames {
    /** One debug table entry, in ordinals of the real instructions. */
    static final class Range {
        final int slot, start, end;
        final String name, desc, signature;

        Range(final int slot, final String name, final String desc, final String signature,
              final int start, final int end) {
            this.signature = signature;
            this.slot = slot;
            this.name = name;
            this.desc = desc;
            this.start = start;
            this.end = end;
        }
    }

    static final class Variable {
        final int slot;
        final Type type;
        String name;
        /** The generic signature every debug entry agrees on, or null. */
        String signature;

        Variable(final int slot, final String name, final Type type) {
            this.slot = slot;
            this.name = name;
            this.type = type;
        }
    }

    /** The variable of each resolved load, store and increment. */
    final Map<AbstractInsnNode, Variable> accesses = new IdentityHashMap<>();
    /** The variables which are method parameters, by slot. */
    final Map<Integer, Variable> parameters = new HashMap<>();

    static LocalNames of(final MethodNode method, final List<Range> ranges, final Set<String> reserved) {
        final LocalNames result = new LocalNames();
        if (ranges == null || !result.resolve(method, ranges, reserved)) {
            result.accesses.clear();
            result.parameters.clear();
        }
        return result;
    }

    private boolean resolve(final MethodNode method, final List<Range> ranges, final Set<String> reserved) {
        final Set<Integer> argumentSlots = new HashSet<>();
        int slot = (method.access & ACC_STATIC) != 0 ? 0 : 1;
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            argumentSlots.add(slot);
            slot += type.getSize();
        }
        final Map<String, Variable> variables = new LinkedHashMap<>();
        final Map<Range, Variable> byRange = new IdentityHashMap<>();
        final Set<String> taken = new HashSet<>();
        for (final Range range : ranges) {
            if ((method.access & ACC_STATIC) == 0 && range.slot == 0) continue;
            final String key = range.slot + " " + range.name + " " + range.desc;
            Variable variable = variables.get(key);
            if (variable == null) {
                if (!usable(range.name, reserved)) return false;
                String name = range.name;
                for (int i = 2; !taken.add(name); i++) name = range.name + "_" + i;
                variables.put(key, variable = new Variable(range.slot, name, Type.getType(range.desc)));
                variable.signature = range.signature;
            }
            else if (!java.util.Objects.equals(variable.signature, range.signature)) variable.signature = null;
            byRange.put(range, variable);
            if (range.start == 0 && argumentSlots.contains(range.slot)) parameters.put(range.slot, variable);
        }
        int ordinal = 0;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() < 0) continue;
            final int at = ordinal++;
            if (!(instruction instanceof VarInsnNode) && !(instruction instanceof IincInsnNode)) continue;
            final int index = index(instruction);
            Range found = null;
            // A store which begins a lifetime precedes the range.
            if (instruction.getOpcode() >= ISTORE && instruction.getOpcode() <= ASTORE)
                for (final Range range : ranges)
                    if (range.slot == index && range.start == at + 1) found = range;
            if (found == null)
                for (final Range range : ranges)
                    if (range.slot == index && range.start <= at && at < range.end) found = range;
            if (found != null && byRange.containsKey(found)) accesses.put(instruction, byRange.get(found));
        }
        return consistent(method);
    }

    private static boolean usable(final String name, final Set<String> reserved) {
        return !reserved.contains(name) && SourceVersion.isIdentifier(name) && !SourceVersion.isKeyword(name) &&
            !name.matches("v\\d+_\\w+|t\\d+|s\\d+_\\d+|caught\\d+|lambdaArg\\d+|procyon.*");
    }

    private static int index(final AbstractInsnNode instruction) {
        return instruction instanceof VarInsnNode ? ((VarInsnNode) instruction).var : ((IincInsnNode) instruction).var;
    }

    /** Reaching definitions: the marker object stands for an unresolved store. */
    private boolean consistent(final MethodNode method) {
        final Object unresolved = new Object();
        final AbstractInsnNode[] code = method.instructions.toArray();
        final List<Map<Integer, Set<Object>>> states = new ArrayList<>(Collections.nCopies(code.length, null));
        final Map<Integer, Set<Object>> entry = new HashMap<>();
        int slot = 0;
        if ((method.access & ACC_STATIC) == 0) entry.put(slot++, Collections.singleton(unresolved));
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            final Variable parameter = parameters.get(slot);
            entry.put(slot, Collections.singleton(parameter == null ? unresolved : parameter));
            slot += type.getSize();
        }
        final Deque<Integer> work = new ArrayDeque<>();
        if (code.length == 0) return false;
        states.set(0, entry);
        work.add(0);
        while (!work.isEmpty()) {
            final int at = work.remove();
            final AbstractInsnNode instruction = code[at];
            Map<Integer, Set<Object>> state = states.get(at);
            final int opcode = instruction.getOpcode();
            if (opcode >= ISTORE && opcode <= ASTORE || opcode == IINC) {
                state = new HashMap<>(state);
                final Variable variable = accesses.get(instruction);
                state.put(index(instruction), Collections.singleton(variable == null ? unresolved : variable));
            }
            final List<LabelNode> targets = new ArrayList<>();
            if (instruction instanceof JumpInsnNode) targets.add(((JumpInsnNode) instruction).label);
            if (instruction instanceof TableSwitchInsnNode) {
                targets.addAll(((TableSwitchInsnNode) instruction).labels);
                targets.add(((TableSwitchInsnNode) instruction).dflt);
            }
            if (instruction instanceof LookupSwitchInsnNode) {
                targets.addAll(((LookupSwitchInsnNode) instruction).labels);
                targets.add(((LookupSwitchInsnNode) instruction).dflt);
            }
            final List<Integer> successors = new ArrayList<>();
            for (final LabelNode target : targets) successors.add(method.instructions.indexOf(target));
            if (opcode != GOTO && opcode != TABLESWITCH && opcode != LOOKUPSWITCH && opcode != ATHROW &&
                !(opcode >= IRETURN && opcode <= RETURN) && at + 1 < code.length) successors.add(at + 1);
            for (final TryCatchBlockNode block : method.tryCatchBlocks)
                if (at >= method.instructions.indexOf(block.start) && at < method.instructions.indexOf(block.end))
                    successors.add(method.instructions.indexOf(block.handler));
            for (final int next : successors) {
                Map<Integer, Set<Object>> merged = states.get(next);
                boolean changed = merged == null;
                merged = merged == null ? new HashMap<>() : new HashMap<>(merged);
                // A handler sees the values from before the instruction.
                final boolean handler = method.tryCatchBlocks.stream()
                    .anyMatch(block -> method.instructions.indexOf(block.handler) == next);
                for (final Map.Entry<Integer, Set<Object>> value : (handler ? states.get(at) : state).entrySet()) {
                    final Set<Object> union = new HashSet<>(merged.getOrDefault(value.getKey(), Collections.emptySet()));
                    if (union.addAll(value.getValue())) {
                        merged.put(value.getKey(), union);
                        changed = true;
                    }
                }
                if (changed) {
                    states.set(next, merged);
                    work.add(next);
                }
            }
        }
        for (int at = 0; at < code.length; at++) {
            final int opcode = code[at].getOpcode();
            if (states.get(at) == null || !(opcode >= ILOAD && opcode <= ALOAD || opcode == IINC)) continue;
            final Variable variable = accesses.get(code[at]);
            for (final Object definition : states.get(at).getOrDefault(index(code[at]), Collections.emptySet()))
                if (definition != (variable == null ? unresolved : variable)) return false;
        }
        return true;
    }
}
