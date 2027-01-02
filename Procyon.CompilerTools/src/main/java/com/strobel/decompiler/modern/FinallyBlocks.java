/*
 * FinallyBlocks.java
 *
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;

/** One {@code try}/{@code finally}, possibly with typed catches, whose cleanup is
 * straight-line code: javac and
 * ECJ copy it ahead of every way out of the protected body and into a catch-all
 * handler which rethrows. Anything else leaves the method unrecognized.
 */
final class FinallyBlocks extends GuardedRegions implements Opcodes {
    /** The instructions of the cleanup, as the handler holds them. */
    final int cleanup, length;

    private static BitSet coveredBy(final int from, final int to) {
        final BitSet range = new BitSet(to);
        range.set(from, to);
        return range;
    }

    /** The typed handlers, all of them inside the body. */
    final List<TryCatchBlockNode> catches;
    private BiConsumer<NavigableMap<Integer, ILFunction.Block>, Integer> rebuild;

    private FinallyBlocks(final Region region, final int length, final List<TryCatchBlockNode> catches) {
        super(Collections.singletonList(region));
        cleanup = region.handler + 1;
        this.length = length;
        this.catches = catches;
    }

    private List<ILFunction.Statement> statements;

    static FinallyBlocks recognize(final MethodNode method, final BlockBuilder graph) {
        if (method.tryCatchBlocks.isEmpty()) return null;
        final List<AbstractInsnNode> code = graph.code;
        final TryCatchBlockNode first = method.tryCatchBlocks.stream().filter(e -> e.type == null).findFirst()
            .orElse(null);
        if (first == null) return null;
        final int handler = graph.instructionBoundary(first.handler);
        int start = handler;
        for (final TryCatchBlockNode entry : method.tryCatchBlocks) {
            if (entry.type != null) continue;
            if (graph.instructionBoundary(entry.handler) != handler) return null;
            start = Math.min(start, graph.instructionBoundary(entry.start));
        }
        if (start == handler || code.get(handler).getOpcode() != ASTORE) return null;
        final int slot = ((VarInsnNode) code.get(handler)).var;
        int rethrow = handler + 1;
        while (rethrow + 1 < code.size() && !(code.get(rethrow).getOpcode() == ALOAD &&
               ((VarInsnNode) code.get(rethrow)).var == slot && code.get(rethrow + 1).getOpcode() == ATHROW)) {
            if (!straight(code.get(rethrow), slot)) return null;
            rethrow++;
        }
        final int length = rethrow - handler - 1;
        if (length == 0 || rethrow + 1 >= code.size()) return null;
        final BitSet covered = new BitSet(code.size());
        final List<TryCatchBlockNode> catches = new ArrayList<>();
        for (final TryCatchBlockNode entry : method.tryCatchBlocks) {
            final int from = graph.instructionBoundary(entry.start), to = graph.instructionBoundary(entry.end);
            if (entry.type != null) {
                // A catch belongs inside the body and ranks above the cleanup.
                final int target = graph.instructionBoundary(entry.handler);
                if (from < start || to > target || target >= handler || covered.intersects(coveredBy(from, to)))
                    return null;
                catches.add(entry);
                continue;
            }
            // javac also protects the store of the exception with its own handler,
            // and runs the range on into it after a catch which only throws.
            if (to > handler + 1 || from > handler) return null;
            covered.set(from, Math.min(to, handler));
        }
        final FinallyBlocks result = new FinallyBlocks(new Region(start, handler, rethrow + 2), length, catches);
        return result.validate(graph, covered, start, handler) ? result : null;
    }

    /** Every instruction of the body is protected, except the copies of the
     * cleanup and the way out which follows each of them. */
    private boolean validate(final BlockBuilder graph, final BitSet covered, final int start, final int handler) {
        final List<AbstractInsnNode> code = graph.code;
        final int last = code.get(handler - 1).getOpcode();
        if (last != GOTO && !BlockBuilder.terminal(last)) return false;
        for (int i = start; i < handler; i++) {
            final AbstractInsnNode instruction = code.get(i);
            if (covered.get(i)) {
                if (instruction.getOpcode() >= IRETURN && instruction.getOpcode() <= RETURN ||
                    leaves(graph, instruction, start, handler) && !continuesThroughCopy(graph, instruction, start,
                                                                                        handler)) return false;
                continue;
            }
            // Nothing can throw while a catch puts its exception aside.
            if (startsCatch(graph, i)) continue;
            if (i + length >= handler || !copies(code, i)) return false;
            for (int k = 0; k < length; k++) skipped.add(i + k);
            i += length;
            final int exit = code.get(i).getOpcode();
            if (exit == GOTO ? !leaves(graph, code.get(i), start, handler) : exit != RETURN) {
                // The returned value was kept aside while the cleanup ran.
                // ECJ returns a constant without keeping it aside.
                if (i + 1 >= handler || !returnsValue(code.get(i), code.get(i + 1).getOpcode())) return false;
                i++;
            }
        }
        return true;
    }

    /** ECJ puts the cleanup of the normal way out after the handler. */
    private boolean continuesThroughCopy(final BlockBuilder graph, final AbstractInsnNode instruction,
                                         final int start, final int handler) {
        if (!(instruction instanceof JumpInsnNode)) return false;
        final List<AbstractInsnNode> code = graph.code;
        final int target = graph.instructionBoundary(((JumpInsnNode) instruction).label);
        if (target < handler + length + 3 || target + length > code.size() || !copies(code, target) ||
            !BlockBuilder.terminal(code.get(target - 1).getOpcode())) return false;
        for (int i = 0; i < code.size(); i++)
            if ((i < start || i >= handler) && targets(graph, code.get(i)).anyMatch(t -> t == target)) return false;
        for (int k = 0; k < length; k++) skipped.add(target + k);
        return true;
    }

