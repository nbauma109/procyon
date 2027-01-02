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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.objectweb.asm.Opcodes.*;

/**
 * Recognizes equivalent cleanup control flow on the normal and exceptional
 * paths of a single catch-all region. In particular, never infer finally just
 * because a handler rethrows: the normal cleanup must be proven equivalent.
 */
final class FinallyRegion {
    final int start, end, handler, handlerEnd, cleanup, cleanupEnd;
    final boolean jumpsToContinuation;

    private FinallyRegion(final int start, final int end, final int handler,
                          final int handlerEnd, final int cleanup, final int cleanupEnd,
                          final boolean jumpsToContinuation) {
        this.start = start;
        this.end = end;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.cleanup = cleanup;
        this.cleanupEnd = cleanupEnd;
        this.jumpsToContinuation = jumpsToContinuation;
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
        // An earlier ATHROW may be a genuine branch of cleanup, not the
        // synthetic rethrow of the caught exception.
        while (rethrow < graph.code.size() && !isRethrow(graph, rethrow, exception)) rethrow++;
        if (rethrow <= handler + 2 || rethrow >= graph.code.size()) return null;
        final int handlerEnd = rethrow + 1;
        // javac generally places the normal cleanup before the handler;
        // ECJ may jump over the handler directly to the shared normal copy.
        final int cleanup = end < handler ? end : handlerEnd;
        final int cleanupEnd = cleanup + rethrow - handler - 2;
        if (cleanupEnd >= graph.code.size() || (end < handler && cleanupEnd > handler)) return null;
        final boolean directExit = end < handler && cleanupEnd == handler;
        final int normalExit = directExit ? handlerEnd : cleanupEnd;
        if (normalExit >= graph.code.size() ||
            frame(method, graph, frames, cleanup).getStackSize() != 0 ||
            frame(method, graph, frames, normalExit).getStackSize() != 0 ||
            frame(method, graph, frames, handler + 1).getStackSize() != 0 ||
            frame(method, graph, frames, rethrow - 1).getStackSize() != 0) return null;
        for (int i = start; i < end; i++) {
            final int op = graph.code.get(i).getOpcode();
            if (op >= IRETURN && op <= RETURN) return null;
        }
        // In the javac layout the remaining corridor must terminate or jump
        // exactly over the rethrow handler. No other code is silently removed.
        boolean jumpsToContinuation = false;
        if (directExit) {
            // The final normal cleanup block terminates abruptly or jumps;
            // other branches go directly to the code after the handler.
            final int op = graph.code.get(handler - 1).getOpcode();
            if (op != ATHROW && op != GOTO) return null;
            jumpsToContinuation = true;
        }
        else if (end < handler) {
            final AbstractInsnNode tail = graph.code.get(handler - 1);
            final int op = tail.getOpcode();
            if (op == GOTO) {
                if (handlerEnd >= graph.code.size() ||
                    graph.starts.get(graph.blockTarget((JumpInsnNode) tail)) != handlerEnd ||
                    cleanupEnd != handler - 1) return null;
                jumpsToContinuation = true;
            }
            else if (op >= IRETURN && op <= RETURN) {
                if (handlerEnd != graph.code.size() ||
                    (op == RETURN ? cleanupEnd != handler - 1 :
                     cleanupEnd != handler - 2 || graph.code.get(cleanupEnd).getOpcode() != op - IRETURN + ILOAD))
                    return null;
            }
            else return null;
        }
        final FinallyRegion result = new FinallyRegion(start, end, handler, handlerEnd, cleanup, cleanupEnd,
            jumpsToContinuation);
        final CleanupLocals locals = new CleanupLocals(exception,
            frame(method, graph, frames, cleanup), frame(method, graph, frames, handler + 1));
        for (int i = cleanup, j = handler + 1; i < cleanupEnd; i++, j++) {
            final AbstractInsnNode normal = graph.code.get(i), exceptional = graph.code.get(j);
            if (!result.sameInstruction(graph, normal, exceptional, locals,
                frame(method, graph, frames, i), frame(method, graph, frames, j))) return null;
        }
        return result;
    }

    /**
     * Compare edges within the two copies, including the exit edge. javac
     * sometimes threads a normal branch directly through the trailing goto.
     * That alias is legal only after the effect-free goto has been verified.
     */
    private boolean sameTarget(final BlockBuilder graph, final LabelNode normal, final LabelNode exceptional) {
        final int a = graph.starts.get(graph.blockTarget(normal));
        final int b = graph.starts.get(graph.blockTarget(exceptional));
        final int exceptionalStart = handler + 1, exceptionalEnd = handlerEnd - 2;
        if (b == exceptionalEnd)
            return a == cleanupEnd || jumpsToContinuation && a == handlerEnd;
        return a >= cleanup && a < cleanupEnd && b >= exceptionalStart && b < exceptionalEnd &&
            a - cleanup == b - exceptionalStart;
    }

