/*
 * Copyright (c) 2014 Daniel Grunwald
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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;

/**
 * Reverse-postorder dominance analysis, adapted from ILSpy's FlowAnalysis/Dominance.cs
 * at 450002b1bfea38399c278dfdef2739b0a38895f9 (Cooper, Harvey and Kennedy).
 *
 * The JVM graph supplies its own exception edges; it does not depend on CLR metadata.
 */
public final class ModernDominance {
    private ModernDominance() {
    }

    public static void compute(final ControlFlowGraph graph, final BooleanBox cancelled) {
        checkCancellation(cancelled);
        final List<ControlFlowNode> nodes = postOrder(graph.getEntryPoint(), cancelled);
        final Map<ControlFlowNode, Integer> numbers = new IdentityHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            numbers.put(nodes.get(i), i);
        }

        // Keep the working tree separate until convergence. Cancellation cannot leave a
        // partially published result, and unreachable predecessors never contribute.
        final int entry = nodes.size() - 1;
        final int[] dominators = new int[nodes.size()];
        Arrays.fill(dominators, -1);
        dominators[entry] = entry;

        boolean changed;
        do {
            changed = false;
            for (int i = entry - 1; i >= 0; i--) {
                checkCancellation(cancelled);
                int immediate = -1;
                for (final ControlFlowNode predecessor : nodes.get(i).getPredecessors()) {
                    final Integer number = numbers.get(predecessor);
                    if (number == null || number == i || dominators[number] < 0) {
                        continue;
                    }
                    immediate = immediate < 0 ? number : intersect(number, immediate, dominators);
                }
                if (immediate < 0) {
                    throw new IllegalStateException("Reachable node has no processed predecessor");
                }
                if (dominators[i] != immediate) {
                    dominators[i] = immediate;
                    changed = true;
                }
            }
        } while (changed);

        checkCancellation(cancelled);
        // Keep Procyon's existing graph-list ordering when publishing the tree. Some
        // downstream reconstruction passes use that order to choose equivalent shapes.
        for (final ControlFlowNode node : graph.getNodes()) {
            node.setImmediateDominator(null);
            node.getDominatorTreeChildren().clear();
            node.setVisited(false);
        }
        for (final ControlFlowNode node : graph.getNodes()) {
            final Integer number = numbers.get(node);
            if (number != null && number != entry) {
                final ControlFlowNode parent = nodes.get(dominators[number]);
                node.setImmediateDominator(parent);
                parent.getDominatorTreeChildren().add(node);
            }
        }
    }

    private static int intersect(int a, int b, final int[] dominators) {
        while (a != b) {
            while (a < b) {
                a = dominators[a];
            }
            while (b < a) {
                b = dominators[b];
            }
        }
        return a;
    }

    private static List<ControlFlowNode> postOrder(final ControlFlowNode entry, final BooleanBox cancelled) {
        final List<ControlFlowNode> result = new ArrayList<>();
        final Set<ControlFlowNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        final Deque<ControlFlowNode> stack = new ArrayDeque<>();
        final Deque<Iterator<ControlFlowNode>> successors = new ArrayDeque<>();
        visited.add(entry);
        stack.push(entry);
        successors.push(entry.getSuccessors().iterator());

        // Iterative DFS instead of using the shared graph's recursive visited state.
        while (!stack.isEmpty()) {
            checkCancellation(cancelled);
            final Iterator<ControlFlowNode> iterator = successors.peek();
            if (iterator.hasNext()) {
                final ControlFlowNode child = iterator.next();
                if (visited.add(child)) {
                    stack.push(child);
                    successors.push(child.getSuccessors().iterator());
                }
            }
            else {
                successors.pop();
                result.add(stack.pop());
            }
        }
        return result;
    }

    private static void checkCancellation(final BooleanBox cancelled) {
        if (cancelled != null && cancelled.get()) {
            throw new CancellationException();
        }
    }
}
