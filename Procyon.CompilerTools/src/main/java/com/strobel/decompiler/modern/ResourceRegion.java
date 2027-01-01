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

import static org.objectweb.asm.Opcodes.*;

/**
 * A javac try-with-resources region with the canonical pair of
 * Throwable handlers. Recognize suppression only when both the exact
 * resource and the original primary exception are preserved.
 */
final class ResourceRegion {
    final int start, end, handler, handlerEnd, closeEnd, normalEnd, continuation, resource;
    final Type resourceType;
    final Protection body, suppress;

    private ResourceRegion(final int start, final int end, final int handler, final int handlerEnd,
                           final int closeEnd, final int normalEnd, final int continuation, final int resource,
                           final Type resourceType, final Protection body, final Protection suppress) {
        this.start = start;
        this.end = end;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.closeEnd = closeEnd;
        this.normalEnd = normalEnd;
        this.continuation = continuation;
        this.resource = resource;
        this.resourceType = resourceType;
        this.body = body;
        this.suppress = suppress;
    }

    /**
     * All table entries must be accounted for. A split primary handler may
     * additionally cover the physically separated inner rethrow handlers.
     */
    static List<ResourceRegion> recognize(final MethodNode method, final BlockBuilder graph,
                                          final Frame<BasicValue>[] frames, final JavaTypeNames names) {
        if (method.tryCatchBlocks.size() < 2) return Collections.emptyList();
        final Map<Integer, Protection> groups = new LinkedHashMap<>();
        for (int i = 0; i < method.tryCatchBlocks.size(); i++) {
            final TryCatchBlockNode entry = method.tryCatchBlocks.get(i);
            if (!throwable(entry)) return Collections.emptyList();
            final int handler = boundary(graph, entry.handler);
            Protection protection = groups.get(handler);
            if (protection == null) {
                protection = new Protection(handler, i);
                groups.put(handler, protection);
            }
            protection.lastOrder = i;
            protection.ranges.add(new Range(boundary(graph, entry.start), boundary(graph, entry.end)));
        }
        final List<ResourceRegion> result = new ArrayList<>();
        final Set<Protection> used = new HashSet<>();
        for (final Protection body : groups.values()) {
            if (used.contains(body)) continue;
            ResourceRegion candidate = null;
            for (final Protection suppress : groups.values()) {
                if (body == suppress || used.contains(suppress) || body.lastOrder >= suppress.firstOrder) continue;
                final ResourceRegion matched = recognizePair(method, graph, frames, names, body, suppress);
                if (matched != null) {
                    if (candidate != null) return Collections.emptyList();
                    candidate = matched;
                }
            }
            if (candidate == null) return Collections.emptyList();
            result.add(candidate);
            used.add(body);
            used.add(candidate.suppress);
        }
        return result;
    }

