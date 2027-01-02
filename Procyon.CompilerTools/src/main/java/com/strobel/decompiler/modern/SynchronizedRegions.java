/*
 * SynchronizedRegions.java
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

/** {@code synchronized} blocks, as javac and ECJ lay them out: the lock is
 * copied to a slot of its own, every way out releases it, and one catch-all
 * handler per block releases it and rethrows. Any other use of a monitor, or
 * any other handler in the method, leaves the method unrecognized.
 */
final class SynchronizedRegions implements Opcodes {
    private static final class Region {
        final int enter, handler, end, slot;
        ILFunction.Expression lock;
        ILFunction.Block first, last;

        Region(final int enter, final int handler, final int end, final int slot) {
            this.enter = enter;
            this.handler = handler;
            this.end = end;
            this.slot = slot;
        }
    }

    private final List<Region> regions;
    /** Instructions which only serve the monitor. */
    private final Set<Integer> skipped = new HashSet<>();

    private SynchronizedRegions(final List<Region> regions) { this.regions = regions; }

    static SynchronizedRegions recognize(final MethodNode method, final BlockBuilder graph) {
        final List<AbstractInsnNode> code = graph.code;
        if (method.tryCatchBlocks.isEmpty() || code.stream().noneMatch(i -> i.getOpcode() == MONITORENTER))
            return null;
        final List<Region> regions = new ArrayList<>();
        final Set<Integer> handlers = new HashSet<>();
        for (int enter = 0; enter < code.size(); enter++) {
            if (code.get(enter).getOpcode() != MONITORENTER) continue;
            if (enter < 2 || code.get(enter - 1).getOpcode() != ASTORE || code.get(enter - 2).getOpcode() != DUP)
                return null;
            final Region region = region(method, graph, enter, ((VarInsnNode) code.get(enter - 1)).var);
            if (region == null || !handlers.add(region.handler)) return null;
            regions.add(region);
        }
        for (final TryCatchBlockNode entry : method.tryCatchBlocks)
            if (entry.type != null || !handlers.contains(graph.instructionBoundary(entry.handler))) return null;
        final SynchronizedRegions result = new SynchronizedRegions(regions);
        final Set<Integer> exits = new HashSet<>();
        for (final Region region : regions)
            if (!result.validate(method, graph, region, exits)) return null;
        for (int i = 0; i < code.size(); i++)
            if (code.get(i).getOpcode() == MONITOREXIT && !exits.contains(i)) return null;
        // Inner blocks are rebuilt before the ones which hold them.
        regions.sort(Comparator.comparingInt(r -> r.handler - r.enter));
        return result;
    }

    private static Region region(final MethodNode method, final BlockBuilder graph, final int enter, final int slot) {
        for (final TryCatchBlockNode entry : method.tryCatchBlocks) {
            if (graph.instructionBoundary(entry.start) != enter + 1) continue;
            final int handler = graph.instructionBoundary(entry.handler);
            final List<AbstractInsnNode> code = graph.code;
            // javac keeps the exception in a slot, ECJ leaves it on the stack.
            if (handler + 4 < code.size() && code.get(handler).getOpcode() == ASTORE &&
                releases(code, handler + 1, slot) && loads(code.get(handler + 3), ((VarInsnNode) code.get(handler)).var) &&
                code.get(handler + 4).getOpcode() == ATHROW)
                return new Region(enter, handler, handler + 5, slot);
            if (handler + 2 < code.size() && releases(code, handler, slot) && code.get(handler + 2).getOpcode() == ATHROW)
                return new Region(enter, handler, handler + 3, slot);
            return null;
        }
        return null;
    }

    private boolean validate(final MethodNode method, final BlockBuilder graph, final Region region,
                             final Set<Integer> exits) {
        final List<AbstractInsnNode> code = graph.code;
        final int start = region.enter + 1, handler = region.handler;
        final BitSet covered = new BitSet(code.size());
        boolean guarded = false;
        for (final TryCatchBlockNode entry : method.tryCatchBlocks) {
            if (graph.instructionBoundary(entry.handler) != handler) continue;
            final int from = graph.instructionBoundary(entry.start), to = graph.instructionBoundary(entry.end);
            if (from == handler && to <= region.end) guarded = true;
            else if (from >= start && to <= handler) covered.set(from, to);
            else return false;
        }
        if (!guarded) return false;
        final int last = code.get(handler - 1).getOpcode();
        if (last != GOTO && !BlockBuilder.terminal(last)) return false;
        for (int i = start; i < handler; i++) {
            final AbstractInsnNode instruction = code.get(i);
            final int opcode = instruction.getOpcode();
            final boolean returns = opcode >= IRETURN && opcode <= RETURN;
            // An inner block releases the outer locks outside its own range.
            final boolean outer = opcode == ALOAD && code.get(i + 1).getOpcode() == MONITOREXIT &&
                released(code, i, region.slot) ||
                opcode == MONITOREXIT && released(code, i - 1, region.slot);
            if (!covered.get(i) && !returns && opcode != GOTO && !outer) return false;
            if (instruction instanceof VarInsnNode && opcode >= ISTORE && opcode <= ASTORE &&
                ((VarInsnNode) instruction).var == region.slot) return false;
            if (returns && !released(code, i, region.slot)) return false;
            if (instruction instanceof JumpInsnNode) {
                final int target = graph.instructionBoundary(((JumpInsnNode) instruction).label);
                if ((target < start || target >= handler) &&
                    (opcode != GOTO || !released(code, i, region.slot))) return false;
            }
            for (final LabelNode label : switchTargets(instruction)) {
                final int target = graph.instructionBoundary(label);
                if (target < start || target >= handler) return false;
            }
            if (i + 1 < handler && releases(code, i, region.slot)) {
                if (!leaves(graph, i + 2, start, handler)) return false;
                exits.add(i + 1);
                skipped.add(i);
                skipped.add(i + 1);
            }
        }
        final int release = code.get(handler).getOpcode() == ASTORE ? handler + 2 : handler + 1;
        exits.add(release);
        skipped.add(region.enter - 2);
        skipped.add(region.enter - 1);
        return true;
    }

