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

/** Structured regions over a JVM basic-block graph. The supported loop form has a single
 * header with a conditional normal exit. Acyclic complex loop bodies also
 * support forward branches and explicit labeled exits. The reducible-region fallback
 * handles nested natural loops with nonconditional headers and multiple exits. */
final class ControlFlowStructurer {
    private final List<ILFunction.Block> blocks;
    private final int exit;
    private final String labelPrefix;
    private final List<List<Integer>> predecessors = new ArrayList<>();
    private final DominanceTree dominators, postdominators;
    private final Map<Integer, BitSet> loops = new HashMap<>();
    private final BitSet emitted = new BitSet();

    ControlFlowStructurer(final List<ILFunction.Block> blocks) {
        this(blocks, "");
    }

    ControlFlowStructurer(final List<ILFunction.Block> blocks, final String labelPrefix) {
        this.blocks = blocks;
        this.labelPrefix = labelPrefix;
        exit = blocks.size();
        for (int i = 0; i <= exit; i++) predecessors.add(new ArrayList<>());
        for (final ILFunction.Block block : blocks)
            for (final int target : block.successors(exit)) predecessors.get(target).add(block.index);
        final int[][] successors = new int[exit + 1][], incoming = new int[exit + 1][];
        for (int i = 0; i < exit; i++) successors[i] = blocks.get(i).successors(exit);
        successors[exit] = new int[0];
        for (int i = 0; i <= exit; i++) incoming[i] = predecessors.get(i).stream().mapToInt(Integer::intValue).toArray();
        dominators = DominanceTree.compute(0, successors, incoming, () -> {});
        postdominators = DominanceTree.compute(exit, incoming, successors, () -> {});
        for (int i = 0; i <= exit; i++)
            if (!dominators.isReachable(i) || !postdominators.isReachable(i))
                throw unsupported("unreachable block or missing exit");
        discoverLoops();
    }

    List<ILFunction.Statement> structure() {
        try {
            final List<ILFunction.Statement> result = region(0, exit, -1, 0);
            if (emitted.cardinality() != exit) throw unsupported("unstructured or unreachable blocks");
            return result;
        }
        catch (final UnsupportedOperationException failure) {
            // The same forward-region algorithm used inside complex loops can
            // structure an entirely acyclic function (e.g. ECJ hash switches).
            // No dispatch variable or duplicated effects are needed.
            if (!loops.isEmpty()) return new ReducibleRegionStructurer(blocks, loops, labelPrefix).structure();
            emitted.clear();
            final BitSet members = new BitSet(exit);
            members.set(0, exit);
            final List<ILFunction.Statement> result = forwardRegion(exit, 0, exit, members);
            if (emitted.cardinality() != exit) throw failure;
            return result;
        }
    }

    private void discoverLoops() {
        for (final ILFunction.Block block : blocks) {
            for (final int target : block.successors(exit)) {
                if (target == exit || !dominators.dominates(target, block.index)) continue;
                final BitSet members = loops.computeIfAbsent(target, key -> new BitSet());
                members.set(target);
                final Deque<Integer> work = new ArrayDeque<>();
                work.add(block.index);
                while (!work.isEmpty()) {
                    final int node = work.removeFirst();
                    if (members.get(node)) continue;
                    if (!dominators.dominates(target, node)) throw unsupported("irreducible loop");
                    members.set(node);
                    work.addAll(predecessors.get(node));
                }
            }
        }
    }

    private List<ILFunction.Statement> region(int node, final int stop, final int activeLoop, final int depth) {
        if (depth > 256) throw unsupported("excessive structure depth");
        final List<ILFunction.Statement> result = new ArrayList<>();
        while (node != stop) {
            if (node == exit || emitted.get(node)) throw unsupported("multiple entries or unexpected exit");
            if (activeLoop >= 0 && !loops.get(activeLoop).get(node))
                throw unsupported("loop exit inside region");
            final ILFunction.Block block = blocks.get(node);
            emitted.set(node);
            if (loops.containsKey(node)) {
                node = emitLoop(block, result, stop, depth);
                continue;
            }
            result.addAll(block.statements);
            if (block.switchValue != null) {
                node = emitSwitch(block, result, activeLoop);
            }
            else if (block.condition == null) {
                // A return is a genuine terminal, even when the enclosing region stops elsewhere.
                node = block.taken < 0 ? exit : block.taken;
                if (node == exit && stop != exit) return result;
            }
            else {
                final int join = immediatePostdominator(node);
                if (join == node) throw unsupported("invalid branch join");
                final ILFunction.Block branch = foldCondition(block, join, activeLoop);
                final List<ILFunction.Statement> taken = region(branch.taken, join, activeLoop, depth + 1);
                final List<ILFunction.Statement> notTaken = region(branch.notTaken, join, activeLoop, depth + 1);
                result.add(new ILFunction.If(branch.condition, taken, notTaken));
                node = join;
            }
        }
        return result;
    }

