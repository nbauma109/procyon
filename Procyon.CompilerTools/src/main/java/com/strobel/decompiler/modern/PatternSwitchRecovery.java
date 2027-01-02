/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

/** Matches a method which only returns a switch over type and record patterns,
 * in the exact shape javac or ECJ gives it. Every instruction and record accessor
 * must be accounted for; anything else keeps the literal bootstrap lowering.
 */
final class PatternSwitchRecovery implements Opcodes {
    /** A binding: the instruction which stores it, and its type. */
    static final class Binding {
        final VarInsnNode store;
        final Type type;

        Binding(final VarInsnNode store, final Type type) {
            this.store = store;
            this.type = type;
        }
    }

    static final class Case {
        /** Null for the default label. */
        Type type;
        /** The binding of a type pattern, or those of the record components. */
        Binding variable;
        List<Binding> components;
        /** Instruction range of the guard's operands, and the jump taken when it holds. */
        int guardStart, guardJump = -1;
        /** ECJ jumps when the guard fails rather than when it holds. */
        boolean negatedGuard;
        /** Instruction range of the result. */
        int bodyStart, bodyEnd;
    }

    /** The selector expression is the instructions before this one. */
    int selectorEnd;
    final List<Case> cases = new ArrayList<>();

    private final MethodNode method;
    private final BlockBuilder graph;
    private final JavaTypeNames names;
    private final Set<MethodInsnNode> accessors = Collections.newSetFromMap(new IdentityHashMap<>());
    private Set<MethodInsnNode> protectedAccessors;
    private int index, loop, selectorSlot, restartSlot = -1, join;
    /** ECJ keeps the restart index on the operand stack instead of in a local. */
    private boolean ecj;

    private PatternSwitchRecovery(final MethodNode method, final BlockBuilder graph, final JavaTypeNames names) {
        this.method = method;
        this.graph = graph;
        this.names = names;
    }

    static PatternSwitchRecovery recognize(final MethodNode method, final BlockBuilder graph, final JavaTypeNames names,
                                           final Set<MethodInsnNode> protectedAccessors) {
        final PatternSwitchRecovery result = new PatternSwitchRecovery(method, graph, names);
        result.protectedAccessors = protectedAccessors;
        return result.match() ? result : null;
    }

    private boolean match() {
        final List<AbstractInsnNode> code = graph.code;
        int dispatch = -1;
        for (int i = 0; i < code.size() && dispatch < 0; i++)
            if (code.get(i) instanceof InvokeDynamicInsnNode &&
                PatternSwitchLowering.isSwitch((InvokeDynamicInsnNode) code.get(i))) dispatch = i;
        // javac: [dup, requireNonNull, pop] astore t; iconst_0; istore r; aload t; iload r; indy; tableswitch
        // ECJ:   [dup, requireNonNull, pop] astore t; aload t; iconst_0; indy; tableswitch
        if (dispatch < 7 || dispatch + 1 >= code.size() || !(code.get(dispatch + 1) instanceof TableSwitchInsnNode))
            return false;
        final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) code.get(dispatch);
        if (!"typeSwitch".equals(indy.name)) return false;
        for (final Object label : indy.bsmArgs)
            if (!(label instanceof Type) || ((Type) label).getSort() != Type.OBJECT) return false;
        PatternSwitchLowering.selectorType(indy, names);
        ecj = opcode(dispatch - 1) == ICONST_0;
        // The instruction after the selector is stored, then the loop begins.
        final int stored;
        if (ecj) {
            loop = dispatch;
            selectorSlot = variable(dispatch - 2, ALOAD);
            stored = dispatch - 3;
        }
        else {
            loop = dispatch - 2;
            selectorSlot = variable(loop, ALOAD);
            restartSlot = variable(loop + 1, ILOAD);
            if (restartSlot < 0 || variable(loop - 1, ISTORE) != restartSlot || opcode(loop - 2) != ICONST_0)
                return false;
            stored = loop - 3;
        }
        selectorEnd = stored - 3;
        if (selectorSlot < 0 || variable(stored, ASTORE) != selectorSlot || opcode(stored - 1) != POP ||
            !invokes(stored - 2, INVOKESTATIC, "java/util/Objects", "requireNonNull") || opcode(selectorEnd) != DUP)
            return false;

