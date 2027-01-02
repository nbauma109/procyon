/*
 * GuardedRegions.java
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

import java.util.*;

/** Blocks whose way out the compiler spells on every path and once more in a
 * catch-all handler. The subclasses recognize the spelling; here the handlers
 * are dropped and each body is wrapped in the statement it came from.
 */
abstract class GuardedRegions {
    static class Region {
        /** The first instruction of the body, of the handler, and after the handler. */
        final int start, handler, end;
        ILFunction.Block first, last;

        Region(final int start, final int handler, final int end) {
            this.start = start;
            this.handler = handler;
            this.end = end;
        }
    }

    /** Innermost first. */
    private final List<? extends Region> regions;
    /** Instructions which the statement stands for. */
    final Set<Integer> skipped = new HashSet<>();

    GuardedRegions(final List<? extends Region> regions) { this.regions = regions; }

    abstract ILFunction.Statement wrap(Region region, List<ILFunction.Statement> body);

    /** The index after the body of the outermost region. */
    final int bodyEnd() {
        return regions.get(regions.size() - 1).last.index + 1;
    }

    /** Rebuild what the bodies themselves protect, before they are wrapped. */
    void nested(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit) { }

    final boolean skips(final int instruction) { return skipped.contains(instruction); }

    /** The blocks of the handlers, which the source does not have. */
    final Set<Integer> handlerBlocks(final BlockBuilder graph) {
        final Set<Integer> result = new HashSet<>();
        for (int b = 0; b < graph.starts.size(); b++) {
            final int start = graph.starts.get(b);
            if (regions.stream().anyMatch(r -> start >= r.handler && start < r.end)) result.add(b);
        }
        return result;
    }

    /** Remember the blocks of each body, before the handlers are removed. */
    final void bind(final BlockBuilder graph, final List<ILFunction.Block> blocks) {
        final Set<Integer> removed = handlerBlocks(graph);
        for (final Region region : regions) {
            for (int b = 0; b < graph.starts.size(); b++) {
                final int start = graph.starts.get(b);
                if (start == region.start) region.first = blocks.get(b);
                if (start >= region.start && start < region.handler && !removed.contains(b)) region.last = blocks.get(b);
            }
            if (region.first == null || region.last == null) throw unsupported("body boundary");
        }
    }

    final List<ILFunction.Statement> structure(final List<ILFunction.Block> input) {
        final int exit = input.size();
        final NavigableMap<Integer, ILFunction.Block> blocks = new TreeMap<>();
        for (final ILFunction.Block block : input) blocks.put(block.index, block);
        nested(blocks, exit);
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
            replacement.statements.add(wrap(region, TypedExceptionStructurer.slice(blocks, start, end, join, -1)));
            replacement.taken = join;
            blocks.subMap(start, true, end, false).clear();
            blocks.put(start, replacement);
        }
        return TypedExceptionStructurer.slice(blocks, 0, exit, -1, -1);
    }

    static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: unsupported guarded block: " + reason);
    }
}
