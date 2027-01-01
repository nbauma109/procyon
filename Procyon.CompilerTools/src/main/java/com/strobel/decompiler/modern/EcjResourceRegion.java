/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.util.*;
import java.util.function.Function;

import static org.objectweb.asm.Opcodes.*;

/** Recognizes ECJ's contiguous, empty-stack resource cleanup chains. */
final class EcjResourceRegion {
    final int start, end, handler, handlerEnd, limit, resource;
    final Type resourceType;
    private final int order, lastOrder;

    private EcjResourceRegion(final int start, final int end, final int handler, final int handlerEnd,
                              final int limit, final int resource, final Type resourceType,
                              final int order, final int lastOrder) {
        this.start = start;
        this.end = end;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.limit = limit;
        this.resource = resource;
        this.resourceType = resourceType;
        this.order = order;
        this.lastOrder = lastOrder;
    }

    static List<EcjResourceRegion> recognize(final MethodNode method, final BlockBuilder graph,
                                            final Frame<BasicValue>[] frames, final JavaTypeNames names) {
        final List<TryCatchBlockNode> table = method.tryCatchBlocks;
        if (table.size() < 2) return Collections.emptyList();
        for (final TryCatchBlockNode entry : table)
            if (entry.type != null || entry.visibleTypeAnnotations != null && !entry.visibleTypeAnnotations.isEmpty() ||
                entry.invisibleTypeAnnotations != null && !entry.invisibleTypeAnnotations.isEmpty())
                return Collections.emptyList();
        final List<EcjResourceRegion> regions = new ArrayList<>();
        final Map<Integer, Set<Integer>> scratch = new HashMap<>();
        final Map<Integer, List<int[]>> lifetimes = new HashMap<>();
        final List<AbstractInsnNode> code = graph.code;
        for (int i = 0; i < table.size();) {
            final int first = i;
            final int primary = variable(code, boundary(graph, table.get(i).handler), ASTORE);
            if (primary < 0) return Collections.emptyList();
            int secondary = -1;
            final Set<Integer> chainScratch = new HashSet<>();
            for (;;) {
                if (i + 1 >= table.size()) return Collections.emptyList();
                final TryCatchBlockNode h = table.get(i), next = table.get(i + 1);
                final int start = boundary(graph, h.start), end = boundary(graph, h.end),
                    handler = boundary(graph, h.handler), nextHandler = boundary(graph, next.handler);
                final int exceptionalClose = i == first ? handler + 1 : handler + 12;
                final int handlerEnd = exceptionalClose + 6;
                if (start >= end || end + 5 != handler || handlerEnd > code.size()) return Collections.emptyList();
                final int resource = variable(code, end, ALOAD);
                final MethodInsnNode close = close(code, end + 3);
                final MethodInsnNode exceptional = close(code, exceptionalClose + 3);
                if (resource < 0 || close == null || exceptional == null || resource == primary ||
                    !same(close, exceptional) || !names.isAutoCloseable(close.owner) ||
                    variable(code, end + 2, ALOAD) != resource ||
                    variable(code, exceptionalClose, ALOAD) != resource ||
                    variable(code, exceptionalClose + 2, ALOAD) != resource ||
                    !jump(graph, exceptionalClose + 1, IFNULL, exceptionalClose + 4) ||
                    variable(code, exceptionalClose + 4, ALOAD) != primary ||
                    opcode(code, exceptionalClose + 5) != ATHROW) return Collections.emptyList();
                final int candidateSecondary = variable(code, nextHandler, ASTORE);
                if (candidateSecondary < 0 || candidateSecondary == primary || candidateSecondary == resource ||
                    secondary >= 0 && secondary != candidateSecondary ||
                    !merge(graph, nextHandler, primary, candidateSecondary)) return Collections.emptyList();
                secondary = candidateSecondary;
                final int nextStart = boundary(graph, next.start), nextEnd = boundary(graph, next.end);
                if (nextStart > start || nextEnd != handlerEnd || nextHandler < handlerEnd)
                    return Collections.emptyList();
                final boolean last = nextHandler == handlerEnd;
                final int limit = last ? nextHandler + 14 : handlerEnd;
                if (limit > code.size() || last && (variable(code, nextHandler + 12, ALOAD) != primary ||
                    opcode(code, nextHandler + 13) != ATHROW) ||
                    !jump(graph, end + 1, IFNULL, limit) || !jump(graph, end + 4, GOTO, limit))
                    return Collections.emptyList();
                final Type type = Type.getObjectType(close.owner);
                if (!emptyStack(method, graph, frames, start, resource, type) ||
                    !emptyStack(method, graph, frames, end, resource, type)) return Collections.emptyList();
                for (int at = start; at < end; at++) {
                    final AbstractInsnNode insn = code.get(at);
                    final int op = insn.getOpcode();
                    if (op >= IRETURN && op <= RETURN || writes(insn, resource)) return Collections.emptyList();
                }
                // The shared locals may occur only in this chain's synthetic
                // handlers and initial null stores, never in the user body.
                for (int at = handler; at < handlerEnd; at++) chainScratch.add(at);
                regions.add(new EcjResourceRegion(start, end, handler, handlerEnd, limit, resource, type, i, i + 1));
                if (last) {
                    if (nextStart < 4 || opcode(code, nextStart - 4) != ACONST_NULL ||
                        variable(code, nextStart - 3, ASTORE) != primary ||
                        opcode(code, nextStart - 2) != ACONST_NULL ||
                        variable(code, nextStart - 1, ASTORE) != secondary) return Collections.emptyList();
                    final int init = nextStart - 4;
                    if (!isolatedEntry(graph, init, limit) ||
                        !registerLifetime(lifetimes, primary, init, limit) ||
                        !registerLifetime(lifetimes, secondary, init, limit))
                        return Collections.emptyList();
                    for (int at = init; at < nextStart; at++) chainScratch.add(at);
                    for (int at = nextHandler; at < limit; at++) chainScratch.add(at);
                    scratch.computeIfAbsent(primary, k -> new HashSet<>()).addAll(chainScratch);
                    scratch.computeIfAbsent(secondary, k -> new HashSet<>()).addAll(chainScratch);
                    i += 2;
                    break;
                }
                i++;
            }
        }
        for (int i = 0; i < code.size(); i++) {
            final AbstractInsnNode insn = code.get(i);
            if (insn instanceof VarInsnNode) {
                final Set<Integer> allowed = scratch.get(((VarInsnNode) insn).var);
                if (allowed != null && !allowed.contains(i)) return Collections.emptyList();
                final int op = insn.getOpcode(), slot = ((VarInsnNode) insn).var;
                if ((op == LSTORE || op == DSTORE) && scratch.containsKey(slot + 1))
                    return Collections.emptyList();
            }
            if (insn instanceof IincInsnNode && scratch.containsKey(((IincInsnNode) insn).var))
                return Collections.emptyList();
        }
        return regions;
    }