    /** Group switch labels by actual CFG target. Bytecode layout determines the
     * only legal fall-through order; nonlocal or nonadjacent jumps remain unsupported.
     */
    private int emitSwitch(final ILFunction.Block block, final List<ILFunction.Statement> result,
                           final int activeLoop) {
        final int join = immediatePostdominator(block.index);
        final SortedMap<Integer, ILFunction.Switch.Section> sections = new TreeMap<>();
        for (final Map.Entry<Integer, Integer> entry : block.cases.entrySet())
            sections.computeIfAbsent(entry.getValue(), key -> new ILFunction.Switch.Section()).keys.add(entry.getKey());
        sections.computeIfAbsent(block.defaultTarget, key -> new ILFunction.Switch.Section()).defaultLabel = true;
        final List<Integer> targets = new ArrayList<>(sections.keySet());
        // A label which jumps directly to the join is an empty section.
        if (targets.remove((Integer) join)) targets.add(join);
        final List<ILFunction.Switch.Section> ordered = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            final int start = targets.get(i);
            final int next = i + 1 < targets.size() ? targets.get(i + 1) : -1;
            final ILFunction.Switch.Section section = sections.get(start);
            int node = start;
            while (node != join && node != exit) {
                if (node != start && sections.containsKey(node)) {
                    if (node != next) throw unsupported("nonadjacent switch fall-through");
                    break;
                }
                if (emitted.get(node) || loops.containsKey(node) ||
                    (activeLoop >= 0 && !loops.get(activeLoop).get(node)))
                    throw unsupported("nonlocal switch case");
                final ILFunction.Block body = blocks.get(node);
                if (body.condition != null || body.switchValue != null)
                    throw unsupported("conditional or nested switch case");
                emitted.set(node);
                section.body.addAll(body.statements);
                if (body.taken < 0) {
                    node = exit;
                    break;
                }
                node = body.taken;
            }
            if (node == join && join != exit) section.breakAfter = true;
            ordered.add(section);
        }
        result.add(new ILFunction.Switch(block.switchValue, ordered, block.labels));
        return join;
    }

    /** Collapse short-circuit chains with a common successor, without duplicating
     * shared blocks or hoisting a condition out of its conditional evaluation.
     */
    private ILFunction.Block foldCondition(final ILFunction.Block original, final int join, final int activeLoop) {
        final ILFunction.Block combined = new ILFunction.Block(original.index);
        combined.condition = original.condition;
        combined.taken = original.taken;
        combined.notTaken = original.notTaken;
        while (true) {
            if (foldSuccessor(combined, combined.notTaken, combined.taken, false, join, activeLoop)) continue;
            if (foldSuccessor(combined, combined.taken, combined.notTaken, true, join, activeLoop)) continue;
            return combined;
        }
    }

    private boolean foldSuccessor(final ILFunction.Block combined, final int child, final int shared,
                                  final boolean invert, final int join, final int activeLoop) {
        if (child == join || child == exit || emitted.get(child) || loops.containsKey(child) ||
            predecessors.get(child).size() != 1 || (activeLoop >= 0 && !loops.get(activeLoop).get(child)))
            return false;
        final ILFunction.Block next = blocks.get(child);
        if (next.condition == null || !next.statements.isEmpty() ||
            (next.taken != shared && next.notTaken != shared)) return false;
        final ILFunction.Expression first = invert ? not(combined.condition) : combined.condition;
        final ILFunction.Expression second = next.taken == shared ? next.condition : not(next.condition);
        combined.condition = new ILFunction.Binary(org.objectweb.asm.Type.BOOLEAN_TYPE, first, "||", second);
        combined.taken = shared;
        combined.notTaken = next.taken == shared ? next.notTaken : next.taken;
        emitted.set(child);
        return true;
    }

    private static ILFunction.Expression not(final ILFunction.Expression expression) {
        return new ILFunction.Value(org.objectweb.asm.Type.BOOLEAN_TYPE, "!(" + expression.render() + ")");
    }

    private int emitLoop(final ILFunction.Block header, final List<ILFunction.Statement> result, final int stop, final int depth) {
        final BitSet members = loops.get(header.index);
        if (header.condition == null) throw unsupported("loop without conditional header");
        final boolean takenInside = members.get(header.taken);
        if (takenInside == members.get(header.notTaken)) throw unsupported("loop without single conditional exit");
        final int body = takenInside ? header.taken : header.notTaken;
        final int normalExit = takenInside ? header.notTaken : header.taken;
        // A compiler may route the normal condition exit through an empty
        // goto block while a break jumps straight to the next loop. Only
        // skip exclusively owned, effect-free trampolines, not shared code
        // or the enclosing structured region's stop.
        int after = normalExit;
        int previous = header.index;
        while (after != stop && after != exit && !members.get(after) && !emitted.get(after) &&
               !loops.containsKey(after) && predecessors.get(after).size() == 1 &&
               predecessors.get(after).get(0) == previous) {
            final ILFunction.Block trampoline = blocks.get(after);
            if (!trampoline.statements.isEmpty() || trampoline.condition != null ||
                trampoline.switchValue != null || trampoline.taken < 0 ||
                members.get(trampoline.taken)) break;
            emitted.set(after);
            previous = after;
            after = trampoline.taken;
        }
        boolean complex = false;
        for (int i = members.nextSetBit(0); i >= 0; i = members.nextSetBit(i + 1)) {
            for (final int target : blocks.get(i).successors(exit))
                if (i != header.index && !members.get(target)) complex = true;
        }
        final ILFunction.Expression condition = takenInside ? header.condition : not(header.condition);
        if (!complex) {
            final BitSet before = (BitSet) emitted.clone();
            try {
                result.add(new ILFunction.Loop(condition, header.statements, region(body, header.index, header.index, depth + 1)));
                return after;
            }
            catch (final UnsupportedOperationException unsupportedRegion) {
                // Retry a reducible acyclic body without duplicating already emitted nodes.
                emitted.clear();
                emitted.or(before);
            }
        }
        result.add(new ILFunction.Loop(condition, header.statements,
            forwardRegion(header.index, body, after, members), loopLabel(header.index)));
        return after;
    }

    /**
     * For a natural loop, include dominated, single-successor exit corridors
     * ending at the normal continuation (or return). Removing the backedge
     * leaves a DAG for this subset. For an acyclic function, the synthetic exit
     * acts as the header and the initial members already contain every block.
     * Topologically order the region and represent forward jumps with nested
     * labeled Java blocks, without duplicating effects or inventing a state machine.
     */
    private List<ILFunction.Statement> forwardRegion(final int header, final int body, final int after,
                                                       final BitSet naturalMembers) {
        final BitSet members = (BitSet) naturalMembers.clone();
        final Deque<Integer> work = new ArrayDeque<>();
        for (int i = members.nextSetBit(0); i >= 0; i = members.nextSetBit(i + 1))
            if (i != header)
                for (final int target : blocks.get(i).successors(exit)) work.add(target);
        while (!work.isEmpty()) {
            final int node = work.removeFirst();
            if (node == after || node == exit || members.get(node)) continue;
            if (emitted.get(node) || !dominators.dominates(header, node) ||
                blocks.get(node).condition != null || blocks.get(node).switchValue != null)
                throw unsupported("multiple loop exits");
            members.set(node);
            for (final int target : blocks.get(node).successors(exit)) work.add(target);
        }
        members.clear(header);
        // Every entry to the extended body is from the loop header or the body
        // itself. Do not steal shared code belonging to an enclosing region.
        final BitSet trampolines = new BitSet();
        for (int node = members.nextSetBit(0); node >= 0; node = members.nextSetBit(node + 1)) {
            if (emitted.get(node)) throw unsupported("overlapping loop bodies");
            for (final int predecessor : predecessors.get(node))
                if (!members.get(predecessor) && (predecessor != header || node != body))
                    throw unsupported("multiple loop entries");
            final ILFunction.Block block = blocks.get(node);
            if (node != body && block.statements.isEmpty() && block.condition == null &&
                block.switchValue == null && block.taken >= 0) trampolines.set(node);
        }
        // Empty goto-only blocks carry no effects and merely introduce labels.
        // Collapse them before grouping switch targets and ordering the DAG.
        members.andNot(trampolines);
        final int[] inDegree = new int[exit];
        for (int node = members.nextSetBit(0); node >= 0; node = members.nextSetBit(node + 1))
            for (final int target : forwardSuccessors(node, trampolines))
                if (members.get(target)) inDegree[target]++;
        final PriorityQueue<Integer> ready = new PriorityQueue<>();
        for (int node = members.nextSetBit(0); node >= 0; node = members.nextSetBit(node + 1))
            if (inDegree[node] == 0) ready.add(node);
        final List<Integer> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            final int node = ready.remove();
            order.add(node);
            for (final int target : forwardSuccessors(node, trampolines))
                if (members.get(target) && --inDegree[target] == 0) ready.add(target);
        }
        if (order.size() != members.cardinality() || order.isEmpty() || order.get(0) != body)
            throw unsupported("complex loop body contains an additional cycle or entry");
        // Only non-adjacent forward edges need a label. A label encloses the
        // prefix before its target, so breaking it executes that target next.
        final BitSet labels = new BitSet();
        final int[] positions = new int[exit];
        Arrays.fill(positions, -1);
        for (int i = 0; i < order.size(); i++) positions[order.get(i)] = i;
        for (int i = 0; i < order.size(); i++)
            for (final int target : forwardSuccessors(order.get(i), trampolines))
                if (members.get(target) && positions[target] != i + 1) labels.set(target);
        if (labels.cardinality() > 256) throw unsupported("excessive labeled region depth");
        emitted.or(trampolines);
        List<ILFunction.Statement> result = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            final int node = order.get(i);
            final int next = i + 1 < order.size() ? order.get(i + 1) : header;
            if (labels.get(node)) {
                final ILFunction.LabeledBlock prefix = new ILFunction.LabeledBlock(blockLabel(node), result);
                result = new ArrayList<>();
                result.add(prefix);
            }
            final ILFunction.Block block = blocks.get(node);
            emitted.set(node);
            result.addAll(block.statements);
            if (block.switchValue != null) {
                final Map<Integer, ILFunction.Switch.Section> sections = new LinkedHashMap<>();
                for (final Map.Entry<Integer, Integer> entry : block.cases.entrySet())
                    sections.computeIfAbsent(forwardTarget(entry.getValue(), trampolines), key -> new ILFunction.Switch.Section()).keys.add(entry.getKey());
                sections.computeIfAbsent(forwardTarget(block.defaultTarget, trampolines), key -> new ILFunction.Switch.Section()).defaultLabel = true;
                for (final Map.Entry<Integer, ILFunction.Switch.Section> entry : sections.entrySet()) {
                    final ILFunction.Switch.Section section = entry.getValue();
                    forwardJump(section.body, entry.getKey(), next, header, after, labels);
                    // An adjacent target must exit the switch, not fall through
                    // into another section. All other paths have explicit jumps.
                    section.breakAfter = section.body.isEmpty();
                }
                result.add(new ILFunction.Switch(block.switchValue, new ArrayList<>(sections.values()), block.labels));
            }
            else if (block.condition != null) {
                final List<ILFunction.Statement> taken = new ArrayList<>(), notTaken = new ArrayList<>();
                forwardJump(taken, forwardTarget(block.taken, trampolines), next, header, after, labels);
                forwardJump(notTaken, forwardTarget(block.notTaken, trampolines), next, header, after, labels);
                result.add(new ILFunction.If(block.condition, taken, notTaken));
            }
            else if (block.taken >= 0) forwardJump(result, forwardTarget(block.taken, trampolines), next, header, after, labels);
            // Terminal blocks already contain their return statement.
        }
        return result;
    }

    private int forwardTarget(int target, final BitSet trampolines) {
        int remaining = trampolines.cardinality();
        while (trampolines.get(target)) {
            if (remaining-- == 0) throw unsupported("cyclic jump trampolines");
            target = blocks.get(target).taken;
        }
        return target;
    }

    private Set<Integer> forwardSuccessors(final int node, final BitSet trampolines) {
        final Set<Integer> targets = new LinkedHashSet<>();
        for (final int target : blocks.get(node).successors(exit)) targets.add(forwardTarget(target, trampolines));
        return targets;
    }

    private void forwardJump(final List<ILFunction.Statement> statements, final int target,
                                    final int next, final int header, final int after, final BitSet labels) {
        if (target == next) return;
        if (target == header) statements.add(new ILFunction.Jump("continue", loopLabel(header)));
        else if (target == after) statements.add(new ILFunction.Jump("break", loopLabel(header)));
        else if (labels.get(target)) statements.add(new ILFunction.Jump("break", blockLabel(target)));
        else throw unsupported("unstructured complex loop edge");
    }

    private String loopLabel(final int header) { return labelPrefix + "loop_" + header; }
    private String blockLabel(final int node) { return labelPrefix + "block_" + node; }

    private int immediatePostdominator(final int node) {
        final int join = postdominators.immediateDominator(node);
        if (join < 0) throw unsupported("missing postdominator");
        return join;
    }

    private static UnsupportedOperationException unsupported(final String message) {
        return new UnsupportedOperationException("Modern engine: " + message);
    }
}
