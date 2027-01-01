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

import java.util.Objects;

import static org.objectweb.asm.Opcodes.*;

/**
 * Recognizes identical straight-line cleanup on the normal and exceptional
 * paths of a single catch-all region. In particular, never infer finally just
 * because a handler rethrows: the normal cleanup must be proven equivalent.
 */
final class FinallyRegion {
    final int start, end, handler, handlerEnd, cleanup, cleanupEnd;

    private FinallyRegion(final int start, final int end, final int handler,
                          final int handlerEnd, final int cleanup, final int cleanupEnd) {
        this.start = start;
        this.end = end;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.cleanup = cleanup;
        this.cleanupEnd = cleanupEnd;
    }

    static FinallyRegion recognize(final MethodNode method, final BlockBuilder graph,
                                   final Frame<BasicValue>[] frames) {
        if (method.tryCatchBlocks.size() != 1) return null;
        final TryCatchBlockNode region = method.tryCatchBlocks.get(0);
        if (region.type != null || (region.visibleTypeAnnotations != null && !region.visibleTypeAnnotations.isEmpty()) ||
            (region.invisibleTypeAnnotations != null && !region.invisibleTypeAnnotations.isEmpty())) return null;
        final int start = graph.starts.get(graph.blockTarget(region.start));
        final int endBlock = graph.blockBoundary(region.end);
        if (endBlock >= graph.starts.size()) return null;
        final int end = graph.starts.get(endBlock);
        final int handler = graph.starts.get(graph.blockTarget(region.handler));
        if (start >= end || end > handler || graph.code.get(handler).getOpcode() != ASTORE) return null;
        final int exception = ((VarInsnNode) graph.code.get(handler)).var;
        int rethrow = handler + 1;
        while (rethrow < graph.code.size() && graph.code.get(rethrow).getOpcode() != ATHROW) rethrow++;
        if (rethrow <= handler + 2 || rethrow >= graph.code.size() ||
            graph.code.get(rethrow - 1).getOpcode() != ALOAD ||
            ((VarInsnNode) graph.code.get(rethrow - 1)).var != exception) return null;
        final int handlerEnd = rethrow + 1;
        // javac generally places the normal cleanup before the handler;
        // ECJ may jump over the handler directly to the shared normal copy.
        final int cleanup = end < handler ? end : handlerEnd;
        final int cleanupEnd = cleanup + rethrow - handler - 2;
        if (cleanupEnd >= graph.code.size() || (end < handler && cleanupEnd >= handler)) return null;
        if (frame(method, graph, frames, cleanup).getStackSize() != 0 ||
            frame(method, graph, frames, cleanupEnd).getStackSize() != 0 ||
            frame(method, graph, frames, handler + 1).getStackSize() != 0 ||
            frame(method, graph, frames, rethrow - 1).getStackSize() != 0) return null;
        for (int i = start; i < end; i++) {
            final int op = graph.code.get(i).getOpcode();
            if (op >= IRETURN && op <= RETURN) return null;
        }
        for (int i = cleanup, j = handler + 1; i < cleanupEnd; i++, j++) {
            final AbstractInsnNode normal = graph.code.get(i), exceptional = graph.code.get(j);
            if (!sameInstruction(normal, exceptional, exception,
                frame(method, graph, frames, i), frame(method, graph, frames, j))) return null;
        }
        // In the javac layout the remaining corridor must terminate or jump
        // exactly over the rethrow handler. No other code is silently removed.
        if (end < handler) {
            final AbstractInsnNode tail = graph.code.get(handler - 1);
            final int op = tail.getOpcode();
            if (op == GOTO) {
                if (handlerEnd >= graph.code.size() ||
                    graph.starts.get(graph.blockTarget((JumpInsnNode) tail)) != handlerEnd ||
                    cleanupEnd != handler - 1) return null;
            }
            else if (op >= IRETURN && op <= RETURN) {
                if (handlerEnd != graph.code.size() ||
                    (op == RETURN ? cleanupEnd != handler - 1 :
                     cleanupEnd != handler - 2 || graph.code.get(cleanupEnd).getOpcode() != op - IRETURN + ILOAD))
                    return null;
            }
            else return null;
        }
        return new FinallyRegion(start, end, handler, handlerEnd, cleanup, cleanupEnd);
    }

    private static Frame<BasicValue> frame(final MethodNode method, final BlockBuilder graph,
                                           final Frame<BasicValue>[] frames, final int index) {
        final Frame<BasicValue> frame = frames[method.instructions.indexOf(graph.code.get(index))];
        if (frame == null) throw new UnsupportedOperationException("Modern engine: unreachable finally instruction");
        return frame;
    }

    private static boolean sameInstruction(final AbstractInsnNode a, final AbstractInsnNode b, final int exception,
                                           final Frame<BasicValue> af, final Frame<BasicValue> bf) {
        final int op = a.getOpcode();
        if (op != b.getOpcode() || a.getType() != b.getType() || BlockBuilder.terminal(op)) return false;
        if (a instanceof InsnNode) return op != MONITORENTER && op != MONITOREXIT;
        if (a instanceof VarInsnNode) {
            final int slot = ((VarInsnNode) a).var;
            if (slot != ((VarInsnNode) b).var || slot == exception ||
                ((op == LLOAD || op == DLOAD || op == LSTORE || op == DSTORE) && slot + 1 == exception)) return false;
            return op >= ISTORE && op <= ASTORE || op >= ILOAD && op <= ALOAD &&
                Objects.equals(af.getLocal(slot), bf.getLocal(slot));
        }
        if (a instanceof IincInsnNode) {
            final IincInsnNode x = (IincInsnNode) a, y = (IincInsnNode) b;
            return x.var != exception && x.var == y.var && x.incr == y.incr &&
                Objects.equals(af.getLocal(x.var), bf.getLocal(y.var));
        }
        if (a instanceof IntInsnNode) return ((IntInsnNode) a).operand == ((IntInsnNode) b).operand;
        if (a instanceof TypeInsnNode) return ((TypeInsnNode) a).desc.equals(((TypeInsnNode) b).desc);
        if (a instanceof LdcInsnNode) return Objects.equals(((LdcInsnNode) a).cst, ((LdcInsnNode) b).cst);
        if (a instanceof FieldInsnNode) {
            final FieldInsnNode x = (FieldInsnNode) a, y = (FieldInsnNode) b;
            return x.owner.equals(y.owner) && x.name.equals(y.name) && x.desc.equals(y.desc);
        }
        if (a instanceof MethodInsnNode) {
            final MethodInsnNode x = (MethodInsnNode) a, y = (MethodInsnNode) b;
            return x.owner.equals(y.owner) && x.name.equals(y.name) && x.desc.equals(y.desc) && x.itf == y.itf;
        }
        return false;
    }
}
