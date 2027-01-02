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
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

import java.util.*;
import java.util.function.IntPredicate;

import static org.objectweb.asm.Opcodes.*;

/**
 * Contracts isolated typed exception regions from the inside out. Original
 * block identities and exception-table ordering survive each contraction.
 * A replacement must have uniform protection by every remaining handler:
 * otherwise moving the handler body into an enclosing try could change
 * which exceptions are intercepted.
 */
final class TypedExceptionStructurer {
    private final NavigableMap<Integer, ILFunction.Block> blocks;
    private final Set<Integer> erasedCleanup;
    private final List<Region> regions = new ArrayList<>();
    private final int exit;
    private final JavaTypeNames names;
    private final BlockBuilder graph;

    TypedExceptionStructurer(final List<ILFunction.Block> original, final MethodNode method,
                              final BlockBuilder graph, final List<List<ILFunction.Expression>> stacks,
                              final JavaTypeNames names) {
        this(MixedExceptionRegions.activeBlocks(original), original.size(), method.tryCatchBlocks,
            graph, stacks, names, Collections.emptySet());
    }

    /** Instructions which are no longer part of the source. */
    private IntPredicate ignored = i -> false;

    TypedExceptionStructurer ignoring(final IntPredicate instructions) {
        ignored = instructions;
        return this;
    }

    TypedExceptionStructurer(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit,
                              final List<TryCatchBlockNode> entries, final BlockBuilder graph,
                              final List<List<ILFunction.Expression>> stacks, final JavaTypeNames names,
                              final Set<Integer> erasedCleanup) {
        this.blocks = blocks;
        this.exit = exit;
        this.names = names;
        this.graph = graph;
        this.erasedCleanup = erasedCleanup;
        final Map<Integer, List<Range>> handlers = new LinkedHashMap<>();
        for (int order = 0; order < entries.size(); order++) {
            final TryCatchBlockNode entry = entries.get(order);
            final int start = graph.blockBoundary(entry.start), end = graph.blockBoundary(entry.end);
            final int target = graph.blockTarget(entry.handler);
            if (entry.type == null || start >= end || end > target ||
                !empty(entry.visibleTypeAnnotations) || !empty(entry.invisibleTypeAnnotations) ||
                stacks.get(target).size() != 1)
                throw unsupported("annotated, catch-all or noncontiguous handler");
            final ILFunction.Expression slot = stacks.get(target).get(0);
            if (!Type.getObjectType(entry.type).equals(slot.type()))
                throw unsupported("handler stack type");
            handlers.computeIfAbsent(target, key -> new ArrayList<>()).add(new Range(start, end, order, slot));
        }

        // Compilers split outer protected ranges around inner return
        // instructions. Joining gaps containing only local loads, immediate
        // constants and returns introduces no throwing evaluation, and
        // original table priority is retained.
        final List<Range> merged = new ArrayList<>();
        for (final Map.Entry<Integer, List<Range>> entry : handlers.entrySet()) {
            final int target = entry.getKey();
            final List<Range> ranges = entry.getValue();
            ranges.sort(Comparator.comparingInt(r -> r.start));
            final Range first = ranges.get(0);
            int end = first.end, firstOrder = first.firstOrder, lastOrder = first.lastOrder;
            for (int i = 1; i < ranges.size(); i++) {
                final Range range = ranges.get(i);
                if (range.start < end || !first.slot.type().equals(range.slot.type()) || !nonthrowingReturnGap(end, range.start))
                    throw unsupported("shared handler outside return-only ranges");
                end = range.end;
                firstOrder = Math.min(firstOrder, range.firstOrder);
                lastOrder = Math.max(lastOrder, range.lastOrder);
            }
            if (ranges.size() > 1 && nonthrowingReturnGap(end, target)) end = target;
            merged.add(new Range(first.start, end, firstOrder, lastOrder, target, first.slot));
        }
        merged.sort(Comparator.comparingInt(r -> r.firstOrder));
        for (final Range range : merged) {
            Region region = null;
            for (final Region candidate : regions)
                if (candidate.start == range.start && candidate.end == range.end) { region = candidate; break; }
            if (region == null) {
                region = new Region(range.start, range.end, range.firstOrder);
                regions.add(region);
            }
            for (final Handler other : region.handlers)
                if (other.slot.type().equals(range.slot.type())) throw unsupported("duplicate catch type");
            // If ranges were split, their orders must not interleave with another
            // catch register on the same effective protected range.
            if (!region.handlers.isEmpty() && range.firstOrder <= region.lastOrder)
                throw unsupported("interleaved handler priority");
            region.handlers.add(new Handler(range.target, range.slot));
            region.lastOrder = range.lastOrder;
        }
    }

