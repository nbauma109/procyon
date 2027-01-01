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
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.util.*;
import java.util.function.Function;

import static org.objectweb.asm.Opcodes.*;

/** Shared original block identities for resource and outer exception regions.
 * Only verified complete contractions may remove an exception-table entry. */
final class MixedExceptionRegions {
    static NavigableMap<Integer, ILFunction.Block> activeBlocks(final List<ILFunction.Block> original) {
        final NavigableMap<Integer, ILFunction.Block> blocks = new TreeMap<>();
        for (final ILFunction.Block b : original) blocks.put(b.index, b);
        return blocks;
    }

    static final class Protection {
        final int handler, firstOrder;
        final List<int[]> ranges = new ArrayList<>();

        Protection(final int handler, final int firstOrder) {
            this.handler = handler;
            this.firstOrder = firstOrder;
        }

        boolean compatible(final int start, final int end, final int exceptionalStart,
                           final int exceptionalEnd, final int priority) {
            final boolean covered = overlap(start, start + 1) == 1;
            return (!covered || firstOrder > priority) &&
                overlap(start, end) == (covered ? end - start : 0) &&
                overlap(exceptionalStart, exceptionalEnd) == (covered ? exceptionalEnd - exceptionalStart : 0);
        }

        private int overlap(final int start, final int end) {
            int overlap = 0;
            for (final int[] range : ranges)
                overlap += Math.max(0, Math.min(end, range[1]) - Math.max(start, range[0]));
            return overlap;
        }
    }

    static List<ILFunction.Statement> structure(final List<ILFunction.Block> original, final BlockBuilder graph,
                                                final MethodNode method, final List<ResourceRegion> resources,
                                                final List<EcjResourceRegion> ecjResources,
                                                final List<List<ILFunction.Expression>> stacks, final JavaTypeNames names,
                                                final TerminalFinally cleanup,
                                                final Function<ResourceRegion, ILFunction.Expression> resource,
                                                final Function<ResourceRegion, String> resourceName,
                                                final Function<EcjResourceRegion, ILFunction.Expression> ecjResource,
                                                final Function<EcjResourceRegion, String> ecjResourceName) {
        final NavigableMap<Integer, ILFunction.Block> blocks = activeBlocks(original);
        final Set<Integer> consumed = new HashSet<>();
        for (final ResourceRegion r : resources) {
            consumed.add(r.body.handler);
            consumed.add(r.suppress.handler);
        }
        final Set<Integer> ecjConsumed = new HashSet<>();
        for (final EcjResourceRegion r : ecjResources) r.collectHandlers(ecjConsumed);
        final List<TryCatchBlockNode> remaining = new ArrayList<>();
        final Map<Integer, Protection> external = new LinkedHashMap<>();
        boolean ecjPrefixEnded = false;
        for (int i = 0; i < method.tryCatchBlocks.size(); i++) {
            final TryCatchBlockNode h = method.tryCatchBlocks.get(i);
            final int handler = graph.instructionBoundary(h.handler);
            if (h.type != null) ecjPrefixEnded = true;
            if (consumed.contains(handler) || ecjConsumed.contains(handler)) {
                if (consumed.contains(handler) && !"java/lang/Throwable".equals(h.type) ||
                    ecjConsumed.contains(handler) && (h.type != null || ecjPrefixEnded) ||
                    h.visibleTypeAnnotations != null && !h.visibleTypeAnnotations.isEmpty() ||
                    h.invisibleTypeAnnotations != null && !h.invisibleTypeAnnotations.isEmpty())
                    throw unsupported("shared resource handler");
                continue;
            }
            if (cleanup != null && handler == cleanup.handler) continue;
            if (h.type == null) throw unsupported("unrecognized enclosing catch-all");
            remaining.add(h);
            Protection protection = external.get(handler);
            if (protection == null) external.put(handler, protection = new Protection(handler, i));
            final int start = graph.instructionBoundary(h.start), end = graph.instructionBoundary(h.end);
            for (final int[] range : protection.ranges)
                if (start < range[1] && end > range[0]) throw unsupported("overlapping shared protection");
            protection.ranges.add(new int[]{start, end});
        }
        final Set<Integer> erased = new HashSet<>();
        final List<ILFunction.Statement> finallyBody = cleanup == null ? null : cleanup.erase(blocks, graph, erased);
        if (!resources.isEmpty() && !ecjResources.isEmpty())
            throw unsupported("mixed resource protocols");
        if (!ecjResources.isEmpty())
            EcjResourceRegion.contractAll(blocks, original.size(), graph, method, ecjResources, stacks, names,
                ecjResource, ecjResourceName, new ArrayList<>(external.values()));
        else new ResourceRegionStructurer(blocks, original.size(), graph, names)
            .contractAll(resources, resource, resourceName, new ArrayList<>(external.values()));
        final List<ILFunction.Statement> body = remaining.isEmpty() ?
            TypedExceptionStructurer.slice(blocks, 0, original.size(), -1, -1) :
            new TypedExceptionStructurer(blocks, original.size(), remaining, graph, stacks, names, erased).structure();
        return cleanup == null ? body : Collections.singletonList(new ILFunction.TryFinally(body, finallyBody));
    }

