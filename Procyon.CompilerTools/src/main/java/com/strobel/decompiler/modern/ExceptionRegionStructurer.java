package com.strobel.decompiler.modern;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Structures one contiguous typed JVM exception region. The normal CFG is
 * partitioned at the exact exception-table boundaries before dominance-based
 * structuring, so no expression outside a protected range is moved into it.
 * Multiple, overlapping or re-entered regions require a later general pass.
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

    /**
     * Copy and renumber a contiguous single-entry region. An outgoing normal
     * edge must target its designated continuation; it is mapped to a real
     * empty sink block so the existing switch/branch structurer can distinguish
     * a fall-through continuation from a return or throw.
     */
    private List<ILFunction.Statement> slice(final int from, final int to, final int continuation) {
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
            copy.taken = map(source.taken, from, to, continuation);
            copy.notTaken = map(source.notTaken, from, to, continuation);
            if (source.switchValue != null) {
                for (final Map.Entry<Integer, Integer> entry : source.cases.entrySet())
                    copy.cases.put(entry.getKey(), map(entry.getValue(), from, to, continuation));
                copy.defaultTarget = map(source.defaultTarget, from, to, continuation);
            }
            for (final int target : copy.successors(size + 1))
                if (target == size) hasContinuation = true;
            region.add(copy);
        }
        if (hasContinuation) region.add(new ILFunction.Block(size));
        return new ControlFlowStructurer(region).structure();
    }

    private static int map(final int target, final int from, final int to, final int continuation) {
        if (target < 0) return target;
        if (target >= from && target < to) return target - from;
        if (target == continuation) return to - from;
        throw unsupported("nonlocal exception region edge");
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: " + reason);
    }
}