    /** The returns which follow a protected range, ahead of any jump over the catches. */
    private int pastReturns(final int from, final int to) {
        int end = from;
        while (end < to) {
            final Integer next = blocks.higherKey(end);
            if (next == null || next > to || !nonthrowingReturnGap(end, next)) break;
            final int last = graph.code.get(graph.end(end) - 1).getOpcode();
            if (last < IRETURN || last > RETURN) break;
            end = next;
        }
        return end;
    }

    private boolean nonthrowingReturnGap(final int from, final int to) {
        for (int b = from; b < to; b++) {
            if (!blocks.containsKey(b) || erasedCleanup.contains(b)) continue;
            for (int i = graph.starts.get(b); i < graph.end(b); i++) {
                if (ignored.test(i)) continue;
                final int opcode = graph.code.get(i).getOpcode();
                if (!(opcode >= ACONST_NULL && opcode <= DCONST_1 ||
                      opcode == BIPUSH || opcode == SIPUSH ||
                      opcode >= ILOAD && opcode <= ALOAD ||
                      opcode >= IRETURN && opcode <= RETURN)) return false;
            }
        }
        return true;
    }

    List<ILFunction.Statement> structure() {
        contractAll();
        return slice(0, exit, -1, -1);
    }

    /** Replace every protected region by one block holding its statement. */
    void contractAll() {
        while (!regions.isEmpty()) {
            boolean changed = false;
            for (final Iterator<Region> iterator = regions.iterator(); iterator.hasNext();) {
                if (contract(iterator.next())) {
                    iterator.remove();
                    changed = true;
                    break;
                }
            }
            if (!changed) throw unsupported("no isolated typed region with compatible protection");
        }
    }

    private boolean contract(final Region region) {
        final List<Handler> layout = new ArrayList<>(region.handlers);
        layout.sort(Comparator.comparingInt(h -> h.target));
        final int first = layout.get(0).target, last = layout.get(layout.size() - 1).target;
        if (!blocks.containsKey(region.start) || !blocks.containsKey(region.end)) return false;

        // Raw return instructions and nonthrowing operand preparation
        // outside the exception table may stay in the try. Otherwise only
        // an effect-free goto corridor can be elided; arbitrary outside
        // evaluation must not be protected.
        final boolean returnGap = region.end < first && nonthrowingReturnGap(region.end, first);
        final int bodyEnd = returnGap ? first : pastReturns(region.end, first);
        final NavigableMap<Integer, ILFunction.Block> corridor = blocks.subMap(bodyEnd, true, first, false);
        for (final ILFunction.Block b : corridor.values())
            if (!b.statements.isEmpty() || b.condition != null || b.switchValue != null || b.taken <= b.index)
                return false;

        // Discover the single normal continuation from the protected body
        // and corridor; terminal returns/throws have no normal edge.
        int join = -1;
        for (final ILFunction.Block b : blocks.subMap(region.start, true, first, false).values())
            for (final int target : b.successors(exit)) {
                if (target == exit || target >= region.start && target < first) continue;
                if (target <= last || join >= 0 && target != join) return false;
                join = target;
            }
        // A body which only returns or throws leaves the continuation to the
        // catches: the earlier ones jump to it and the last one falls into it.
        if (join < 0)
            for (final ILFunction.Block b : blocks.subMap(first, true, last, false).values())
                for (final int target : b.successors(exit)) {
                    if (target == exit || target <= last) continue;
                    if (join >= 0 && target != join) return false;
                    join = target;
                }
        if (join < 0) join = exit;
        for (final ILFunction.Block b : corridor.values())
            if (b.taken != join && !corridor.containsKey(b.taken)) return false;

        final Map<Integer, Integer> ends = new HashMap<>();
        int limit = -1;
        for (int i = 0; i < layout.size(); i++) {
            final int target = layout.get(i).target;
            final int bound = i + 1 < layout.size() ? layout.get(i + 1).target : join;
            final Set<Integer> members = new HashSet<>();
            final Deque<Integer> work = new ArrayDeque<>();
            work.add(target);
            int max = target;
            while (!work.isEmpty()) {
                final int node = work.removeFirst();
                if (node == join || node == exit || !members.add(node)) continue;
                if (node < target || node >= bound || !blocks.containsKey(node)) return false;
                max = Math.max(max, node);
                for (final int successor : blocks.get(node).successors(exit)) work.add(successor);
            }
            final Integer next = blocks.higherKey(max);
            final int end = next == null ? exit : next;
            if (end > bound || i + 1 < layout.size() && end != bound ||
                members.size() != blocks.subMap(target, true, end, false).size()) return false;
            ends.put(target, end);
            limit = end;
        }

        // Every external normal entry must enter at the protected start.
        // Every external normal exit must be the same continuation.
        for (final ILFunction.Block b : blocks.values()) {
            final boolean inside = b.index >= region.start && b.index < limit;
            for (final int target : b.successors(exit)) {
                final boolean targetInside = target >= region.start && target < limit;
                if (!inside && targetInside && target != region.start) return false;
                if (inside && !targetInside && target != join && target != exit) return false;
            }
        }

        // An enclosing region must cover the whole replacement, including
        // the inner handlers, and have lower exception-table priority.
        for (final Region other : regions) {
            if (other == region) continue;
            for (final Handler h : other.handlers)
                if (h.target >= region.start && h.target < limit) return false;
            final boolean overlap = other.start < limit && other.end > region.start;
            if (overlap && (other.start > region.start || other.end < limit || other.firstOrder <= region.lastOrder))
                return false;
        }

        final List<ILFunction.Statement> body;
        final List<ILFunction.CatchClause> clauses = new ArrayList<>();
        try {
            body = slice(region.start, bodyEnd, join, corridor.isEmpty() ? -1 : bodyEnd);
            // Emit catches in JVM table order, not physical bytecode order.
            for (final Handler handler : region.handlers) {
                final ILFunction.Expression exception = new ILFunction.Value(handler.slot.type(), "caught" + handler.target);
                final List<ILFunction.Statement> statements = new ArrayList<>();
                statements.add(new ILFunction.Assignment(handler.slot, exception));
                statements.addAll(slice(handler.target, ends.get(handler.target), join, -1));
                clauses.add(new ILFunction.CatchClause(statements, exception, names.javaType(exception.type())));
            }
        }
        catch (UnsupportedOperationException failure) { return false; }
        final ILFunction.Block replacement = new ILFunction.Block(region.start);
        replacement.statements.add(new ILFunction.TryCatch(body, clauses));
        replacement.taken = join == exit ? -1 : join;
        blocks.subMap(region.start, true, limit, false).clear();
        blocks.put(region.start, replacement);
        return true;
    }

