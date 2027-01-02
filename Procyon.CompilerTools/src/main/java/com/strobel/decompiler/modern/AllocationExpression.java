/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/**
 * A straight-line NEW/DUP allocation with simple arguments, optionally
 * containing an isolated constant-valued conditional diamond. Every branch
 * must remain inside that argument; no handlers or alternate entries may
 * cross the expression's interior.
 */
final class AllocationExpression {
    static final class Diamond {
        final int index, taken, notTaken;
        Diamond(final int index, final int taken, final int notTaken) {
            this.index = index;
            this.taken = taken;
            this.notTaken = notTaken;
        }
    }

    final int start, constructor;
    final Map<Integer, Diamond> diamonds;

    private AllocationExpression(final int start, final int constructor, final Map<Integer, Diamond> diamonds) {
        this.start = start;
        this.constructor = constructor;
        this.diamonds = diamonds;
    }

    static List<AllocationExpression> recognize(final MethodNode method, final BlockBuilder graph) {
        final List<AllocationExpression> result = new ArrayList<>();
        final Map<Integer, List<Integer>> entries = new HashMap<>();
        final Set<Integer> exceptionBoundaries = new HashSet<>();
        for (int i = 0; i < graph.code.size(); i++) {
            final AbstractInsnNode insn = graph.code.get(i);
            if (insn instanceof JumpInsnNode)
                addEntry(entries, graph.instructionBoundary(((JumpInsnNode) insn).label), i);
            else if (insn instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                addEntry(entries, graph.instructionBoundary(sw.dflt), i);
                for (final LabelNode label : sw.labels) addEntry(entries, graph.instructionBoundary(label), i);
            }
            else if (insn instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                addEntry(entries, graph.instructionBoundary(sw.dflt), i);
                for (final LabelNode label : sw.labels) addEntry(entries, graph.instructionBoundary(label), i);
            }
        }
        for (final TryCatchBlockNode h : method.tryCatchBlocks) {
            exceptionBoundaries.add(graph.instructionBoundary(h.start));
            exceptionBoundaries.add(graph.instructionBoundary(h.end));
            exceptionBoundaries.add(graph.instructionBoundary(h.handler));
        }
        for (int i = 0; i + 2 < graph.code.size(); i++) {
            if (graph.code.get(i).getOpcode() != NEW || graph.code.get(i + 1).getOpcode() != DUP) continue;
            final AllocationExpression allocation = recognizeAt(graph, i, entries, exceptionBoundaries);
            if (allocation != null) {
                result.add(allocation);
                i = allocation.constructor;
            }
        }
        return result;
    }

    private static AllocationExpression recognizeAt(final BlockBuilder graph, final int start,
                                                     final Map<Integer, List<Integer>> entries,
                                                     final Set<Integer> exceptionBoundaries) {
        final String owner = ((TypeInsnNode) graph.code.get(start)).desc;
        final Map<Integer, Diamond> diamonds = new LinkedHashMap<>();
        if (exceptionBoundaries.contains(start + 1) || entries.containsKey(start + 1)) return null;
        int count = 0;
        for (int i = start + 2; i < graph.code.size(); i++) {
            if (exceptionBoundaries.contains(i) || entries.containsKey(i) &&
                !diamonds.containsKey(i - 4)) return null;
            final AbstractInsnNode insn = graph.code.get(i);
            final int op = insn.getOpcode();
            if (op == INVOKESPECIAL && insn instanceof MethodInsnNode) {
                final MethodInsnNode call = (MethodInsnNode) insn;
                return owner.equals(call.owner) && "<init>".equals(call.name) &&
                    Type.getArgumentTypes(call.desc).length == count ?
                    new AllocationExpression(start, i, diamonds) : null;
            }
            if (op >= ACONST_NULL && op <= LDC || op >= ILOAD && op <= ALOAD) {
                count++;
                continue;
            }
            final int operands = op >= IFEQ && op <= IFLE || op == IFNULL || op == IFNONNULL ? 1 :
                op >= IF_ICMPEQ && op <= IF_ACMPNE ? 2 : 0;
            if (operands == 0 || count < operands || i + 4 >= graph.code.size()) return null;
            final Diamond diamond = diamond(graph, i, entries, exceptionBoundaries);
            if (diamond == null) return null;
            diamonds.put(i, diamond);
            count = count - operands + 1;
            i += 3;
        }
        return null;
    }

    private static Diamond diamond(final BlockBuilder graph, final int i,
                                   final Map<Integer, List<Integer>> entries, final Set<Integer> boundaries) {
        final List<AbstractInsnNode> code = graph.code;
        if (!(code.get(i) instanceof JumpInsnNode) ||
            graph.instructionBoundary(((JumpInsnNode) code.get(i)).label) != i + 3 ||
            code.get(i + 2).getOpcode() != GOTO ||
            graph.instructionBoundary(((JumpInsnNode) code.get(i + 2)).label) != i + 4)
            return null;
        final int whenFalse = code.get(i + 1).getOpcode(), whenTrue = code.get(i + 3).getOpcode();
        if (whenFalse < ICONST_M1 || whenFalse > ICONST_5 ||
            whenTrue < ICONST_M1 || whenTrue > ICONST_5) return null;
        for (int interior = i + 1; interior <= i + 4; interior++) {
            if (boundaries.contains(interior)) return null;
            final List<Integer> incoming = entries.getOrDefault(interior, Collections.emptyList());
            final List<Integer> expected = interior == i + 3 ? Collections.singletonList(i) :
                interior == i + 4 ? Collections.singletonList(i + 2) : Collections.emptyList();
            if (!incoming.equals(expected)) return null;
        }
        return new Diamond(i, whenTrue - ICONST_0, whenFalse - ICONST_0);
    }

    private static void addEntry(final Map<Integer, List<Integer>> entries, final int target, final int source) {
        entries.computeIfAbsent(target, key -> new ArrayList<>()).add(source);
    }
}
