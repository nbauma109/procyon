/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.*;

/** Restores source switches from the compiler lowerings of string and enum
 * selectors. Only complete, exact shapes are recognized; anything else keeps
 * its literal integer dispatch.
 */
final class SwitchRecovery implements Opcodes {
    /** A recognized switch: its source labels and the blocks they select. */
    static final class Rewrite {
        /** Label text to target block, in source order of the labels. */
        final Map<String, Integer> targets = new LinkedHashMap<>();
        int defaultTarget;
        /** The labels are string values, not constant names. */
        boolean strings;
    }

    /** Instructions whose value the recognized switch does not use. */
    final Set<Integer> skipped = new HashSet<>();
    /** Blocks which only take part in a string dispatch. */
    final Set<Integer> removed = new HashSet<>();
    /** Recognized switches, by the block which ends in the dispatch. */
    final Map<Integer, Rewrite> rewrites = new HashMap<>();

    private final BlockBuilder graph;
    private final JavaTypeNames names;

    private SwitchRecovery(final BlockBuilder graph, final JavaTypeNames names) {
        this.graph = graph;
        this.names = names;
    }

    static SwitchRecovery recognize(final BlockBuilder graph, final JavaTypeNames names) {
        final SwitchRecovery result = new SwitchRecovery(graph, names);
        for (int block = 0; block < graph.starts.size(); block++) {
            if (result.removed.contains(block)) continue;
            final int last = graph.end(block) - 1;
            final AbstractInsnNode instruction = graph.code.get(last);
            if (!(instruction instanceof TableSwitchInsnNode) && !(instruction instanceof LookupSwitchInsnNode)) continue;
            if (!result.string(block, last)) result.enumeration(block, last);
        }
        return result;
    }

    private Map<Integer, Integer> cases(final int block) {
        final AbstractInsnNode instruction = graph.code.get(graph.end(block) - 1);
        final Map<Integer, Integer> result = new LinkedHashMap<>();
        if (instruction instanceof TableSwitchInsnNode) {
            final TableSwitchInsnNode table = (TableSwitchInsnNode) instruction;
            final int missing = graph.blockTarget(table.dflt);
            for (int i = 0; i < table.labels.size(); i++) {
                final int target = graph.blockTarget(table.labels.get(i));
                // Gaps in a table are not source labels.
                if (target != missing) result.put(table.min + i, target);
            }
        }
        else {
            final LookupSwitchInsnNode lookup = (LookupSwitchInsnNode) instruction;
            for (int i = 0; i < lookup.labels.size(); i++)
                result.put(lookup.keys.get(i), graph.blockTarget(lookup.labels.get(i)));
        }
        return result;
    }

    private int defaultTarget(final int block) {
        final AbstractInsnNode instruction = graph.code.get(graph.end(block) - 1);
        return graph.blockTarget(instruction instanceof TableSwitchInsnNode ?
            ((TableSwitchInsnNode) instruction).dflt : ((LookupSwitchInsnNode) instruction).dflt);
    }

    /* Enum selectors. */

    private boolean enumeration(final int block, final int last) {
        final int start = graph.starts.get(block);
        final Map<Integer, String> constants;
        final List<Integer> lowering = new ArrayList<>();
        if (last - 1 >= start && graph.code.get(last - 1).getOpcode() == IALOAD) {
            if (last - 2 < start || !(ordinal(graph.code.get(last - 2)) != null)) return false;
            final String enumType = ordinal(graph.code.get(last - 2));
            int table = -1;
            for (int i = last - 3; i >= start && table < 0; i--)
                if (names.enumSwitchTable(graph.code.get(i))) table = i;
            if (table < 0) return false;
            constants = names.enumSwitchConstants(graph.code.get(table), enumType);
            lowering.add(table);
            lowering.add(last - 2);
            lowering.add(last - 1);
        }
        else {
            if (last - 1 < start || ordinal(graph.code.get(last - 1)) == null) return false;
            constants = names.enumOrdinals(ordinal(graph.code.get(last - 1)));
            lowering.add(last - 1);
        }
        if (constants == null) return false;
        final Map<Integer, Integer> cases = cases(block);
        if (cases.isEmpty() || !constants.keySet().containsAll(cases.keySet())) return false;
        final Rewrite rewrite = new Rewrite();
        rewrite.defaultTarget = defaultTarget(block);
        for (final Map.Entry<Integer, Integer> entry : cases.entrySet())
            rewrite.targets.put(constants.get(entry.getKey()), entry.getValue());
        skipped.addAll(lowering);
        rewrites.put(block, rewrite);
        return true;
    }

