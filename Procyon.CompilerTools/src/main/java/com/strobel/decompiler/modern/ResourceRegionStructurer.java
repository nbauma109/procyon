/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import java.util.*;
import java.util.function.Function;

/**
 * Contract verified resource regions inside out while retaining original
 * block identities. The normal cleanup and exceptional cleanup may be
 * separated by code belonging to enclosing resources or a shared return.
 */
final class ResourceRegionStructurer {
    private final NavigableMap<Integer, ILFunction.Block> blocks;
    private final int exit;
    private final BlockBuilder graph;
    private final JavaTypeNames names;

    ResourceRegionStructurer(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit,
                             final BlockBuilder graph, final JavaTypeNames names) {
        this.blocks = blocks;
        this.exit = exit;
        this.graph = graph;
        this.names = names;
    }

    void contractAll(final List<ResourceRegion> recognized,
                     final Function<ResourceRegion, ILFunction.Expression> resource,
                     final Function<ResourceRegion, String> resourceName,
                     final List<MixedExceptionRegions.Protection> external) {
        final List<ResourceRegion> remaining = new ArrayList<>(recognized);
        while (!remaining.isEmpty()) {
            boolean changed = false;
            for (final Iterator<ResourceRegion> iterator = remaining.iterator(); iterator.hasNext();) {
                final ResourceRegion region = iterator.next();
                if (contract(region, remaining, resource, resourceName, external)) {
                    iterator.remove();
                    changed = true;
                    break;
                }
            }
            if (!changed) throw unsupported("no isolated resource region with compatible protection");
        }
    }

    private boolean contract(final ResourceRegion region, final List<ResourceRegion> remaining,
                             final Function<ResourceRegion, ILFunction.Expression> resource,
                             final Function<ResourceRegion, String> resourceName,
                             final List<MixedExceptionRegions.Protection> external) {
        final int start = block(region.start), end = block(region.end),
            normalEnd = block(region.normalEnd), handler = block(region.handler),
            handlerEnd = block(region.handlerEnd), continuation = block(region.continuation);
        if (!blocks.containsKey(start) || !blocks.containsKey(end) || !blocks.containsKey(handler) ||
            !blocks.containsKey(continuation)) return false;

        // A split protected range is only removable after every instruction
        // in it has been contracted into the principal protected body.
        for (int i = 1; i < region.body.ranges.size(); i++) {
            final ResourceRegion.Range range = region.body.ranges.get(i);
            if (!blocks.subMap(block(range.start), true, block(range.end), false).isEmpty()) return false;
        }

        // All normal entries are through the original protected start, and
        // every normal exit (other than a genuine terminal) must continue
        // after close. The synthetic exception handlers are not entry points.
        final NavigableMap<Integer, ILFunction.Block> normal = blocks.subMap(start, true, normalEnd, false);
        final NavigableMap<Integer, ILFunction.Block> exceptional = blocks.subMap(handler, true, handlerEnd, false);
        for (final ILFunction.Block b : blocks.values()) {
            final boolean inside = normal.containsKey(b.index) || exceptional.containsKey(b.index);
            for (final int target : b.successors(exit)) {
                final boolean targetInside = normal.containsKey(target) || exceptional.containsKey(target);
                if (!inside && targetInside && target != start) return false;
                if (inside && !targetInside && target != continuation && target != exit) return false;
                if (normal.containsKey(b.index) && exceptional.containsKey(target)) return false;
            }
        }

        // Coverage and exception-table priority must agree for *all* of the
        // original instructions, including both close copies and suppression.
        // A nested region whose close can escape its enclosing resource may
        // not be replaced by Java's lexically nested resource semantics.
        for (final ResourceRegion other : remaining) {
            if (other == region) continue;
            if (contains(region, other.body.handler) || contains(region, other.suppress.handler)) return false;
            if (!compatible(region, other.body) || !compatible(region, other.suppress)) return false;
        }

        for (final MixedExceptionRegions.Protection protection : external) {
            if (contains(region, protection.handler) ||
                !protection.compatible(region.start, region.normalEnd, region.handler, region.handlerEnd,
                    Math.max(region.body.lastOrder, region.suppress.lastOrder))) return false;
        }

        final List<ILFunction.Statement> body;
        try {
            body = TypedExceptionStructurer.slice(blocks, start, end, end, -1);
        }
        catch (UnsupportedOperationException unsupported) { return false; }
        final ILFunction.Block replacement = new ILFunction.Block(start);
        replacement.statements.add(new ILFunction.TryResource(body, names.javaType(region.resourceType),
            resourceName.apply(region), resource.apply(region)));
        replacement.taken = continuation;
        normal.clear();
        exceptional.clear();
        blocks.put(start, replacement);
        return true;
    }

    private static boolean contains(final ResourceRegion r, final int instruction) {
        return instruction >= r.start && instruction < r.normalEnd ||
            instruction >= r.handler && instruction < r.handlerEnd;
    }

    private static boolean compatible(final ResourceRegion region, final ResourceRegion.Protection protection) {
        final boolean covered = protection.covers(region.start);
        if (covered && protection.firstOrder <= Math.max(region.body.lastOrder, region.suppress.lastOrder))
            return false;
        return protection.uniformlyCovers(region.start, region.normalEnd, covered) &&
            protection.uniformlyCovers(region.handler, region.handlerEnd, covered);
    }

    private int block(final int instruction) {
        if (instruction == graph.code.size()) return exit;
        final int block = graph.starts.indexOf(instruction);
        if (block < 0) throw unsupported("missing resource boundary");
        return block;
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: overlapping exception handlers: " + reason);
    }
}
