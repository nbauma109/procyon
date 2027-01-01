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

import java.util.List;

import static org.objectweb.asm.Opcodes.*;

/**
 * A single javac try-with-resources region with the canonical pair of
 * Throwable handlers. Recognize suppression only when both the exact
 * resource and the original primary exception are preserved.
 */
final class ResourceRegion {
    final int start, end, handler, handlerEnd, closeEnd, resource;
    final Type resourceType;

    private ResourceRegion(final int start, final int end, final int handler, final int handlerEnd,
                           final int closeEnd, final int resource, final Type resourceType) {
        this.start = start;
        this.end = end;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.closeEnd = closeEnd;
        this.resource = resource;
        this.resourceType = resourceType;
    }

    static ResourceRegion recognize(final MethodNode method, final BlockBuilder graph,
                                    final Frame<BasicValue>[] frames, final JavaTypeNames names) {
        if (method.tryCatchBlocks.size() != 2) return null;
        final TryCatchBlockNode body = method.tryCatchBlocks.get(0), suppress = method.tryCatchBlocks.get(1);
        if (!throwable(body) || !throwable(suppress)) return null;
        final int start = boundary(graph, body.start), end = boundary(graph, body.end), handler = boundary(graph, body.handler);
        final int closeStart = boundary(graph, suppress.start), exceptionalCloseEnd = boundary(graph, suppress.end);
        final int suppression = boundary(graph, suppress.handler);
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
        if (!names.isAutoCloseable(close.owner)) return null;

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

        // A normal completion either jumps over both handlers or returns an
        // already computed value. The null guard must land on that same path.
        final int tail = code.get(handler - 1).getOpcode();
        if (tail == GOTO) {
            if (closeEnd != handler - 1 || handlerEnd == code.size() ||
                !jumpTo(graph, closeEnd, GOTO, handlerEnd) ||
                guarded && !jumpTo(graph, end + 1, IFNULL, handlerEnd) &&
                    !jumpTo(graph, end + 1, IFNULL, closeEnd)) return null;
        }
        else if (tail >= IRETURN && tail <= RETURN) {
            if (handlerEnd != code.size() ||
                (tail == RETURN ? closeEnd != handler - 1 :
                    closeEnd != handler - 2 || code.get(closeEnd).getOpcode() != tail - IRETURN + ILOAD) ||
                guarded && !jumpTo(graph, end + 1, IFNULL, closeEnd)) return null;
        }
        else return null;
        if (guarded && variable(code, end, ALOAD) != resource) return null;

        final Frame<BasicValue> entry = frame(method, graph, frames, start);
        final Frame<BasicValue> normal = frame(method, graph, frames, end);
        if (entry == null || normal == null || entry.getStackSize() != 0 || normal.getStackSize() != 0 ||
            !type.equals(entry.getLocal(resource).getType()) ||
            !type.equals(normal.getLocal(resource).getType())) return null;
        if (!guarded && !freshAllocation(method, graph, frames, start, resource, close.owner)) return null;

        // Source resource declarations capture the reference once. Never
        // silently replace bytecode that can subsequently reassign that slot.
        for (int i = start; i < end; i++) {
            final AbstractInsnNode instruction = code.get(i);
            final int op = instruction.getOpcode();
            if (op >= IRETURN && op <= RETURN) return null;
            if (instruction instanceof VarInsnNode && op >= ISTORE && op <= ASTORE) {
                final int slot = ((VarInsnNode) instruction).var;
                if (slot == resource || (op == LSTORE || op == DSTORE) && slot + 1 == resource) return null;
            }
            if (instruction instanceof IincInsnNode && ((IincInsnNode) instruction).var == resource) return null;
        }
        return new ResourceRegion(start, end, handler, handlerEnd, closeEnd, resource, type);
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
