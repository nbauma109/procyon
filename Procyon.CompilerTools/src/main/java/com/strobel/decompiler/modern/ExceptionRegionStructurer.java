/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Structures one contiguous typed JVM exception region. The normal CFG is
 * partitioned at the exact exception-table boundaries before dominance-based
 * structuring, so no expression outside a protected range is moved into it.
 * Multiple typed regions are handled by TypedExceptionStructurer; arbitrary
 * overlapping or re-entered regions still require a general pass.
 */
final class ExceptionRegionStructurer {
    private final List<ILFunction.Block> blocks;
    private final int exit;
    private final JavaTypeNames names;

    ExceptionRegionStructurer(final List<ILFunction.Block> blocks, final JavaTypeNames names) {
        this.names = names;
        this.blocks = blocks;
        exit = blocks.size();
    }

    List<ILFunction.Statement> structure(final int start, final int end, final int handler,
                                         final ILFunction.Expression catchSlot) {
        if (start >= end || end > handler || handler >= exit)
            throw unsupported("noncontiguous exception region");

        // A protected range can be a single-entry region nested inside a
        // switch section or loop. Contract it before structuring the outer
        // CFG rather than assuming it partitions the entire method.
        final List<ILFunction.Statement> contracted = contract(start, end, handler, catchSlot);
        if (contracted != null) return contracted;

        // javac/ECJ normally jump over the handler on normal completion.
        // Consume only an effect-free, exclusively visited corridor.
        int join = -1;
        if (end < handler) {
            int node = end;
            final java.util.BitSet traversed = new java.util.BitSet(exit);
            while (node >= end && node < handler && !traversed.get(node)) {
                final ILFunction.Block b = blocks.get(node);
                if (!b.statements.isEmpty() || b.condition != null || b.switchValue != null || b.taken < 0)
                    break;
                traversed.set(node);
                node = b.taken;
            }
            if (node > handler && node < exit && traversed.cardinality() == handler - end)
                join = node;
        }

        final List<ILFunction.Statement> result = slice(0, start, start);
        final List<ILFunction.Statement> body = slice(start, end, end == handler ? -1 : end);
        final List<ILFunction.Statement> catchBody = new ArrayList<>();
        final ILFunction.Expression exception = new ILFunction.Value(catchSlot.type(), "caught" + handler);
        catchBody.add(new ILFunction.Assignment(catchSlot, exception));
        catchBody.addAll(slice(handler, join < 0 ? exit : join, join));
        result.add(new ILFunction.TryCatch(body, catchBody, exception, names.javaType(exception.type())));

        if (join >= 0)
            result.addAll(slice(join, exit, -1));
        else if (end < handler)
            // A return of the value computed in the try may fall outside the
            // protected range. The catch must terminate independently.
            result.addAll(slice(end, handler, -1));
        return result;
    }

    List<ILFunction.Statement> structureFinally(final BlockBuilder graph, final FinallyRegion region) {
        final int start = graph.starts.indexOf(region.start);
        final int end = graph.starts.indexOf(region.end);
        final int handler = graph.starts.indexOf(region.handler);
        final int handlerEnd = region.handlerEnd == graph.code.size() ? exit : graph.starts.indexOf(region.handlerEnd);
        final int cleanup = graph.starts.indexOf(region.cleanup);
        final int cleanupEnd = graph.starts.indexOf(region.cleanupEnd);
        if (start < 0 || end < 0 || handler < 0 || handlerEnd < 0 || cleanup < 0 || cleanupEnd < 0)
            throw unsupported("finally boundaries");

        // No normal edge may enter the discarded handler, including an
        // otherwise identical cleanup with a hidden alternate entry.
        for (final ILFunction.Block b : blocks) {
            if (b.index >= handler && b.index < handlerEnd) continue;
            for (final int target : b.successors(exit))
                if (target >= handler && target < handlerEnd)
                    throw unsupported("normal entry into finally handler");
        }

        final List<ILFunction.Statement> result = slice(0, start, start);
        final List<ILFunction.Statement> body = slice(start, end, cleanup);
        final List<ILFunction.Statement> cleanupBody = slice(cleanup, cleanupEnd, cleanupEnd,
            region.jumpsToContinuation ? handlerEnd : -1);
        result.add(new ILFunction.TryFinally(body, cleanupBody));

        if (end < handler) {
            result.addAll(slice(cleanupEnd, handler, handlerEnd == exit ? -1 : handlerEnd));
            result.addAll(slice(handlerEnd, exit, -1));
        }
        else result.addAll(slice(cleanupEnd, exit, -1));
        return result;
    }