    private static String ordinal(final AbstractInsnNode instruction) {
        if (instruction.getOpcode() != INVOKEVIRTUAL) return null;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return "ordinal".equals(call.name) && "()I".equals(call.desc) ? call.owner : null;
    }

    /* String selectors. */

    private boolean string(final int block, final int last) {
        final int start = graph.starts.get(block);
        if (last - 1 < start || !invokes(graph.code.get(last - 1), "java/lang/String", "hashCode", "()I")) return false;
        final boolean indexed = last - 5 >= start && variable(last - 2, ALOAD) >= 0 && variable(last - 3, ISTORE) >= 0 &&
            graph.code.get(last - 4).getOpcode() == ICONST_M1 && variable(last - 5, ASTORE) == variable(last - 2, ALOAD);
        final int selector, index;
        final List<Integer> lowering = new ArrayList<>();
        if (indexed) {
            selector = variable(last - 2, ALOAD);
            index = variable(last - 3, ISTORE);
            for (int i = last - 5; i < last; i++) lowering.add(i);
        }
        else {
            if (last - 3 < start || variable(last - 2, ASTORE) < 0 || graph.code.get(last - 3).getOpcode() != DUP)
                return false;
            selector = variable(last - 2, ASTORE);
            index = -1;
            for (int i = last - 3; i < last; i++) lowering.add(i);
        }
        final Set<Integer> dispatch = new LinkedHashSet<>();
        final int missing = resolve(defaultTarget(block), dispatch);
        final Map<String, Integer> matches = new LinkedHashMap<>();
        for (final Map.Entry<Integer, Integer> entry : cases(block).entrySet()) {
            int test = entry.getValue();
            do {
                if (!dispatch.add(test) || graph.end(test) - graph.starts.get(test) != 4) return false;
                final int at = graph.starts.get(test);
                final int jump = graph.code.get(at + 3).getOpcode();
                if (variable(at, ALOAD) != selector || graph.code.get(at + 1).getOpcode() != LDC ||
                    !(((LdcInsnNode) graph.code.get(at + 1)).cst instanceof String) ||
                    !invokes(graph.code.get(at + 2), "java/lang/String", "equals", "(Ljava/lang/Object;)Z") ||
                    jump != IFEQ && jump != IFNE) return false;
                final String text = (String) ((LdcInsnNode) graph.code.get(at + 1)).cst;
                if (text.hashCode() != entry.getKey()) return false;
                final int jumped = graph.blockTarget((JumpInsnNode) graph.code.get(at + 3));
                final int equal = jump == IFNE ? jumped : test + 1, unequal = jump == IFNE ? test + 1 : jumped;
                if (matches.put(text, equal) != null) return false;
                test = resolve(unequal, dispatch);
            }
            while (test != missing);
        }
        if (matches.isEmpty()) return false;
        final Rewrite rewrite = new Rewrite();
        if (indexed) {
            if (!indexedTargets(rewrite, matches, dispatch, index, missing)) return false;
        }
        else {
            rewrite.defaultTarget = missing;
            rewrite.targets.putAll(matches);
        }
        rewrite.strings = true;
        dispatch.removeAll(rewrite.targets.values());
        dispatch.remove(rewrite.defaultTarget);
        if (dispatch.contains(block) || !isolated(block, dispatch) ||
            !dead(rewrite, selector) || index >= 0 && !dead(rewrite, index)) return false;
        skipped.addAll(lowering);
        removed.addAll(dispatch);
        rewrites.put(block, rewrite);
        return true;
    }