    private static boolean registerLifetime(final Map<Integer, List<int[]>> lifetimes,
                                            final int slot, final int start, final int end) {
        final List<int[]> ranges = lifetimes.computeIfAbsent(slot, key -> new ArrayList<>());
        for (final int[] r : ranges)
            if (r[0] < end && r[1] > start) return false;
        ranges.add(new int[]{start, end});
        return true;
    }

    private static boolean isolatedEntry(final BlockBuilder graph, final int init, final int limit) {
        for (int i = 0; i < graph.code.size(); i++) {
            final AbstractInsnNode insn = graph.code.get(i);
            final List<LabelNode> targets = new ArrayList<>();
            if (insn instanceof JumpInsnNode) targets.add(((JumpInsnNode) insn).label);
            if (insn instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                targets.add(sw.dflt);
                targets.addAll(sw.labels);
            }
            if (insn instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                targets.add(sw.dflt);
                targets.addAll(sw.labels);
            }
            for (final LabelNode label : targets) {
                final int target = boundary(graph, label);
                if (target > init && target < limit &&
                    (i < init || i >= limit || target < init + 4)) return false;
            }
        }
        return true;
    }

    private static boolean merge(final BlockBuilder g, final int h, final int p, final int s) {
        final List<AbstractInsnNode> c = g.code;
        if (h + 12 > c.size() || variable(c, h + 1, ALOAD) != p || !jump(g, h + 2, IFNONNULL, h + 6) ||
            variable(c, h + 3, ALOAD) != s || variable(c, h + 4, ASTORE) != p ||
            !jump(g, h + 5, GOTO, h + 12) || variable(c, h + 6, ALOAD) != p ||
            variable(c, h + 7, ALOAD) != s || !jump(g, h + 8, IF_ACMPEQ, h + 12) ||
            variable(c, h + 9, ALOAD) != p || variable(c, h + 10, ALOAD) != s ||
            !(c.get(h + 11) instanceof MethodInsnNode)) return false;
        final MethodInsnNode call = (MethodInsnNode)c.get(h + 11);
        return call.getOpcode() == INVOKEVIRTUAL && !call.itf && "java/lang/Throwable".equals(call.owner) &&
            "addSuppressed".equals(call.name) && "(Ljava/lang/Throwable;)V".equals(call.desc);
    }

    private static boolean writes(final AbstractInsnNode insn, final int slot) {
        if (insn instanceof IincInsnNode) return ((IincInsnNode) insn).var == slot;
        if (!(insn instanceof VarInsnNode)) return false;
        final int op = insn.getOpcode(), var = ((VarInsnNode) insn).var;
        return op >= ISTORE && op <= ASTORE && (var == slot || (op == LSTORE || op == DSTORE) && var + 1 == slot);
    }

