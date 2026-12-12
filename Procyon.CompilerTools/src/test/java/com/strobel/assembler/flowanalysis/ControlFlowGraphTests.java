package com.strobel.assembler.flowanalysis;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.core.BooleanBox;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.*;

public class ControlFlowGraphTests {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void computesDominanceAndFrontiersForDiamond() {
        final Diamond diamond = new Diamond();
        diamond.graph.computeDominance();
        diamond.graph.computeDominanceFrontier();
        assertSame(diamond.entry, diamond.left.getImmediateDominator());
        assertSame(diamond.entry, diamond.right.getImmediateDominator());
        assertSame(diamond.entry, diamond.join.getImmediateDominator());
        assertSame(diamond.join, diamond.exit.getImmediateDominator());
        assertEquals(Collections.singleton(diamond.join), diamond.left.getDominanceFrontier());
        assertEquals(Collections.singleton(diamond.join), diamond.right.getDominanceFrontier());
        assertTrue(diamond.entry.getDominanceFrontier().isEmpty());
        assertTrue(diamond.entry.dominates(diamond.exit));
        assertFalse(diamond.left.dominates(diamond.join));
        assertFalse(diamond.exceptional.isReachable());
    }

    @Test
    public void recomputesDominanceWithoutDuplicatingTreeChildren() {
        final Diamond diamond = new Diamond();
        diamond.graph.computeDominance();
        final List<ControlFlowNode> original = new ArrayList<>(diamond.entry.getDominatorTreeChildren());
        diamond.graph.computeDominance();
        assertEquals(original, diamond.entry.getDominatorTreeChildren());
        assertEquals(Collections.singletonList(diamond.exit), diamond.join.getDominatorTreeChildren());
        diamond.graph.computeDominanceFrontier();
        assertEquals(Collections.singleton(diamond.join), diamond.left.getDominanceFrontier());
    }

    @Test
    public void aNodeWhichIsNoLongerReachedLosesItsDominatorOnRecomputation() {
        final Diamond diamond = new Diamond();
        diamond.graph.computeDominance();
        assertTrue(diamond.exit.isReachable());

        diamond.join.getOutgoing().clear();
        diamond.exit.getIncoming().clear();
        diamond.graph.computeDominance();

        assertFalse(diamond.exit.isReachable());
        assertNull(diamond.exit.getImmediateDominator());
        assertEquals(Collections.emptyList(), diamond.join.getDominatorTreeChildren());
    }

    @Test
    public void aNodeWhichIsNoLongerReachedLosesItsFrontierOnRecomputation() {
        final Diamond diamond = new Diamond();
        diamond.graph.computeDominance();
        diamond.graph.computeDominanceFrontier();
        assertFalse(diamond.left.getDominanceFrontier().isEmpty());

        // Without its edge from the entry, the left node can no longer be reached.
        diamond.entry.getOutgoing().removeIf(edge -> edge.getTarget() == diamond.left);
        diamond.left.getIncoming().clear();
        diamond.graph.computeDominance();
        diamond.graph.computeDominanceFrontier();

        assertTrue(diamond.left.getDominanceFrontier().isEmpty());
    }

    @Test
    public void aCancelledRecomputationKeepsTheEarlierResults() {
        final Diamond diamond = new Diamond();
        diamond.graph.computeDominance();

        final BooleanBox cancelled = new BooleanBox(true);

        assertThrows(CancellationException.class, () -> diamond.graph.computeDominance(cancelled));

        assertSame(diamond.entry, diamond.left.getImmediateDominator());
        assertTrue(diamond.entry.getDominatorTreeChildren().contains(diamond.left));
    }