    /** javac selects a position in a first switch and dispatches it in a second. */
    private boolean indexedTargets(final Rewrite rewrite, final Map<String, Integer> matches,
                                   final Set<Integer> dispatch, final int index, final int join) {
        final TreeMap<Integer, String> positions = new TreeMap<>();
        for (final Map.Entry<String, Integer> match : matches.entrySet()) {
            final int at = graph.starts.get(match.getValue()), size = graph.end(match.getValue()) - at;
            if (size < 2 || size > 3 || variable(at + 1, ISTORE) != index ||
                size == 3 && (graph.code.get(at + 2).getOpcode() != GOTO ||
                    graph.blockTarget((JumpInsnNode) graph.code.get(at + 2)) != join) ||
                size == 2 && match.getValue() + 1 != join) return false;
            final Integer position = integer(graph.code.get(at));
            if (position == null || positions.put(position, match.getKey()) != null) return false;
            dispatch.add(match.getValue());
        }
        final int at = graph.starts.get(join);
        if (graph.end(join) - at != 2 || variable(at, ILOAD) != index) return false;
        final AbstractInsnNode second = graph.code.get(at + 1);
        if (!(second instanceof TableSwitchInsnNode) && !(second instanceof LookupSwitchInsnNode)) return false;
        dispatch.add(join);
        final Map<Integer, Integer> cases = cases(join);
        rewrite.defaultTarget = defaultTarget(join);
        if (!positions.keySet().containsAll(cases.keySet())) return false;
        for (final Map.Entry<Integer, String> position : positions.entrySet())
            rewrite.targets.put(position.getValue(), cases.getOrDefault(position.getKey(), rewrite.defaultTarget));
        return true;
    }

    /** Follow blocks which hold nothing but a jump. */
    private int resolve(int block, final Set<Integer> dispatch) {
        final Set<Integer> seen = new HashSet<>();
        while (seen.add(block) && graph.end(block) - graph.starts.get(block) == 1 &&
            graph.code.get(graph.starts.get(block)).getOpcode() == GOTO) {
            dispatch.add(block);
            block = graph.blockTarget((JumpInsnNode) graph.code.get(graph.starts.get(block)));
        }
        return block;
    }

    /** No other code may enter the removed dispatch. */
    private boolean isolated(final int head, final Set<Integer> dispatch) {
        for (int block = 0; block < graph.starts.size(); block++) {
            if (block == head || dispatch.contains(block)) continue;
            for (final int successor : successors(block))
                if (dispatch.contains(successor)) return false;
        }
        return true;
    }

    /** The temporary which the dispatch assigned must not be read afterwards. */
    private boolean dead(final Rewrite rewrite, final int slot) {
        final Deque<Integer> work = new ArrayDeque<>(rewrite.targets.values());
        work.add(rewrite.defaultTarget);
        final Set<Integer> seen = new HashSet<>();
        blocks:
        while (!work.isEmpty()) {
            final int block = work.pop();
            if (!seen.add(block)) continue;
            for (int i = graph.starts.get(block); i < graph.end(block); i++) {
                final AbstractInsnNode instruction = graph.code.get(i);
                if (instruction instanceof IincInsnNode && ((IincInsnNode) instruction).var == slot) return false;
                if (instruction instanceof VarInsnNode && ((VarInsnNode) instruction).var == slot) {
                    if (instruction.getOpcode() >= ISTORE && instruction.getOpcode() <= ASTORE) continue blocks;
                    return false;
                }
            }
            for (final int successor : successors(block)) work.add(successor);
        }
        return true;
    }

    private List<Integer> successors(final int block) {
        final AbstractInsnNode last = graph.code.get(graph.end(block) - 1);
        final List<Integer> result = new ArrayList<>();
        if (last instanceof TableSwitchInsnNode || last instanceof LookupSwitchInsnNode) {
            result.addAll(cases(block).values());
            result.add(defaultTarget(block));
            return result;
        }
        if (last instanceof JumpInsnNode) result.add(graph.blockTarget((JumpInsnNode) last));
        if (last.getOpcode() != GOTO && !BlockBuilder.terminal(last.getOpcode()) && block + 1 < graph.starts.size())
            result.add(block + 1);
        return result;
    }

    private int variable(final int index, final int opcode) {
        final AbstractInsnNode instruction = graph.code.get(index);
        return instruction instanceof VarInsnNode && instruction.getOpcode() == opcode ?
            ((VarInsnNode) instruction).var : -1;
    }

    private static boolean invokes(final AbstractInsnNode instruction, final String owner, final String name,
                                   final String descriptor) {
        if (instruction.getOpcode() != INVOKEVIRTUAL) return false;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return owner.equals(call.owner) && name.equals(call.name) && descriptor.equals(call.desc);
    }

    private static Integer integer(final AbstractInsnNode instruction) {
        final int opcode = instruction.getOpcode();
        if (opcode >= ICONST_M1 && opcode <= ICONST_5) return opcode - ICONST_0;
        if (opcode == BIPUSH || opcode == SIPUSH) return ((IntInsnNode) instruction).operand;
        if (opcode == LDC && ((LdcInsnNode) instruction).cst instanceof Integer)
            return (Integer) ((LdcInsnNode) instruction).cst;
        return null;
    }
}