        final TableSwitchInsnNode table = (TableSwitchInsnNode) code.get(dispatch + 1);
        if (table.min != 0 || table.labels.size() != indy.bsmArgs.length) return false;
        final int otherwise = start(graph.blockTarget(table.dflt));
        final TreeMap<Integer, Integer> segments = new TreeMap<>();
        for (int i = 0; i < table.labels.size(); i++)
            if (segments.put(start(graph.blockTarget(table.labels.get(i))), i) != null) return false;
        if (segments.put(otherwise, -1) != null) return false;

        join = returnIndex();
        if (join < 0) return false;
        index = dispatch + 2;
        for (final Map.Entry<Integer, Integer> segment : segments.entrySet()) {
            if (segment.getKey() != index) return false;
            final int label = segment.getValue();
            if (label < 0 && mismatch()) continue;
            final Case next = new Case();
            if (label >= 0 && !pattern(next, (Type) indy.bsmArgs[label], label)) return false;
            if (!body(next)) return false;
            cases.add(next);
        }
        // The exception handlers of the accessors were already moved onto the calls.
        return index == join && join == code.size() - 1 && method.tryCatchBlocks.isEmpty() &&
            accessors.size() == protectedAccessors.size() && protectedAccessors.containsAll(accessors);
    }

    /** The only return, which ends the switch. Handlers follow it. */
    private int returnIndex() {
        int found = -1;
        for (int i = 0; i < graph.code.size(); i++) {
            final int op = opcode(i);
            if (op >= IRETURN && op <= RETURN) {
                if (found >= 0 || op == RETURN) return -1;
                found = i;
            }
        }
        return found;
    }

    /** {@code throw new MatchException(null, null)}, which javac adds to exhaustive switches. */
    private boolean mismatch() {
        if (index + 5 >= join || opcode(index) != NEW ||
            !"java/lang/MatchException".equals(((TypeInsnNode) graph.code.get(index)).desc) ||
            opcode(index + 1) != DUP || opcode(index + 2) != ACONST_NULL || opcode(index + 3) != ACONST_NULL ||
            opcode(index + 4) != INVOKESPECIAL || opcode(index + 5) != ATHROW) return false;
        index += 6;
        return true;
    }

    private boolean pattern(final Case next, final Type type, final int label) {
        next.type = type;
        if (index + 3 >= join || variable(index, ALOAD) != selectorSlot || opcode(index + 1) != CHECKCAST ||
            !((TypeInsnNode) graph.code.get(index + 1)).desc.equals(type.getInternalName())) return false;
        final List<RecordComponentNode> components = names.recordComponents(type.getInternalName());
        if (ecj && variable(index + 2, ASTORE) < 0) {
            index += 2;
            return components != null && !components.isEmpty() && deconstructStack(next, type, components) &&
                guard(next, label);
        }
        if (variable(index + 2, ASTORE) < 0) return false;
        final VarInsnNode bound = (VarInsnNode) graph.code.get(index + 2);
        index += 3;
        if (!ecj && components != null && !components.isEmpty() && variable(index, ALOAD) == bound.var &&
            index + 2 < join && opcode(index + 2) >= ISTORE && opcode(index + 2) <= ASTORE) {
            if (!deconstruct(next, type, bound.var, components, label)) return false;
        }
        else next.variable = new Binding(bound, type);
        return guard(next, label);
    }

    private boolean deconstruct(final Case next, final Type type, final int record,
                                final List<RecordComponentNode> components, final int label) {
        next.components = new ArrayList<>();
        int failure = -1;
        for (final RecordComponentNode component : components) {
            final Type componentType = Type.getType(component.descriptor);
            if (component.signature != null || index + 7 >= join || variable(index, ALOAD) != record ||
                !invokes(index + 1, INVOKEVIRTUAL, type.getInternalName(), component.name) ||
                !((MethodInsnNode) graph.code.get(index + 1)).desc.equals("()" + component.descriptor))
                return false;
            accessors.add((MethodInsnNode) graph.code.get(index + 1));
            final int store = componentType.getOpcode(ISTORE), load = componentType.getOpcode(ILOAD);
            final int temporary = variable(index + 2, store);
            if (temporary < 0 || variable(index + 3, load) != temporary || variable(index + 4, store) < 0)
                return false;
            if (opcode(index + 5) != ICONST_1 || opcode(index + 6) != IFEQ) {
                // Before javac 23 an unconditional component is bound directly.
                next.components.add(new Binding((VarInsnNode) graph.code.get(index + 4), componentType));
                index += 5;
                continue;
            }
            if (index + 9 >= join || variable(index + 7, load) != temporary || variable(index + 8, store) < 0)
                return false;
            final int target = jump(index + 6);
            if (failure >= 0 && failure != target) return false;
            failure = target;
            next.components.add(new Binding((VarInsnNode) graph.code.get(index + 8), componentType));
            index += 9;
        }
        if (failure < 0) return true;
        // goto S; failure: restart; S:
        if (opcode(index) != GOTO || failure != index + 1 || !restart(index + 1, label) || jump(index) != index + 4)
            return false;
        index += 4;
        return true;
    }

    /** ECJ calls the accessors on the cast value, which it duplicates for all
     * but the last, and stores each result straight into its binding. */
    private boolean deconstructStack(final Case next, final Type type, final List<RecordComponentNode> components) {
        next.components = new ArrayList<>();
        for (int i = 0; i < components.size(); i++) {
            final RecordComponentNode component = components.get(i);
            final Type componentType = Type.getType(component.descriptor);
            if (i + 1 < components.size() && opcode(index++) != DUP) return false;
            if (component.signature != null || index + 2 >= join ||
                !invokes(index, INVOKEVIRTUAL, type.getInternalName(), component.name) ||
                !((MethodInsnNode) graph.code.get(index)).desc.equals("()" + component.descriptor) ||
                variable(index + 1, componentType.getOpcode(ISTORE)) < 0) return false;
            accessors.add((MethodInsnNode) graph.code.get(index));
            next.components.add(new Binding((VarInsnNode) graph.code.get(index + 1), componentType));
            index += 2;
        }
        return true;
    }

    private boolean restart(final int at, final int label) {
        if (at + 2 >= join || opcode(at + 2) != GOTO || jump(at + 2) != loop ||
            (ecj ? variable(at, ALOAD) != selectorSlot : variable(at + 1, ISTORE) != restartSlot)) return false;
        final AbstractInsnNode value = graph.code.get(ecj ? at + 1 : at);
        final int op = value.getOpcode();
        final int constant = op >= ICONST_0 && op <= ICONST_5 ? op - ICONST_0 :
            op == BIPUSH || op == SIPUSH ? ((IntInsnNode) value).operand : -1;
        return constant == label + 1;
    }

    private boolean guard(final Case next, final int label) {
        for (int i = index; i < join; i++) {
            if (!(graph.code.get(i) instanceof JumpInsnNode)) continue;
            // ECJ: IF failed; GOTO body; failed: restart; body:
            final int failure = ecj ? i + 2 : i + 1;
            if (opcode(i) == GOTO || ecj && (opcode(i + 1) != GOTO || jump(i) != failure || jump(i + 1) != i + 5) ||
                !restart(failure, label) || !ecj && jump(i) != i + 4) return true;
            next.guardStart = index;
            next.guardJump = i;
            next.negatedGuard = ecj;
            index = failure + 3;
            return true;
        }
        return true;
    }

    /** A straight line which ends at the shared return. */
    private boolean body(final Case next) {
        next.bodyStart = index;
        for (int i = index; i < join; i++) {
            if (graph.code.get(i) instanceof JumpInsnNode) {
                if (opcode(i) != GOTO || jump(i) != join) return false;
                next.bodyEnd = i;
                index = i + 1;
                return next.bodyEnd > next.bodyStart;
            }
        }
        next.bodyEnd = join;
        index = join;
        return next.bodyEnd > next.bodyStart;
    }

    private int opcode(final int at) { return at >= 0 && at < graph.code.size() ? graph.code.get(at).getOpcode() : -1; }

    private int variable(final int at, final int opcode) {
        return opcode(at) == opcode && graph.code.get(at) instanceof VarInsnNode ?
            ((VarInsnNode) graph.code.get(at)).var : -1;
    }

    private boolean invokes(final int at, final int opcode, final String owner, final String name) {
        if (opcode(at) != opcode) return false;
        final MethodInsnNode call = (MethodInsnNode) graph.code.get(at);
        return owner.equals(call.owner) && name.equals(call.name);
    }

    private int jump(final int at) { return start(graph.blockTarget((JumpInsnNode) graph.code.get(at))); }

    private int boundary(final LabelNode label) { return start(graph.blockBoundary(label)); }

    private int start(final int block) { return block == graph.starts.size() ? graph.code.size() : graph.starts.get(block); }
}