    private static List<LabelNode> switchTargets(final AbstractInsnNode instruction) {
        final List<LabelNode> targets = new ArrayList<>();
        if (instruction instanceof TableSwitchInsnNode) {
            targets.addAll(((TableSwitchInsnNode) instruction).labels);
            targets.add(((TableSwitchInsnNode) instruction).dflt);
        }
        else if (instruction instanceof LookupSwitchInsnNode) {
            targets.addAll(((LookupSwitchInsnNode) instruction).labels);
            targets.add(((LookupSwitchInsnNode) instruction).dflt);
        }
        return targets;
    }

    /** Whether only further releases stand between here and the way out. */
    private static boolean leaves(final BlockBuilder graph, int next, final int start, final int end) {
        final List<AbstractInsnNode> code = graph.code;
        while (next + 1 < code.size() && code.get(next).getOpcode() == ALOAD &&
               code.get(next + 1).getOpcode() == MONITOREXIT) next += 2;
        final int opcode = code.get(next).getOpcode();
        if (opcode >= IRETURN && opcode <= RETURN) return true;
        if (opcode != GOTO) return false;
        final int target = graph.instructionBoundary(((JumpInsnNode) code.get(next)).label);
        return target < start || target >= end;
    }

    /** Whether the releases just before this instruction include the lock in the slot. */
    private static boolean released(final List<AbstractInsnNode> code, int index, final int slot) {
        for (index -= 2; index >= 0 && code.get(index).getOpcode() == ALOAD &&
             code.get(index + 1).getOpcode() == MONITOREXIT; index -= 2)
            if (((VarInsnNode) code.get(index)).var == slot) return true;
        return false;
    }

    private static boolean releases(final List<AbstractInsnNode> code, final int index, final int slot) {
        return loads(code.get(index), slot) && code.get(index + 1).getOpcode() == MONITOREXIT;
    }

    private static boolean loads(final AbstractInsnNode instruction, final int slot) {
        return instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == slot;
    }

    boolean skips(final int instruction) { return skipped.contains(instruction); }

    boolean enters(final int instruction) {
        return regions.stream().anyMatch(r -> r.enter == instruction);
    }

    void lock(final int instruction, final ILFunction.Expression value) {
        if ("null".equals(value.render())) throw unsupported("null lock");
        for (final Region region : regions)
            if (region.enter == instruction) region.lock = value;
    }

    /** The blocks of the handlers, which the source does not have. */
    Set<Integer> handlerBlocks(final BlockBuilder graph) {
        final Set<Integer> result = new HashSet<>();
        for (int b = 0; b < graph.starts.size(); b++) {
            final int start = graph.starts.get(b);
            if (regions.stream().anyMatch(r -> start >= r.handler && start < r.end)) result.add(b);
        }
        return result;
    }

    /** Remember the blocks of each body, before the handlers are removed. */
    void bind(final BlockBuilder graph, final List<ILFunction.Block> blocks) {
        final Set<Integer> removed = handlerBlocks(graph);
        for (final Region region : regions) {
            for (int b = 0; b < graph.starts.size(); b++) {
                final int start = graph.starts.get(b);
                if (start == region.enter + 1) region.first = blocks.get(b);
                if (start > region.enter && start < region.handler && !removed.contains(b)) region.last = blocks.get(b);
            }
            if (region.first == null || region.last == null) throw unsupported("body boundary");
        }
    }

    List<ILFunction.Statement> structure(final List<ILFunction.Block> input) {
        final int exit = input.size();
        final NavigableMap<Integer, ILFunction.Block> blocks = new TreeMap<>();
        for (final ILFunction.Block block : input) blocks.put(block.index, block);
        for (final Region region : regions) {
            final int start = region.first.index, end = region.last.index + 1;
            int join = -1;
            for (final ILFunction.Block block : blocks.values()) {
                final boolean inside = block.index >= start && block.index < end;
                for (final int target : block.successors(exit)) {
                    final boolean targetInside = target >= start && target < end;
                    if (!inside && targetInside && target != start) throw unsupported("second entry");
                    if (inside && !targetInside && target != exit) {
                        if (join >= 0 && target != join) throw unsupported("more than one continuation");
                        join = target;
                    }
                }
            }
            final ILFunction.Block replacement = new ILFunction.Block(start);
            replacement.statements.add(new ILFunction.Synchronized(region.lock,
                TypedExceptionStructurer.slice(blocks, start, end, join, -1)));
            replacement.taken = join;
            blocks.subMap(start, true, end, false).clear();
            blocks.put(start, replacement);
        }
        return TypedExceptionStructurer.slice(blocks, 0, exit, -1, -1);
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: unsupported synchronized block: " + reason);
    }
}
