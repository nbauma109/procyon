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
import org.objectweb.asm.Type;

/**
 * Fallback for reducible CFGs with nested natural loops and multiple exits.
 * Collapse immediate child loops to DAG nodes, topologically order each scope,
 * and represent cross-region forward edges with lexical labeled breaks.
 * A backedge to any enclosing loop header becomes a labeled continue.
 * Every block is emitted once; no synthetic program counter is introduced.
 */
final class ReducibleRegionStructurer {
    private final List<ILFunction.Block> blocks;
    private final int exit;
    private final String labelPrefix;
    private final Scope root;
    private final Map<Integer, Scope> loops = new HashMap<>();
    private final Scope[] owners;

    private static final class Scope {
        final int header;
        final BitSet members;
        Scope parent;
        final Map<Integer, Scope> children = new TreeMap<>();
        final List<Integer> order = new ArrayList<>();
        Scope(final int header, final BitSet members) {
            this.header = header;
            this.members = members;
        }
    }

    ReducibleRegionStructurer(final List<ILFunction.Block> blocks, final Map<Integer, BitSet> naturalLoops,
                             final String labelPrefix) {
        this.blocks = blocks;
        this.labelPrefix = labelPrefix;
        exit = blocks.size();
        final BitSet all = new BitSet(exit);
        all.set(0, exit);
        root = new Scope(-1, all);
        owners = new Scope[exit];
        for (final Map.Entry<Integer, BitSet> entry : naturalLoops.entrySet())
            loops.put(entry.getKey(), new Scope(entry.getKey(), entry.getValue()));
        for (final Scope scope : loops.values()) {
            Scope parent = root;
            for (final Scope other : loops.values()) {
                if (scope == other || !scope.members.intersects(other.members)) continue;
                if (scope.members.equals(other.members)) throw unsupported("equal loop regions");
                if (contains(other.members, scope.members)) {
                    if (parent == root || contains(parent.members, other.members)) parent = other;
                }
                else if (!contains(scope.members, other.members)) throw unsupported("overlapping loop regions");
            }
            scope.parent = parent;
            parent.children.put(scope.header, scope);
        }
        prepare(root, 0);
        // Every external entry into a loop must target its header.
        for (final ILFunction.Block block : blocks) {
            for (final int target : block.successors(exit)) {
                if (target == exit) continue;
                for (Scope scope = owners[target]; scope != root; scope = scope.parent)
                    if (!scope.members.get(block.index) && target != scope.header)
                        throw unsupported("non-header loop entry");
            }
        }
    }

    private static boolean contains(final BitSet outer, final BitSet inner) {
        final BitSet remaining = (BitSet) inner.clone();
        remaining.andNot(outer);
        return remaining.isEmpty();
    }

    private void prepare(final Scope scope, final int depth) {
        if (depth > 128) throw unsupported("excessive loop depth");
        final BitSet direct = (BitSet) scope.members.clone();
        for (final Scope child : scope.children.values()) {
            direct.andNot(child.members);
            prepare(child, depth + 1);
        }
        for (int node = direct.nextSetBit(0); node >= 0; node = direct.nextSetBit(node + 1)) owners[node] = scope;
        final Map<Integer, Set<Integer>> edges = new TreeMap<>();
        final Map<Integer, Integer> indegree = new TreeMap<>();
        for (int node = direct.nextSetBit(0); node >= 0; node = direct.nextSetBit(node + 1))
            edges.put(node, new LinkedHashSet<>());
        for (final int child : scope.children.keySet()) edges.put(child, new LinkedHashSet<>());
        for (final int node : edges.keySet()) indegree.put(node, 0);
        for (int node = scope.members.nextSetBit(0); node >= 0; node = scope.members.nextSetBit(node + 1)) {
            final int from = group(scope, node);
            for (final int target : blocks.get(node).successors(exit)) {
                if (!scope.members.get(target) || target == scope.header) continue;
                final int to = group(scope, target);
                if (from != to && edges.get(from).add(to)) indegree.put(to, indegree.get(to) + 1);
            }
        }
        final PriorityQueue<Integer> ready = new PriorityQueue<>();
        indegree.forEach((node, count) -> { if (count == 0) ready.add(node); });
        while (!ready.isEmpty()) {
            final int node = ready.remove();
            scope.order.add(node);
            for (final int target : edges.get(node))
                if (indegree.compute(target, (k, n) -> n - 1) == 0) ready.add(target);
        }
        final int entry = scope == root ? 0 : scope.header;
        if (scope.order.size() != edges.size() || scope.order.isEmpty() || scope.order.get(0) != entry ||
            scope.order.size() > 256)
            throw unsupported("cyclic or oversized collapsed region");
    }