    private static boolean emptyStack(final MethodNode method, final BlockBuilder graph,
                                      final Frame<BasicValue>[] frames, final int index, final int resource, final Type type) {
        final Frame<BasicValue> f = frames[method.instructions.indexOf(graph.code.get(index))];
        return f != null && f.getStackSize() == 0 && type.equals(f.getLocal(resource).getType());
    }

    private static int boundary(final BlockBuilder graph, final LabelNode label) {
        final int b = graph.blockBoundary(label);
        return b == graph.starts.size() ? graph.code.size() : graph.starts.get(b);
    }

    private static int opcode(final List<AbstractInsnNode> code, final int i) {
        return i >= 0 && i < code.size() ? code.get(i).getOpcode() : -1;
    }

    private static int variable(final List<AbstractInsnNode> code, final int index, final int op) {
        return opcode(code, index) == op ? ((VarInsnNode) code.get(index)).var : -1;
    }

    private static boolean jump(final BlockBuilder g, final int i, final int op, final int target) {
        return opcode(g.code, i) == op && boundary(g, ((JumpInsnNode) g.code.get(i)).label) == target;
    }

    private static MethodInsnNode close(final List<AbstractInsnNode> code, final int i) {
        if (!(code.get(i) instanceof MethodInsnNode)) return null;
        final MethodInsnNode m = (MethodInsnNode) code.get(i);
        return (m.getOpcode() == INVOKEVIRTUAL || m.getOpcode() == INVOKEINTERFACE) &&
            "close".equals(m.name) && "()V".equals(m.desc) ? m : null;
    }

    private static boolean same(final MethodInsnNode a, final MethodInsnNode b) {
        return a.getOpcode() == b.getOpcode() && a.owner.equals(b.owner) && a.itf == b.itf;
    }

    static List<ILFunction.Statement> structure(final List<ILFunction.Block> original, final BlockBuilder graph,
                                                final MethodNode method, final List<EcjResourceRegion> regions,
                                                final JavaTypeNames names,
                                                final Function<EcjResourceRegion, ILFunction.Expression> resource,
                                                final Function<EcjResourceRegion, String> resourceName) {
        final int exit = original.size();
        final NavigableMap<Integer, ILFunction.Block> blocks = new TreeMap<>();
        for (final ILFunction.Block b : original) blocks.put(b.index, b);
        final Set<Integer> consumed = new HashSet<>();
        for (final EcjResourceRegion r : regions) {
            final int start = block(graph, r.start), end = block(graph, r.end), limit = block(graph, r.limit);
            if (!blocks.containsKey(start) || !blocks.containsKey(end) || !blocks.containsKey(limit))
                throw unsupported();
            for (final ILFunction.Block b : blocks.values()) {
                final boolean inside = b.index >= start && b.index < limit;
                for (final int target : b.successors(exit)) {
                    final boolean targetInside = target >= start && target < limit;
                    if (!inside && targetInside && target != start ||
                        inside && !targetInside && target != limit && target != exit) throw unsupported();
                }
            }
            // All still-active exception regions must enclose the replacement
            // uniformly, or be disjoint; no earlier handler may intercept it.
            for (int i = 0; i < method.tryCatchBlocks.size(); i++) {
                if (i == r.order || i == r.lastOrder || consumed.contains(i)) continue;
                final TryCatchBlockNode h = method.tryCatchBlocks.get(i);
                final int a = boundary(graph,h.start), z = boundary(graph,h.end), target = boundary(graph,h.handler);
                if (target >= r.start && target < r.limit ||
                    a < r.limit && z > r.start && (a > r.start || z < r.limit || i < r.order))
                    throw unsupported();
            }
            final List<ILFunction.Statement> body = TypedExceptionStructurer.slice(blocks, start, end, end, -1);
            final ILFunction.Block replacement = new ILFunction.Block(start);
            replacement.statements.add(new ILFunction.TryResource(body, names.javaType(r.resourceType),
                resourceName.apply(r), resource.apply(r), true));
            replacement.taken = limit;
            blocks.subMap(start,true,limit,false).clear();
            blocks.put(start,replacement);
            consumed.add(r.order);
            if (r.limit != r.handlerEnd) consumed.add(r.lastOrder);
        }
        return TypedExceptionStructurer.slice(blocks, 0, exit, -1, -1);
    }

    private static int block(final BlockBuilder graph, final int index) {
        if (index == graph.code.size()) return graph.starts.size();
        final int block = graph.starts.indexOf(index);
        if (block < 0) throw unsupported();
        return block;
    }

    private static UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported ECJ resource region");
    }
}