    /** Renumber an isolated active interval and map its continuation to an empty sink. */
    private List<ILFunction.Statement> slice(final int start, final int end, final int join, final int alias) {
        return slice(blocks, start, end, join, alias);
    }

    static List<ILFunction.Statement> slice(final NavigableMap<Integer, ILFunction.Block> blocks,
                                             final int start, final int end, final int join, final int alias) {
        final NavigableMap<Integer, ILFunction.Block> members = blocks.subMap(start, true, end, false);
        final Map<Integer, Integer> indices = new HashMap<>();
        for (final int id : members.keySet()) indices.put(id, indices.size());
        final int size = indices.size();
        if (size == 0) return new ArrayList<>();
        if (join >= 0) indices.put(join, size);
        if (alias >= 0) indices.put(alias, size);
        final List<ILFunction.Block> result = new ArrayList<>();
        boolean sink = false;
        for (final ILFunction.Block b : members.values()) {
            final ILFunction.Block copy = new ILFunction.Block(indices.get(b.index));
            copy.statements.addAll(b.statements);
            copy.condition = b.condition;
            copy.switchValue = b.switchValue;
            copy.taken = map(indices, b.taken);
            copy.notTaken = map(indices, b.notTaken);
            if (b.switchValue != null) {
                copy.defaultTarget = map(indices, b.defaultTarget);
                for (final Map.Entry<Integer, Integer> c : b.cases.entrySet()) copy.cases.put(c.getKey(), map(indices, c.getValue()));
            }
            for (final int target : copy.successors(size + 1))
                if (target == size) sink = true;
            result.add(copy);
        }
        if (sink) result.add(new ILFunction.Block(size));
        return new ControlFlowStructurer(result).structure();
    }

    private static int map(final Map<Integer, Integer> indices, final int target) {
        if (target < 0) return target;
        final Integer index = indices.get(target);
        if (index == null) throw unsupported("nonlocal region edge");
        return index;
    }

    private static boolean empty(final List<?> list) { return list == null || list.isEmpty(); }
    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: overlapping exception handlers: " + reason);
    }

    private static final class Range {
        final int start, end, firstOrder, lastOrder, target;
        final ILFunction.Expression slot;
        Range(final int start, final int end, final int order, final ILFunction.Expression slot) {
            this(start, end, order, order, -1, slot);
        }
        Range(final int start, final int end, final int firstOrder, final int lastOrder, final int target,
              final ILFunction.Expression slot) {
            this.start = start;
            this.end = end;
            this.firstOrder = firstOrder;
            this.lastOrder = lastOrder;
            this.target = target;
            this.slot = slot;
        }
    }

    private static final class Region {
        final int start, end, firstOrder;
        int lastOrder;
        final List<Handler> handlers = new ArrayList<>();
        Region(final int start, final int end, final int firstOrder) {
            this.start = start;
            this.end = end;
            this.firstOrder = firstOrder;
            this.lastOrder = firstOrder;
        }
    }

    private static final class Handler {
        final int target;
        final ILFunction.Expression slot;
        Handler(final int target, final ILFunction.Expression slot) {
            this.target = target;
            this.slot = slot;
        }
    }
}