    List<ILFunction.Statement> structureResource(final BlockBuilder graph, final ResourceRegion region,
                                                final ILFunction.Expression resource, final String resourceName) {
        final int start = graph.starts.indexOf(region.start);
        final int end = graph.starts.indexOf(region.end);
        final int closeEnd = graph.starts.indexOf(region.closeEnd);
        final int handler = graph.starts.indexOf(region.handler);
        final int handlerEnd = region.handlerEnd == graph.code.size() ? exit : graph.starts.indexOf(region.handlerEnd);
        if (start < 0 || end < 0 || closeEnd < 0 || handler < 0 || handlerEnd < 0)
            throw unsupported("resource boundaries");
        // No normal edge may reach a discarded handler or enter the
        // synthetic normal close sequence except through its first block.
        for (final ILFunction.Block b : blocks) {
            if (b.index >= handler && b.index < handlerEnd) continue;
            for (final int target : b.successors(exit)) {
                if (target >= handler && target < handlerEnd ||
                    target > end && target < closeEnd && (b.index < end || b.index >= closeEnd))
                    throw unsupported("normal entry into resource cleanup");
            }
        }
        final List<ILFunction.Statement> result = slice(0, start, start);
        final List<ILFunction.Statement> body = slice(start, end, end);
        result.add(new ILFunction.TryResource(body, names.javaType(region.resourceType), resourceName, resource));
        result.addAll(slice(closeEnd, handler, handlerEnd == exit ? -1 : handlerEnd));
        result.addAll(slice(handlerEnd, exit, -1));
        return result;
    }

    private List<ILFunction.Statement> contract(final int start, final int end, final int handler,
                                                 final ILFunction.Expression catchSlot) {
        if (end >= handler) return null;
        // A direct normal corridor jumps over the catch to a common join.
        // Its statements are outside the protected range and must stay there.
        int node = end;
        final java.util.BitSet corridor = new java.util.BitSet(exit);
        while (node >= end && node < handler && !corridor.get(node)) {
            final ILFunction.Block b = blocks.get(node);
            if (b.condition != null || b.switchValue != null || b.taken < 0) return null;
            corridor.set(node);
            node = b.taken;
        }
        final int join = node;
        if (join <= handler || join >= exit || corridor.cardinality() != handler - end) return null;
        // Other switch cases may appear between the catch and its join.
        // Discover the actual contiguous handler interval without swallowing
        // those independently reachable cases.
        final java.util.BitSet handlerMembers = new java.util.BitSet(exit);
        final java.util.ArrayDeque<Integer> pending = new java.util.ArrayDeque<>();
        pending.add(handler);
        while (!pending.isEmpty()) {
            final int h = pending.removeFirst();
            if (h == join || h == exit || handlerMembers.get(h)) continue;
            if (h < handler || h >= join) return null;
            handlerMembers.set(h);
            for (final int target : blocks.get(h).successors(exit)) pending.add(target);
        }
        final int handlerEnd = handlerMembers.length();
        if (handlerMembers.cardinality() != handlerEnd - handler) return null;
        // Require an isolated single-entry region. Other cases may still fit
        // the older top-level exception structurer.
        for (final ILFunction.Block b : blocks) {
            for (final int target : b.successors(exit)) {
                if (b.index < start || b.index >= handlerEnd) {
                    if (target > start && target < handlerEnd) return null;
                }
                else if (target < start || (target >= handlerEnd && target != join && target != exit)) return null;
            }
        }
        final List<ILFunction.Statement> protectedBody;
        final List<ILFunction.Statement> normalBody;
        final List<ILFunction.Statement> catchBody = new ArrayList<>();
        final ILFunction.Expression exception = new ILFunction.Value(catchSlot.type(), "caught" + handler);
        catchBody.add(new ILFunction.Assignment(catchSlot, exception));
        try {
            protectedBody = slice(start, end, end);
            normalBody = slice(end, handler, join);
            catchBody.addAll(slice(handler, handlerEnd, join));
        }
        catch (UnsupportedOperationException unsupported) { return null; }

        final List<ILFunction.Statement> replacement = new ArrayList<>();
        if (normalBody.isEmpty()) {
            replacement.add(new ILFunction.TryCatch(protectedBody, catchBody, exception, names.javaType(exception.type())));
        }
        else {
            // The corridor is unprotected; execute it only on successful
            // completion. A flag assignment itself cannot throw.
            final ILFunction.Expression normal = new ILFunction.Value(org.objectweb.asm.Type.BOOLEAN_TYPE, "procyonTryNormal" + start);
            replacement.add(new ILFunction.Declaration("boolean", normal,
                new ILFunction.Value(org.objectweb.asm.Type.BOOLEAN_TYPE, "true")));
            catchBody.add(1, new ILFunction.Assignment(normal,
                new ILFunction.Value(org.objectweb.asm.Type.BOOLEAN_TYPE, "false")));
            replacement.add(new ILFunction.TryCatch(protectedBody, catchBody, exception, names.javaType(exception.type())));
            replacement.add(new ILFunction.If(normal, normalBody, new ArrayList<>()));
        }
        final List<ILFunction.Block> outer = new ArrayList<>();
        for (final ILFunction.Block source : blocks) {
            if (source.index > start && source.index < handlerEnd) continue;
            final ILFunction.Block copy = new ILFunction.Block(contractIndex(source.index, start, handlerEnd));
            if (source.index == start) {
                copy.statements.addAll(replacement);
                copy.taken = contractIndex(join, start, handlerEnd);
            }
            else {
                copy.statements.addAll(source.statements);
                copy.condition = source.condition;
                copy.switchValue = source.switchValue;
                copy.taken = contractIndex(source.taken, start, handlerEnd);
                copy.notTaken = contractIndex(source.notTaken, start, handlerEnd);
                if (source.switchValue != null) {
                    for (final Map.Entry<Integer, Integer> entry : source.cases.entrySet())
                        copy.cases.put(entry.getKey(), contractIndex(entry.getValue(), start, handlerEnd));
                    copy.defaultTarget = contractIndex(source.defaultTarget, start, handlerEnd);
                }
            }
            outer.add(copy);
        }
        try { return new ControlFlowStructurer(outer).structure(); }
        catch (UnsupportedOperationException unsupported) { return null; }
    }

