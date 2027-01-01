/*
 * Copyright (c) 2014 Daniel Grunwald
 * Modifications: Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this
 * software and associated documentation files (the "Software"), to deal in the Software
 * without restriction, including without limitation the rights to use, copy, modify, merge,
 * publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons
 * to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED,
 * INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR
 * PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE
 * FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
 * OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
 * DEALINGS IN THE SOFTWARE.
 */

package com.strobel.assembler.flowanalysis;

import com.strobel.core.BooleanBox;
import com.strobel.decompiler.modern.DominanceTree;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

/** Legacy graph adapter for the independent ILSpy-derived dominance analysis. */
public final class ModernDominance {
    private ModernDominance() {}

    public static void compute(final ControlFlowGraph graph, final BooleanBox cancelled) {
        checkCancellation(cancelled);
        final List<ControlFlowNode> nodes = graph.getNodes();
        final Map<ControlFlowNode, Integer> numbers = new IdentityHashMap<>();
        for (int i = 0; i < nodes.size(); i++) numbers.put(nodes.get(i), i);

        final int[][] successors = new int[nodes.size()][], predecessors = new int[nodes.size()][];
        for (int i = 0; i < nodes.size(); i++) {
            checkCancellation(cancelled);
            successors[i] = indices(nodes.get(i).getSuccessors(), numbers);
            predecessors[i] = indices(nodes.get(i).getPredecessors(), numbers);
        }
        final DominanceTree tree = DominanceTree.compute(numbers.get(graph.getEntryPoint()), successors, predecessors,
                                                         () -> checkCancellation(cancelled));

        // Do not publish a partial tree on cancellation; preserve graph-list child ordering.
        checkCancellation(cancelled);
        for (final ControlFlowNode node : nodes) {
            node.setImmediateDominator(null);
            node.getDominatorTreeChildren().clear();
            node.setVisited(false);
        }
        for (int i = 0; i < nodes.size(); i++) {
            final int parent = tree.immediateDominator(i);
            if (parent >= 0) {
                nodes.get(i).setImmediateDominator(nodes.get(parent));
                nodes.get(parent).getDominatorTreeChildren().add(nodes.get(i));
            }
        }
    }

    private static int[] indices(final Iterable<ControlFlowNode> edges, final Map<ControlFlowNode, Integer> numbers) {
        final List<Integer> indices = new ArrayList<>();
        for (final ControlFlowNode node : edges) {
            final Integer index = numbers.get(node);
            if (index == null) throw new IllegalArgumentException("Edge refers to node outside graph");
            indices.add(index);
        }
        return indices.stream().mapToInt(Integer::intValue).toArray();
    }

    private static void checkCancellation(final BooleanBox cancelled) {
        if (cancelled != null && cancelled.get()) throw new CancellationException();
    }
}