    /** Whole-method, terminal finally with identical straight-line cleanup
     * on every return and a final catch-all rethrow. No local writes or
     * control flow in cleanup, and the return value is already in a local. */
    static final class TerminalFinally {
        final int handler, cleanupStart, cleanupEnd;
        final List<Integer> copies;

        TerminalFinally(final int handler, final int cleanupStart, final int cleanupEnd, final List<Integer> copies) {
            this.handler = handler;
            this.cleanupStart = cleanupStart;
            this.cleanupEnd = cleanupEnd;
            this.copies = copies;
        }

        List<Integer> leaders() {
            final List<Integer> result = new ArrayList<>(Arrays.asList(cleanupStart, cleanupEnd));
            for (final int copy : copies) result.add(copy + cleanupEnd - cleanupStart);
            return result;
        }

        List<ILFunction.Statement> erase(final NavigableMap<Integer, ILFunction.Block> blocks,
                                         final BlockBuilder graph, final Set<Integer> erased) {
            final int begin = graph.starts.indexOf(cleanupStart), end = graph.starts.indexOf(cleanupEnd);
            final List<ILFunction.Statement> body = TypedExceptionStructurer.slice(blocks, begin, end, end, -1);
            final int handlerBlock = graph.starts.indexOf(handler);
            // The rethrow handler is terminal and has no ordinary incoming edge.
            for (final ILFunction.Block block : blocks.headMap(handlerBlock, false).values())
                for (final int target : block.successors(graph.starts.size()))
                    if (target >= handlerBlock && target < graph.starts.size())
                        throw unsupported("normal entry into terminal finally");
            blocks.tailMap(handlerBlock, true).clear();
            for (final int copy : copies) {
                final int first = graph.starts.indexOf(copy), last = graph.starts.indexOf(copy + cleanupEnd - cleanupStart);
                if (first < 0 || last <= first) throw unsupported("missing finally copy boundaries");
                for (final ILFunction.Block block : blocks.subMap(first, true, last, false).values()) {
                    if (block.condition != null || block.switchValue != null || block.taken != block.index + 1)
                        throw unsupported("nonlinear finally copy");
                    block.statements.clear();
                    erased.add(block.index);
                }
            }
            return body;
        }

