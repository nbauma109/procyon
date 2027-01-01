/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.tree.*;
import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Join compiler-split ranges with identical typed handlers when the
 * only unprotected instructions between them are ordinary returns.
 * No expression evaluation is moved into the catch region.
 */
final class ExceptionRanges {
    static MethodNode coalesceReturns(final MethodNode original) {
        if (original.tryCatchBlocks.size() < 2 || (original.access & ACC_SYNCHRONIZED) != 0) return original;
        final MethodNode method = new MethodNode(ASM9, original.access, original.name, original.desc, original.signature,
            original.exceptions == null ? null : original.exceptions.toArray(new String[0]));
        original.accept(method);
        final BlockBuilder graph = new BlockBuilder(method);
        final List<TryCatchBlockNode> ranges = new ArrayList<>(method.tryCatchBlocks);
        ranges.sort(Comparator.comparingInt(r -> graph.blockTarget(r.start)));
        final TryCatchBlockNode first = ranges.get(0);
        if (first.type == null) return original;
        int previousEnd = graph.blockTarget(first.start);
        for (final TryCatchBlockNode range : ranges) {
            final int start = graph.blockTarget(range.start), end = graph.blockBoundary(range.end);
            if (!first.type.equals(range.type) || graph.blockTarget(range.handler) != graph.blockTarget(first.handler) ||
                !empty(range.visibleTypeAnnotations) || !empty(range.invisibleTypeAnnotations) ||
                previousEnd > start || start >= end || !onlyReturns(graph, previousEnd, start)) return original;
            previousEnd = end;
        }
        // A final return just before the catch also belongs to this shape.
        final int handler = graph.blockTarget(first.handler);
        if (previousEnd > handler || !onlyReturns(graph, previousEnd, handler)) return original;
        method.tryCatchBlocks.clear();
        method.tryCatchBlocks.add(new TryCatchBlockNode(first.start, first.handler, first.handler, first.type));
        return method;
    }

    private static boolean empty(final List<?> list) { return list == null || list.isEmpty(); }

    private static boolean onlyReturns(final BlockBuilder graph, final int from, final int to) {
        for (int b = from; b < to; b++) {
            for (int i = graph.starts.get(b); i < graph.end(b); i++) {
                final int opcode = graph.code.get(i).getOpcode();
                if (opcode < IRETURN || opcode > RETURN) return false;
            }
        }
        return true;
    }
}