    private static int contractIndex(final int index, final int start, final int join) {
        if (index <= start) return index;
        if (index >= join) return index - (join - start - 1);
        throw unsupported("entry into contracted exception region");
    }

    /**
     * Copy and renumber a contiguous single-entry region. An outgoing normal
     * edge must target its designated continuation; it is mapped to a real
     * empty sink block so the existing switch/branch structurer can distinguish
     * a fall-through continuation from a return or throw.
     */
    private List<ILFunction.Statement> slice(final int from, final int to, final int continuation) {
        return slice(from, to, continuation, -1);
    }

    private List<ILFunction.Statement> slice(final int from, final int to, final int continuation, final int alias) {
        if (from == to) return new ArrayList<>();
        final int size = to - from;
        final List<ILFunction.Block> region = new ArrayList<>();
        boolean hasContinuation = false;
        for (int i = from; i < to; i++) {
            final ILFunction.Block source = blocks.get(i);
            final ILFunction.Block copy = new ILFunction.Block(i - from);
            copy.statements.addAll(source.statements);
            copy.condition = source.condition;
            copy.switchValue = source.switchValue;
            copy.taken = map(source.taken, from, to, continuation, alias);
            copy.notTaken = map(source.notTaken, from, to, continuation, alias);
            if (source.switchValue != null) {
                for (final Map.Entry<Integer, Integer> entry : source.cases.entrySet())
                    copy.cases.put(entry.getKey(), map(entry.getValue(), from, to, continuation, alias));
                copy.defaultTarget = map(source.defaultTarget, from, to, continuation, alias);
            }
            for (final int target : copy.successors(size + 1))
                if (target == size) hasContinuation = true;
            region.add(copy);
        }
        if (hasContinuation) region.add(new ILFunction.Block(size));
        return new ControlFlowStructurer(region).structure();
    }

    private static int map(final int target, final int from, final int to, final int continuation, final int alias) {
        if (target < 0) return target;
        if (target >= from && target < to) return target - from;
        if (target == continuation || target == alias) return to - from;
        throw unsupported("nonlocal exception region edge");
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: " + reason);
    }
}