        static TerminalFinally recognize(final MethodNode method, final BlockBuilder graph,
                                         final Frame<BasicValue>[] frames) {
            final List<TryCatchBlockNode> table = method.tryCatchBlocks;
            if (table.size() < 2 || table.get(table.size() - 1).type != null) return null;
            final int handler = graph.instructionBoundary(table.get(table.size() - 1).handler);
            final List<AbstractInsnNode> code = graph.code;
            final int size = code.size();
            if (handler + 3 >= size || code.get(handler).getOpcode() != ASTORE ||
                code.get(size - 2).getOpcode() != ALOAD || code.get(size - 1).getOpcode() != ATHROW ||
                ((VarInsnNode)code.get(handler)).var != ((VarInsnNode)code.get(size - 2)).var) return null;
            final int cleanupStart = handler + 1, cleanupEnd = size - 2, length = cleanupEnd - cleanupStart;
            final List<int[]> ranges = new ArrayList<>();
            int firstOrder = table.size();
            for (int i = 0; i < table.size(); i++) {
                final TryCatchBlockNode h = table.get(i);
                if (graph.instructionBoundary(h.handler) != handler) {
                    if (graph.instructionBoundary(h.handler) >= handler ||
                        graph.instructionBoundary(h.end) > handler) return null;
                    continue;
                }
                if (h.type != null || h.visibleTypeAnnotations != null && !h.visibleTypeAnnotations.isEmpty() ||
                    h.invisibleTypeAnnotations != null && !h.invisibleTypeAnnotations.isEmpty()) return null;
                firstOrder = Math.min(firstOrder, i);
                final int a = graph.instructionBoundary(h.start), b = graph.instructionBoundary(h.end);
                if (a == handler && b == handler + 1) continue; // javac protects the initial ASTORE
                if (a >= b || b > handler) return null;
                ranges.add(new int[]{a,b});
            }
            if (ranges.isEmpty() || ranges.get(0)[0] != 0) return null;
            for (int i = firstOrder; i < table.size(); i++)
                if (graph.instructionBoundary(table.get(i).handler) != handler) return null;
            final List<Integer> copies = new ArrayList<>();
            for (int i = 0; i < ranges.size(); i++) {
                final int end = ranges.get(i)[1], next = i + 1 == ranges.size() ? handler : ranges.get(i + 1)[0];
                if (end + length >= next || !sameCleanup(code, end, cleanupStart, length) ||
                    !emptyStack(method, graph, frames, end) || !emptyStack(method, graph, frames, end + length)) return null;
                final int tail = end + length, returnOp = code.get(next - 1).getOpcode();
                if (returnOp == RETURN ? tail != next - 1 :
                    returnOp < IRETURN || returnOp > ARETURN || tail != next - 2 ||
                    code.get(tail).getOpcode() != returnOp - IRETURN + ILOAD) return null;
                copies.add(end);
                // No other handler may protect a deleted cleanup copy.
                for (final TryCatchBlockNode h : table) {
                    if (graph.instructionBoundary(h.handler) == handler) continue;
                    if (graph.instructionBoundary(h.start) < tail && graph.instructionBoundary(h.end) > end) return null;
                }
            }
            if (!emptyStack(method, graph, frames, cleanupStart) ||
                !emptyStack(method, graph, frames, cleanupEnd)) return null;
            // Each return belongs to one of the verified normal copies.
            for (int i = 0; i < handler; i++) {
                final int op = code.get(i).getOpcode();
                if (op >= IRETURN && op <= RETURN) {
                    boolean found = false;
                    for (final int copy : copies)
                        if (i == copy + length || i == copy + length + 1) found = true;
                    if (!found) return null;
                }
            }
            // No branch or handler may enter an erased copy or its return tail
            // except through the start of that copy.
            for (final AbstractInsnNode insn : code) {
                final List<LabelNode> targets = new ArrayList<>();
                if (insn instanceof JumpInsnNode) targets.add(((JumpInsnNode)insn).label);
                if (insn instanceof TableSwitchInsnNode) {
                    targets.add(((TableSwitchInsnNode)insn).dflt);
                    targets.addAll(((TableSwitchInsnNode)insn).labels);
                }
                if (insn instanceof LookupSwitchInsnNode) {
                    targets.add(((LookupSwitchInsnNode)insn).dflt);
                    targets.addAll(((LookupSwitchInsnNode)insn).labels);
                }
                for (final LabelNode label : targets) {
                    final int target = graph.instructionBoundary(label);
                    for (int i = 0; i < copies.size(); i++) {
                        final int after = i + 1 == ranges.size() ? handler : ranges.get(i + 1)[0];
                        if (target > copies.get(i) && target < after) return null;
                    }
                    if (target >= handler) return null;
                }
            }
            for (final TryCatchBlockNode h : table)
                if (graph.instructionBoundary(h.handler) != handler)
                    for (int i = 0; i < copies.size(); i++) {
                        final int target = graph.instructionBoundary(h.handler);
                        final int after = i + 1 == ranges.size() ? handler : ranges.get(i + 1)[0];
                        if (target >= copies.get(i) && target < after) return null;
                    }
            return new TerminalFinally(handler, cleanupStart, cleanupEnd, copies);
        }

        private static boolean emptyStack(final MethodNode m, final BlockBuilder g, final Frame<BasicValue>[] f, final int i) {
            final Frame<BasicValue> frame = f[m.instructions.indexOf(g.code.get(i))];
            return frame != null && frame.getStackSize() == 0;
        }

        private static boolean sameCleanup(final List<AbstractInsnNode> code, final int a, final int b, final int length) {
            if (a + length > b) return false;
            for (int i = 0; i < length; i++) {
                final AbstractInsnNode x = code.get(a+i), y = code.get(b+i);
                if (x.getOpcode() != y.getOpcode() || x.getType() != y.getType()) return false;
                // Do not move local writes past the return-value snapshot.
                if (x instanceof VarInsnNode || x instanceof IincInsnNode || x instanceof JumpInsnNode ||
                    x instanceof TableSwitchInsnNode || x instanceof LookupSwitchInsnNode ||
                    x instanceof InvokeDynamicInsnNode) return false;
                if (x instanceof FieldInsnNode) {
                    final FieldInsnNode p = (FieldInsnNode)x, q = (FieldInsnNode)y;
                    if (!p.owner.equals(q.owner) || !p.name.equals(q.name) || !p.desc.equals(q.desc)) return false;
                }
                else if (x instanceof MethodInsnNode) {
                    final MethodInsnNode p = (MethodInsnNode)x, q = (MethodInsnNode)y;
                    if (!p.owner.equals(q.owner) || !p.name.equals(q.name) || !p.desc.equals(q.desc) || p.itf != q.itf) return false;
                }
                else if (x instanceof IntInsnNode) {
                    if (((IntInsnNode)x).operand != ((IntInsnNode)y).operand) return false;
                }
                else if (x instanceof LdcInsnNode) {
                    if (!Objects.equals(((LdcInsnNode)x).cst, ((LdcInsnNode)y).cst)) return false;
                }
                else if (x instanceof InsnNode) {
                    final int op = x.getOpcode();
                    if (op >= IRETURN && op <= RETURN || op == ATHROW || op == MONITORENTER || op == MONITOREXIT) return false;
                }
                else return false;
            }
            return true;
        }
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: overlapping exception handlers: " + reason);
    }
}