    private boolean sameTargets(final BlockBuilder graph, final List<LabelNode> normal, final List<LabelNode> exceptional) {
        if (normal.size() != exceptional.size()) return false;
        for (int i = 0; i < normal.size(); i++)
            if (!sameTarget(graph, normal.get(i), exceptional.get(i))) return false;
        return true;
    }

    private static boolean isRethrow(final BlockBuilder graph, final int index, final int exception) {
        return graph.code.get(index).getOpcode() == ATHROW &&
            graph.code.get(index - 1).getOpcode() == ALOAD &&
            ((VarInsnNode) graph.code.get(index - 1)).var == exception;
    }

    private static Frame<BasicValue> frame(final MethodNode method, final BlockBuilder graph,
                                           final Frame<BasicValue>[] frames, final int index) {
        final Frame<BasicValue> frame = frames[method.instructions.indexOf(graph.code.get(index))];
        if (frame == null) throw new UnsupportedOperationException("Modern engine: unreachable finally instruction");
        return frame;
    }

    private boolean sameInstruction(final BlockBuilder graph, final AbstractInsnNode a, final AbstractInsnNode b,
                                    final CleanupLocals locals, final Frame<BasicValue> af, final Frame<BasicValue> bf) {
        final int op = a.getOpcode();
        if (op != b.getOpcode() || a.getType() != b.getType() || (op >= IRETURN && op <= RETURN)) return false;
        if (a instanceof JumpInsnNode)
            return op != JSR && sameTarget(graph, ((JumpInsnNode) a).label, ((JumpInsnNode) b).label);
        if (a instanceof TableSwitchInsnNode) {
            final TableSwitchInsnNode x = (TableSwitchInsnNode) a, y = (TableSwitchInsnNode) b;
            return x.min == y.min && x.max == y.max && sameTarget(graph, x.dflt, y.dflt) &&
                sameTargets(graph, x.labels, y.labels);
        }
        if (a instanceof LookupSwitchInsnNode) {
            final LookupSwitchInsnNode x = (LookupSwitchInsnNode) a, y = (LookupSwitchInsnNode) b;
            return x.keys.equals(y.keys) && sameTarget(graph, x.dflt, y.dflt) &&
                sameTargets(graph, x.labels, y.labels);
        }
        if (a instanceof InsnNode) return op != MONITORENTER && op != MONITOREXIT;
        if (a instanceof VarInsnNode) {
            final int x = ((VarInsnNode) a).var, y = ((VarInsnNode) b).var;
            final boolean wide = op == LLOAD || op == DLOAD || op == LSTORE || op == DSTORE;
            final boolean scratch = op == ILOAD || op == ISTORE || op == FLOAD || op == FSTORE;
            if (!locals.match(x, y, scratch) || wide && !locals.match(x + 1, y + 1, false)) return false;
            return op >= ISTORE && op <= ASTORE || op >= ILOAD && op <= ALOAD &&
                Objects.equals(af.getLocal(x), bf.getLocal(y));
        }
        if (a instanceof IincInsnNode) {
            final IincInsnNode x = (IincInsnNode) a, y = (IincInsnNode) b;
            return x.incr == y.incr && locals.match(x.var, y.var, true) &&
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

    /**
     * javac can allocate separate slots for primitive scratch variables in
     * the two copies (e.g. a loop counter declared inside finally). Permit a
     * bijective rename only when neither slot has a value on entry, so the
     * cleanup cannot read a different preexisting value. Reserve both halves
     * of wide locals and never rename the caught exception itself.
     */
    private static final class CleanupLocals {
        private final int exception;
        private final Frame<BasicValue> normalEntry, exceptionalEntry;
        private final Map<Integer, Integer> forward = new HashMap<>(), reverse = new HashMap<>();

        CleanupLocals(final int exception, final Frame<BasicValue> normalEntry,
                      final Frame<BasicValue> exceptionalEntry) {
            this.exception = exception;
            this.normalEntry = normalEntry;
            this.exceptionalEntry = exceptionalEntry;
        }

        boolean match(final int normal, final int exceptional, final boolean scratch) {
            if (normal == exception || exceptional == exception) return false;
            if (normal != exceptional && (!scratch ||
                !BasicValue.UNINITIALIZED_VALUE.equals(normalEntry.getLocal(normal)) ||
                !BasicValue.UNINITIALIZED_VALUE.equals(exceptionalEntry.getLocal(exceptional)))) return false;
            final Integer previous = forward.putIfAbsent(normal, exceptional);
            final Integer inverse = reverse.putIfAbsent(exceptional, normal);
            return (previous == null || previous == exceptional) && (inverse == null || inverse == normal);
        }
    }

}