    private static ResourceRegion recognizePair(final MethodNode method, final BlockBuilder graph,
                                                final Frame<BasicValue>[] frames, final JavaTypeNames names,
                                                final Protection body, final Protection suppress) {
        if (body.ranges.size() > 2 || suppress.ranges.size() != 1) return null;
        final Range protectedBody = body.ranges.get(0);
        final int start = protectedBody.start, end = protectedBody.end, handler = body.handler;
        if (body.ranges.size() == 2) {
            final Range split = body.ranges.get(1);
            if (split.start < end || split.start >= split.end || split.end != handler) return null;
        }
        final Range suppressedClose = suppress.ranges.get(0);
        final int closeStart = suppressedClose.start, exceptionalCloseEnd = suppressedClose.end;
        final int suppression = suppress.handler;
        final List<AbstractInsnNode> code = graph.code;
        if (start >= end || end >= handler || handler >= closeStart || closeStart + 2 != exceptionalCloseEnd ||
            exceptionalCloseEnd + 1 != suppression || suppression + 6 > code.size()) return null;

        final int resource = variable(code, closeStart, ALOAD), primary = variable(code, handler, ASTORE);
        final int secondary = variable(code, suppression, ASTORE);
        if (resource < 0 || primary < 0 || secondary < 0 || primary == secondary ||
            primary == resource || secondary == resource) return null;
        final MethodInsnNode close = closeCall(code, closeStart + 1);
        if (close == null) return null;
        final Type type = Type.getObjectType(close.owner);

        final int rethrow = suppression + 4, handlerEnd = rethrow + 2;
        if (variable(code, suppression + 1, ALOAD) != primary ||
            variable(code, suppression + 2, ALOAD) != secondary ||
            !suppresses(code.get(suppression + 3)) ||
            variable(code, rethrow, ALOAD) != primary || code.get(rethrow + 1).getOpcode() != ATHROW ||
            !jumpTo(graph, exceptionalCloseEnd, GOTO, rethrow)) return null;

        final boolean guarded = closeStart != handler + 1;
        if (guarded && (closeStart != handler + 3 ||
            variable(code, handler + 1, ALOAD) != resource ||
            !jumpTo(graph, handler + 2, IFNULL, rethrow))) return null;

        final int normalClose = end + (guarded ? 2 : 0), closeEnd = normalClose + 2;
        if (closeEnd >= handler || variable(code, normalClose, ALOAD) != resource ||
            !sameClose(close, closeCall(code, normalClose + 1))) return null;
        if (guarded && variable(code, end, ALOAD) != resource) return null;

        // A nonterminal region jumps immediately over its handler. On a
        // return path, javac instead emits the enclosing close(s) and return
        // before all handlers, leaving a separate continuation after close.
        final boolean jumps = closeEnd == handler - 1 && handlerEnd < code.size() &&
            jumpTo(graph, closeEnd, GOTO, handlerEnd);
        final int normalEnd = jumps ? handler : closeEnd;
        final int continuation = jumps ? handlerEnd : closeEnd;
        if (guarded && !jumpTo(graph, end + 1, IFNULL, continuation) &&
            !(jumps && jumpTo(graph, end + 1, IFNULL, closeEnd))) return null;

        final Frame<BasicValue> entry = frame(method, graph, frames, start);
        final Frame<BasicValue> normal = frame(method, graph, frames, end);
        final Frame<BasicValue> after = frame(method, graph, frames, continuation);
        if (entry == null || normal == null || after == null || entry.getStackSize() != 0 ||
            normal.getStackSize() != 0 || after.getStackSize() != 0 ||
            !type.equals(entry.getLocal(resource).getType()) ||
            !type.equals(normal.getLocal(resource).getType())) return null;
        if (!names.isAutoCloseable(close.owner) ||
            !guarded && !freshAllocation(method, graph, frames, start, resource, close.owner)) return null;

        // Every protected instruction (including a separated inner handler)
        // must preserve the resource slot captured by the source declaration.
        for (final Range range : body.ranges) {
            for (int i = range.start; i < range.end; i++) {
                final AbstractInsnNode instruction = code.get(i);
                final int op = instruction.getOpcode();
                if (op >= IRETURN && op <= RETURN) return null;
                if (instruction instanceof VarInsnNode && op >= ISTORE && op <= ASTORE) {
                    final int slot = ((VarInsnNode) instruction).var;
                    if (slot == resource || (op == LSTORE || op == DSTORE) && slot + 1 == resource) return null;
                }
                if (instruction instanceof IincInsnNode && ((IincInsnNode) instruction).var == resource) return null;
            }
        }
        return new ResourceRegion(start, end, handler, handlerEnd, closeEnd, normalEnd, continuation, resource, type, body, suppress);
    }

    static final class Range {
        final int start, end;
        Range(final int start, final int end) { this.start = start; this.end = end; }
    }

    static final class Protection {
        final int handler, firstOrder;
        int lastOrder;
        final List<Range> ranges = new ArrayList<>();
        Protection(final int handler, final int firstOrder) {
            this.handler = handler;
            this.firstOrder = firstOrder;
            this.lastOrder = firstOrder;
        }
        boolean covers(final int instruction) {
            for (final Range range : ranges)
                if (instruction >= range.start && instruction < range.end) return true;
            return false;
        }

        boolean uniformlyCovers(final int start, final int end, final boolean covered) {
            int overlap = 0;
            for (final Range range : ranges)
                overlap += Math.max(0, Math.min(end, range.end) - Math.max(start, range.start));
            // Recognized protection ranges are nonoverlapping.
            return overlap == (covered ? end - start : 0);
        }
    }

