package com.strobel.decompiler.modern;

import java.util.*;

/** Structured regions over a JVM basic-block graph. The supported loop form has a single
 * header, one condition and a single exit; unsupported regions are rejected. */
final class ControlFlowStructurer {
    private final List<ILFunction.Block> blocks;
    private final int exit;
    private final List<List<Integer>> predecessors = new ArrayList<>();
    private final DominanceTree dominators, postdominators;
    private final Map<Integer, BitSet> loops = new HashMap<>();
    private final BitSet emitted = new BitSet();

    ControlFlowStructurer(final List<ILFunction.Block> blocks) {
        this.blocks = blocks;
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
        final List<ILFunction.Statement> result = region(0, exit, -1, 0);
        if (emitted.cardinality() != exit) throw unsupported("unstructured or unreachable blocks");
        return result;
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
                node = emitLoop(block, result, depth);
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
        result.add(new ILFunction.Switch(block.switchValue, ordered));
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

    private int emitLoop(final ILFunction.Block header, final List<ILFunction.Statement> result, final int depth) {
        final BitSet members = loops.get(header.index);
        if (header.condition == null) throw unsupported("loop without conditional header");
        final boolean takenInside = members.get(header.taken);
        if (takenInside == members.get(header.notTaken)) throw unsupported("loop without single conditional exit");
        final int body = takenInside ? header.taken : header.notTaken;
        final int after = takenInside ? header.notTaken : header.taken;
        for (int i = members.nextSetBit(0); i >= 0; i = members.nextSetBit(i + 1))
            for (final int target : blocks.get(i).successors(exit))
                if (!members.get(target) && (i != header.index || target != after))
                    throw unsupported("multiple loop exits");
        final ILFunction.Expression condition = takenInside ? header.condition :
            not(header.condition);
        result.add(new ILFunction.Loop(condition, header.statements, region(body, header.index, header.index, depth + 1)));
        return after;
    }

    private int immediatePostdominator(final int node) {
        final int join = postdominators.immediateDominator(node);
        if (join < 0) throw unsupported("missing postdominator");
        return join;
    }

    private static UnsupportedOperationException unsupported(final String message) {
        return new UnsupportedOperationException("Modern engine: " + message);
    }
}