    @Test
    public void computesLoopDominanceAndTraversalWithoutRevisitingNodes() {
        final Diamond diamond = new Diamond();
        connect(diamond.join, diamond.left, JumpType.Normal);
        diamond.graph.computeDominance();
        diamond.graph.computeDominanceFrontier();

        final List<ControlFlowNode> preorder = new ArrayList<>();
        diamond.graph.resetVisited();
        diamond.entry.traversePreOrder(ControlFlowNode::getSuccessors, preorder::add);
        assertEquals(5, preorder.size());
        assertEquals(5, new HashSet<>(preorder).size());
        assertSame(diamond.entry, preorder.get(0));
        assertTrue(diamond.join.getDominanceFrontier().contains(diamond.left));

        final List<ControlFlowNode> postorder = new ArrayList<>();
        diamond.graph.resetVisited();
        diamond.entry.traversePostOrder(ControlFlowNode::getSuccessors, postorder::add);
        assertEquals(new HashSet<>(preorder), new HashSet<>(postorder));
        assertSame(diamond.entry, postorder.get(postorder.size() - 1));
    }

    @Test
    public void respectsCancellationAndRejectsUnrelatedDominators() {
        final Diamond diamond = new Diamond();
        final BooleanBox cancelled = new BooleanBox(true);
        assertThrows(CancellationException.class, () -> diamond.graph.computeDominance(cancelled));
        assertThrows(IllegalStateException.class,
            () -> ControlFlowGraph.findCommonDominator(diamond.left, diamond.right));
    }

