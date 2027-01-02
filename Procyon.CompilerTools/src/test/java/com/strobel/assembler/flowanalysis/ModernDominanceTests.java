/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.assembler.flowanalysis;

import com.strobel.core.BooleanBox;
import com.strobel.decompiler.DecompilerEngine;
import com.strobel.decompiler.DecompilerSettings;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.*;

public class ModernDominanceTests {
    @Test
    public void defaultsToModernAndCanSelectLegacy() {
        final DecompilerSettings settings = new DecompilerSettings();
        assertSame(DecompilerEngine.MODERN, settings.getEngine());
        final ControlFlowNode[] nodes = graphNodes(6);
        connect(nodes[0], nodes[3]);
        connect(nodes[0], nodes[4]);
        connect(nodes[3], nodes[5]);
        connect(nodes[4], nodes[5]);
        connect(nodes[5], nodes[1]);
        final ControlFlowGraph graph = new ControlFlowGraph(nodes);
        settings.getEngine().computeDominance(graph);
        assertSame(nodes[0], nodes[5].getImmediateDominator());
        graph.computeDominanceFrontier();
        assertTrue(nodes[3].getDominanceFrontier().contains(nodes[5]));

        settings.setEngine(DecompilerEngine.LEGACY);
        settings.getEngine().computeDominance(graph);
        assertSame(nodes[0], nodes[5].getImmediateDominator());
        graph.computeDominanceFrontier();
        assertTrue(nodes[3].getDominanceFrontier().contains(nodes[5]));
    }

    @Test
    public void agreesWithIndependentSetBasedOracleOnRandomGraphs() {
        final Random random = new Random(20261231L);
        for (int iteration = 0; iteration < 300; iteration++) {
            final int size = 3 + random.nextInt(20);
            final ControlFlowNode[] nodes = graphNodes(size);
            for (int from = 0; from < size; from++) {
                for (int to = 0; to < size; to++) {
                    if (random.nextInt(7) == 0) {
                        connect(nodes[from], nodes[to]);
                    }
                }
            }
            final ControlFlowGraph graph = new ControlFlowGraph(nodes);
            ModernDominance.compute(graph, null);
            final BitSet[] expected = oracle(nodes);
            for (int i = 0; i < size; i++) {
                assertEquals(expected[i].get(i), nodes[i].isReachable());
                for (int j = 0; j < size; j++) {
                    // A graph node dominates itself according to the shared API,
                    // even if it is unreachable. Compare only reachable targets.
                    if (expected[i].get(i)) {
                        assertEquals("graph " + iteration + ": " + j + " dominates " + i,
                                     expected[i].get(j), nodes[j].dominates(nodes[i]));
                    }
                }
            }
        }
    }

    @Test
    public void recomputationClearsUnreachableNodesAndCancellationPreservesTree() {
        final ControlFlowNode[] nodes = graphNodes(4);
        connect(nodes[0], nodes[3]);
        connect(nodes[3], nodes[1]);
        final ControlFlowGraph graph = new ControlFlowGraph(nodes);
        ModernDominance.compute(graph, null);
        assertSame(nodes[3], nodes[1].getImmediateDominator());
        nodes[3].getOutgoing().clear();
        nodes[1].getIncoming().clear();
        final BooleanBox cancelled = new BooleanBox(true);
        assertThrows(CancellationException.class, () -> ModernDominance.compute(graph, cancelled));
        assertSame(nodes[3], nodes[1].getImmediateDominator());
        ModernDominance.compute(graph, null);
        assertNull(nodes[1].getImmediateDominator());
        assertTrue(nodes[3].getDominatorTreeChildren().isEmpty());
    }

    @Test
    public void handlesDeepGraphsWithoutRecursiveTraversal() {
        final ControlFlowNode[] nodes = graphNodes(12000);
        for (int i = 1; i < nodes.length; i++) {
            connect(nodes[i - 1], nodes[i]);
        }
        ModernDominance.compute(new ControlFlowGraph(nodes), null);
        assertSame(nodes[nodes.length - 2], nodes[nodes.length - 1].getImmediateDominator());
    }

    private static ControlFlowNode[] graphNodes(final int size) {
        final ControlFlowNode[] nodes = new ControlFlowNode[size];
        final ControlFlowNodeType[] special = {
            ControlFlowNodeType.EntryPoint, ControlFlowNodeType.RegularExit, ControlFlowNodeType.ExceptionalExit
        };
        for (int i = 0; i < size; i++) {
            nodes[i] = new ControlFlowNode(i, i, i < special.length ? special[i] : ControlFlowNodeType.Normal);
        }
        return nodes;
    }

    private static void connect(final ControlFlowNode from, final ControlFlowNode to) {
        final ControlFlowEdge edge = new ControlFlowEdge(from, to, JumpType.Normal);
        from.getOutgoing().add(edge);
        to.getIncoming().add(edge);
    }

    // Classic dataflow equations over full sets, not the upstream algorithm.
    private static BitSet[] oracle(final ControlFlowNode[] nodes) {
        final BitSet reachable = new BitSet(nodes.length);
        final List<ControlFlowNode> queue = new ArrayList<>();
        queue.add(nodes[0]);
        reachable.set(0);
        for (int i = 0; i < queue.size(); i++) {
            for (final ControlFlowNode successor : queue.get(i).getSuccessors()) {
                final int index = successor.getBlockIndex();
                if (!reachable.get(index)) {
                    reachable.set(index);
                    queue.add(successor);
                }
            }
        }

        final BitSet[] result = new BitSet[nodes.length];
        Arrays.setAll(result, i -> reachable.get(i) ? (BitSet) reachable.clone() : new BitSet(nodes.length));
        result[0].clear();
        result[0].set(0);
        boolean changed;
        do {
            changed = false;
            for (int i = 1; i < nodes.length; i++) {
                if (!reachable.get(i)) {
                    continue;
                }
                final BitSet next = (BitSet) reachable.clone();
                for (final ControlFlowNode predecessor : nodes[i].getPredecessors()) {
                    if (reachable.get(predecessor.getBlockIndex())) {
                        next.and(result[predecessor.getBlockIndex()]);
                    }
                }
                next.set(i);
                if (!result[i].equals(next)) {
                    result[i] = next;
                    changed = true;
                }
            }
        } while (changed);
        return result;
    }
}
