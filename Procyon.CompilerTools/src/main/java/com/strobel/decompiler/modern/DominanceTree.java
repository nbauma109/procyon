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

package com.strobel.decompiler.modern;

import java.util.Arrays;

/** Shared index-based adaptation of ILSpy FlowAnalysis/Dominance.cs at
 * 450002b1bfea38399c278dfdef2739b0a38895f9 (Cooper, Harvey and Kennedy).
 * Edges can be reversed to compute postdominators. No JVM or Cecil metadata dependency.
 */
public final class DominanceTree {
    private final int root;
    private final int[] parents;

    private DominanceTree(final int root, final int[] parents) {
        this.root = root;
        this.parents = parents;
    }

    public static DominanceTree compute(final int root, final int[][] successors, final int[][] predecessors,
                                        final Runnable checkCancellation) {
        final int size = successors.length;
        final int[] postorder = new int[size];
        final int count = postOrder(root, successors, postorder, checkCancellation);
        final int[] rank = new int[size];
        Arrays.fill(rank, -1);
        for (int i = 0; i < count; i++) rank[postorder[i]] = i;

        final int entry = count - 1;
        final int[] dominators = new int[count];
        Arrays.fill(dominators, -1);
        dominators[entry] = entry;
        boolean changed;
        do {
            changed = false;
            for (int i = entry - 1; i >= 0; i--) {
                checkCancellation.run();
                final int immediate = commonPredecessor(i, predecessors[postorder[i]], rank, dominators);
                if (immediate < 0) throw new IllegalStateException("Reachable node has no processed predecessor");
                if (dominators[i] != immediate) {
                    dominators[i] = immediate;
                    changed = true;
                }
            }
        } while (changed);

        final int[] parents = new int[size];
        Arrays.fill(parents, -1);
        for (int i = 0; i < entry; i++) parents[postorder[i]] = postorder[dominators[i]];
        return new DominanceTree(root, parents);
    }

    public int immediateDominator(final int node) {
        return parents[node];
    }

    public boolean isReachable(final int node) {
        return node == root || parents[node] >= 0;
    }

    public boolean dominates(final int ancestor, int node) {
        if (!isReachable(node)) return false;
        while (node >= 0) {
            if (node == ancestor) return true;
            node = parents[node];
        }
        return false;
    }

    private static int commonPredecessor(final int node, final int[] predecessors, final int[] rank,
                                         final int[] dominators) {
        int immediate = -1;
        for (final int predecessor : predecessors) {
            final int number = rank[predecessor];
            if (number < 0 || number == node || dominators[number] < 0) continue;
            immediate = immediate < 0 ? number : intersect(number, immediate, dominators);
        }
        return immediate;
    }

    private static int intersect(int a, int b, final int[] dominators) {
        while (a != b) {
            while (a < b) a = dominators[a];
            while (b < a) b = dominators[b];
        }
        return a;
    }

    private static int postOrder(final int root, final int[][] edges, final int[] result,
                                 final Runnable checkCancellation) {
        final boolean[] visited = new boolean[edges.length];
        final int[] stack = new int[edges.length], next = new int[edges.length];
        int depth = 1, count = 0;
        stack[0] = root;
        visited[root] = true;
        while (depth > 0) {
            checkCancellation.run();
            final int node = stack[depth - 1];
            if (next[node] < edges[node].length) {
                final int child = edges[node][next[node]++];
                if (!visited[child]) {
                    visited[child] = true;
                    stack[depth++] = child;
                }
            }
            else {
                result[count++] = node;
                depth--;
            }
        }
        return count;
    }
}