    @Test
    public void hashesEqualEdgesConsistently() {
        final Diamond diamond = new Diamond();
        final ControlFlowEdge first = new ControlFlowEdge(diamond.entry, diamond.left, JumpType.Normal);
        final ControlFlowEdge second = new ControlFlowEdge(diamond.entry, diamond.left, JumpType.Normal);
        final ControlFlowEdge reverse = new ControlFlowEdge(diamond.left, diamond.entry, JumpType.Normal);
        final ControlFlowEdge exceptional = new ControlFlowEdge(diamond.entry, diamond.left, JumpType.JumpToExceptionHandler);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, reverse);
        assertNotEquals(first, exceptional);
        final Set<ControlFlowEdge> edges = new HashSet<>(Arrays.asList(first, second, reverse, exceptional));
        assertEquals(3, edges.size());
        assertTrue(edges.contains(new ControlFlowEdge(diamond.entry, diamond.left, JumpType.Normal)));
    }

    @Test
    public void exportsNodesAndDifferentEdgeKinds() throws IOException {
        final Diamond diamond = new Diamond();
        diamond.left.setUserData("quoted \"value\" {x}|<y>");
        connect(diamond.right, diamond.exceptional, JumpType.JumpToExceptionHandler);
        connect(diamond.left, diamond.exceptional, JumpType.LeaveTry);
        connect(diamond.exceptional, diamond.exit, JumpType.EndFinally);
        diamond.graph.computeDominance();
        diamond.graph.computeDominanceFrontier();
        final File file = temporaryFolder.newFile("graph.dot");
        diamond.graph.export(file);
        final String output = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(output, output.contains("digraph g {"));
        assertTrue(output, output.contains("\"node0\" -> \"node3\""));
        assertTrue(output, output.contains("color = \"gray\""));
        assertTrue(output, output.contains("color = \"blue\""));
        assertTrue(output, output.contains("color = \"red\""));
        assertTrue(output, output.contains("\\\"value\\\""));
        assertTrue(output, output.contains("\\{x\\}\\|\\<y\\>"));
        assertTrue(output, output.contains("DominanceFrontier:"));
    }

    @Test
    public void enumeratesInstructionsAndAdjacentNodes() {
        final Diamond diamond = new Diamond();
        final Instruction first = new Instruction(0, OpCode.NOP);
        final Instruction last = new Instruction(1, OpCode.RETURN);
        final Instruction following = new Instruction(2, OpCode.NOP);
        first.setNext(last);
        last.setNext(following);
        final ControlFlowNode block = new ControlFlowNode(6, first, last);
        final Iterator<Instruction> instructions = block.getInstructions().iterator();
        assertSame(first, instructions.next());
        assertTrue(instructions.hasNext());
        assertSame(last, instructions.next());
        assertFalse(instructions.hasNext());
        assertThrows(NoSuchElementException.class, instructions::next);
        assertThrows(UnsupportedOperationException.class, instructions::remove);
        assertTrue(block.toString().contains("RETURN"));

        final Iterator<ControlFlowNode> predecessors = diamond.join.getPredecessors().iterator();
        final Iterator<ControlFlowNode> successors = diamond.entry.getSuccessors().iterator();
        assertSame(diamond.left, predecessors.next());
        assertSame(diamond.left, successors.next());
        assertSame(diamond.right, predecessors.next());
        assertSame(diamond.right, successors.next());
        assertFalse(predecessors.hasNext());
        assertFalse(successors.hasNext());
        assertThrows(UnsupportedOperationException.class, predecessors::remove);
        assertThrows(UnsupportedOperationException.class, successors::remove);
    }

    @Test
    public void buildsReachableControlFlowFromCompiledExceptionAndSwitchFixture() {
        final TypeDefinition definition = MetadataSystem.instance()
            .lookupType(Fixture.class.getName().replace('.', '/')).resolve();
        assertNotNull(definition);
        for (final MethodDefinition method : definition.getDeclaredMethods()) {
            if ("calculate".equals(method.getName())) {
                final ControlFlowGraph graph = ControlFlowGraphBuilder.build(method.getBody());
                graph.computeDominance();
                graph.computeDominanceFrontier();
                assertTrue(graph.getRegularExit().isReachable());
                assertTrue(graph.getNodes().size() > 5);
                boolean handlerFound = false;
                for (final ControlFlowNode node : graph.getNodes()) {
                    if (node.getNodeType() == ControlFlowNodeType.CatchHandler) {
                        handlerFound = true;
                        assertNotNull(node.getExceptionHandler());
                        assertTrue(node.toString().contains("Catch"));
                    }
                    if (node.isReachable()) {
                        assertTrue(graph.getEntryPoint().dominates(node));
                    }
                }
                assertTrue(handlerFound);
                return;
            }
        }
        fail("Missing compiled calculate method.");
    }

    public static class Fixture {
        public int calculate(final int divisor) {
            try {
                switch (divisor) {
                    case 1:
                        return 7;
                    case 2:
                        return 11;
                    default:
                        return 100 / divisor;
                }
            }
            catch (final ArithmeticException exception) {
                return -1;
            }
        }
    }

    private static void connect(final ControlFlowNode source, final ControlFlowNode target, final JumpType kind) {
        final ControlFlowEdge edge = new ControlFlowEdge(source, target, kind);
        source.getOutgoing().add(edge);
        target.getIncoming().add(edge);
    }

    private static final class Diamond {
        private final ControlFlowNode entry = new ControlFlowNode(0, 0, ControlFlowNodeType.EntryPoint);
        private final ControlFlowNode exit = new ControlFlowNode(1, -1, ControlFlowNodeType.RegularExit);
        private final ControlFlowNode exceptional = new ControlFlowNode(2, -1, ControlFlowNodeType.ExceptionalExit);
        private final ControlFlowNode left = new ControlFlowNode(3, 0, ControlFlowNodeType.Normal);
        private final ControlFlowNode right = new ControlFlowNode(4, 1, ControlFlowNodeType.Normal);
        private final ControlFlowNode join = new ControlFlowNode(5, 2, ControlFlowNodeType.Normal);
        private final ControlFlowGraph graph = new ControlFlowGraph(entry, exit, exceptional, left, right, join);

        private Diamond() {
            connect(entry, left, JumpType.Normal);
            connect(entry, right, JumpType.Normal);
            connect(left, join, JumpType.Normal);
            connect(right, join, JumpType.Normal);
            connect(join, exit, JumpType.Normal);
        }
    }
}