    private int group(final Scope scope, final int node) {
        for (final Scope child : scope.children.values())
            if (child.members.get(node)) return child.header;
        return node;
    }

    List<ILFunction.Statement> structure() { return emit(root); }

    private List<ILFunction.Statement> emit(final Scope scope) {
        List<ILFunction.Statement> result = new ArrayList<>();
        for (int i = 0; i < scope.order.size(); i++) {
            final int node = scope.order.get(i);
            if (i != 0) {
                final ILFunction.LabeledBlock prefix = new ILFunction.LabeledBlock(blockLabel(node), result);
                result = new ArrayList<>();
                result.add(prefix);
            }
            final Scope child = scope.children.get(node);
            if (child != null) {
                result.add(new ILFunction.Loop(new ILFunction.Value(Type.BOOLEAN_TYPE, "true"),
                    Collections.emptyList(), emit(child), loopLabel(node)));
                continue;
            }
            final ILFunction.Block block = blocks.get(node);
            result.addAll(block.statements);
            if (block.switchValue != null) {
                final Map<Integer, ILFunction.Switch.Section> sections = new LinkedHashMap<>();
                for (final Map.Entry<Integer, Integer> entry : block.cases.entrySet())
                    sections.computeIfAbsent(entry.getValue(), key -> new ILFunction.Switch.Section()).keys.add(entry.getKey());
                sections.computeIfAbsent(block.defaultTarget, key -> new ILFunction.Switch.Section()).defaultLabel = true;
                for (final Map.Entry<Integer, ILFunction.Switch.Section> entry : sections.entrySet())
                    jump(entry.getValue().body, scope, node, entry.getKey());
                result.add(new ILFunction.Switch(block.switchValue, new ArrayList<>(sections.values()), block.labels));
            }
            else if (block.condition != null) {
                final List<ILFunction.Statement> taken = new ArrayList<>(), notTaken = new ArrayList<>();
                jump(taken, scope, node, block.taken);
                jump(notTaken, scope, node, block.notTaken);
                result.add(new ILFunction.If(block.condition, taken, notTaken));
            }
            else if (block.taken >= 0) jump(result, scope, node, block.taken);
        }
        return result;
    }

    private void jump(final List<ILFunction.Statement> result, final Scope from, final int node, final int target) {
        if (target == exit) throw unsupported("nonterminal edge to method exit");
        for (Scope scope = from; scope != null; scope = scope.parent) {
            if (target == scope.header) {
                result.add(new ILFunction.Jump("continue", loopLabel(target)));
                return;
            }
            if (!scope.members.get(target)) continue;
            final int to = group(scope, target), source = group(scope, node);
            if (to != target || scope.order.indexOf(to) <= scope.order.indexOf(source))
                throw unsupported("nonforward region edge");
            result.add(new ILFunction.Jump("break", blockLabel(target)));
            return;
        }
        throw unsupported("unowned loop edge");
    }

    private String loopLabel(final int node) { return labelPrefix + "loop_" + node; }
    private String blockLabel(final int node) { return labelPrefix + "block_" + node; }
    private static UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: " + feature);
    }
}