    /** Unguarded close is equivalent only if a fresh, non-null allocation
     * dominates the protected body. Accept the straight-line NEW/DUP form
     * with simple arguments and no alternate control-flow entries. */
    private static boolean freshAllocation(final MethodNode method, final BlockBuilder graph,
                                           final Frame<BasicValue>[] frames, final int start,
                                           final int resource, final String owner) {
        final List<AbstractInsnNode> code = graph.code;
        if (start < 4 || variable(code, start - 1, ASTORE) != resource ||
            !(code.get(start - 2) instanceof MethodInsnNode)) return false;
        final MethodInsnNode constructor = (MethodInsnNode) code.get(start - 2);
        if (constructor.getOpcode() != INVOKESPECIAL || !"<init>".equals(constructor.name) ||
            !owner.equals(constructor.owner)) return false;
        final int arguments = Type.getArgumentTypes(constructor.desc).length;
        final int allocation = start - 4 - arguments;
        if (allocation < 0 || code.get(allocation).getOpcode() != NEW ||
            !owner.equals(((TypeInsnNode) code.get(allocation)).desc) || code.get(allocation + 1).getOpcode() != DUP)
            return false;
        final Frame<BasicValue> before = frame(method, graph, frames, allocation);
        if (before == null || before.getStackSize() != 0) return false;
        for (int i = allocation + 2; i < start - 2; i++) {
            final int op = code.get(i).getOpcode();
            if (!(op >= ACONST_NULL && op <= DCONST_1 || op == BIPUSH || op == SIPUSH ||
                op >= ILOAD && op <= ALOAD || op == LDC)) return false;
        }
        for (final int leader : graph.starts)
            if (leader > allocation && leader < start) return false;
        for (final AbstractInsnNode instruction : code) {
            if (instruction instanceof JumpInsnNode &&
                boundary(graph, ((JumpInsnNode) instruction).label) == start) return false;
            if (instruction instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) instruction;
                if (boundary(graph, sw.dflt) == start || targets(graph, sw.labels, start)) return false;
            }
            if (instruction instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) instruction;
                if (boundary(graph, sw.dflt) == start || targets(graph, sw.labels, start)) return false;
            }
        }
        return true;
    }

    private static boolean targets(final BlockBuilder graph, final List<LabelNode> labels, final int target) {
        for (final LabelNode label : labels) if (boundary(graph, label) == target) return true;
        return false;
    }

    private static boolean throwable(final TryCatchBlockNode entry) {
        return "java/lang/Throwable".equals(entry.type) &&
            (entry.visibleTypeAnnotations == null || entry.visibleTypeAnnotations.isEmpty()) &&
            (entry.invisibleTypeAnnotations == null || entry.invisibleTypeAnnotations.isEmpty());
    }

    private static int boundary(final BlockBuilder graph, final LabelNode label) {
        final int b = graph.blockBoundary(label);
        return b == graph.starts.size() ? graph.code.size() : graph.starts.get(b);
    }

    private static int variable(final List<AbstractInsnNode> code, final int index, final int opcode) {
        if (index < 0 || index >= code.size() || code.get(index).getOpcode() != opcode) return -1;
        return ((VarInsnNode) code.get(index)).var;
    }

    private static boolean jumpTo(final BlockBuilder graph, final int index, final int opcode, final int target) {
        return index >= 0 && index < graph.code.size() && graph.code.get(index).getOpcode() == opcode &&
            boundary(graph, ((JumpInsnNode) graph.code.get(index)).label) == target;
    }

    private static MethodInsnNode closeCall(final List<AbstractInsnNode> code, final int i) {
        if (i < 0 || i >= code.size() || !(code.get(i) instanceof MethodInsnNode)) return null;
        final MethodInsnNode call = (MethodInsnNode) code.get(i);
        return (call.getOpcode() == INVOKEVIRTUAL || call.getOpcode() == INVOKEINTERFACE) &&
            "close".equals(call.name) && "()V".equals(call.desc) ? call : null;
    }

    private static boolean sameClose(final MethodInsnNode a, final MethodInsnNode b) {
        return b != null && a.getOpcode() == b.getOpcode() && a.owner.equals(b.owner) && a.itf == b.itf;
    }

    private static boolean suppresses(final AbstractInsnNode instruction) {
        if (!(instruction instanceof MethodInsnNode)) return false;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return call.getOpcode() == INVOKEVIRTUAL && "java/lang/Throwable".equals(call.owner) &&
            "addSuppressed".equals(call.name) && "(Ljava/lang/Throwable;)V".equals(call.desc) && !call.itf;
    }

    private static Frame<BasicValue> frame(final MethodNode method, final BlockBuilder graph,
                                           final Frame<BasicValue>[] frames, final int index) {
        return frames[method.instructions.indexOf(graph.code.get(index))];
    }
}