    private static boolean returnsValue(final AbstractInsnNode value, final int exit) {
        final int opcode = value.getOpcode();
        if (opcode >= ILOAD && opcode <= ALOAD) return exit == IRETURN + opcode - ILOAD;
        if (exit < IRETURN || exit > ARETURN) return false;
        if (opcode == LDC) return !(((LdcInsnNode) value).cst instanceof org.objectweb.asm.Type);
        return opcode >= ACONST_NULL && opcode <= SIPUSH;
    }

    private static IntStream targets(final BlockBuilder graph, final AbstractInsnNode instruction) {
        final List<LabelNode> targets = new ArrayList<>(SynchronizedRegions.switchTargets(instruction));
        if (instruction instanceof JumpInsnNode) targets.add(((JumpInsnNode) instruction).label);
        return targets.stream().mapToInt(graph::instructionBoundary);
    }

    private boolean startsCatch(final BlockBuilder graph, final int index) {
        final int opcode = graph.code.get(index).getOpcode();
        return (opcode == ASTORE || opcode == POP) &&
            catches.stream().anyMatch(c -> graph.instructionBoundary(c.handler) == index);
    }

    private static boolean leaves(final BlockBuilder graph, final AbstractInsnNode instruction, final int start,
                                  final int end) {
        return targets(graph, instruction).anyMatch(t -> t < start || t >= end);
    }

    private boolean copies(final List<AbstractInsnNode> code, final int from) {
        for (int k = 0; k < length; k++)
            if (!same(code.get(cleanup + k), code.get(from + k))) return false;
        return true;
    }

    /** Whether the instruction can be part of a cleanup without branches. */
    private static boolean straight(final AbstractInsnNode instruction, final int slot) {
        final int opcode = instruction.getOpcode();
        if (instruction instanceof VarInsnNode) return ((VarInsnNode) instruction).var != slot && opcode != RET;
        return !(instruction instanceof JumpInsnNode || instruction instanceof TableSwitchInsnNode ||
                 instruction instanceof LookupSwitchInsnNode || BlockBuilder.terminal(opcode) ||
                 opcode == MONITORENTER || opcode == MONITOREXIT);
    }

    private static boolean same(final AbstractInsnNode a, final AbstractInsnNode b) {
        if (a.getOpcode() != b.getOpcode()) return false;
        if (a instanceof VarInsnNode) return ((VarInsnNode) a).var == ((VarInsnNode) b).var;
        if (a instanceof IntInsnNode) return ((IntInsnNode) a).operand == ((IntInsnNode) b).operand;
        if (a instanceof LdcInsnNode) return ((LdcInsnNode) a).cst.equals(((LdcInsnNode) b).cst);
        if (a instanceof TypeInsnNode) return ((TypeInsnNode) a).desc.equals(((TypeInsnNode) b).desc);
        if (a instanceof IincInsnNode)
            return ((IincInsnNode) a).var == ((IincInsnNode) b).var && ((IincInsnNode) a).incr == ((IincInsnNode) b).incr;
        if (a instanceof FieldInsnNode) {
            final FieldInsnNode left = (FieldInsnNode) a, right = (FieldInsnNode) b;
            return left.owner.equals(right.owner) && left.name.equals(right.name) && left.desc.equals(right.desc);
        }
        if (a instanceof MethodInsnNode) {
            final MethodInsnNode left = (MethodInsnNode) a, right = (MethodInsnNode) b;
            return left.owner.equals(right.owner) && left.name.equals(right.name) && left.desc.equals(right.desc) &&
                left.itf == right.itf;
        }
        return a instanceof InsnNode;
    }

    /** The cleanup as read from the handler. */
    void cleanup(final List<ILFunction.Statement> read) { statements = read; }

    void catches(final BiConsumer<NavigableMap<Integer, ILFunction.Block>, Integer> structurer) {
        rebuild = structurer;
    }

    /** The copy ECJ leaves after the handler is empty now, so that the body
     * and its catches continue at one and the same block. */
    private void skipEmptiedContinuation(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit) {
        final int end = bodyEnd();
        final ILFunction.Block emptied = blocks.get(end);
        if (emptied == null || !emptied.statements.isEmpty() || emptied.condition != null ||
            emptied.switchValue != null || emptied.taken <= end) return;
        for (final ILFunction.Block block : blocks.headMap(end).values()) {
            if (block.taken == end) block.taken = emptied.taken;
            if (block.notTaken == end) block.notTaken = emptied.taken;
            if (block.defaultTarget == end) block.defaultTarget = emptied.taken;
            block.cases.replaceAll((key, target) -> target == end ? emptied.taken : target);
        }
        blocks.remove(end);
    }

    @Override void nested(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit) {
        if (catches.isEmpty()) return;
        skipEmptiedContinuation(blocks, exit);
        rebuild.accept(blocks, exit);    }

    @Override ILFunction.Statement wrap(final Region region, final List<ILFunction.Statement> body) {
        return new ILFunction.TryFinally(body, statements);
    }
}
