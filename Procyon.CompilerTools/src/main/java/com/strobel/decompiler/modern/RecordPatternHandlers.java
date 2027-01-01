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
import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/**
 * javac and ECJ protect record component invocations in deconstruction
 * patterns with disjoint one-instruction Throwable ranges. Their shared
 * terminal handler wraps the original exception in MatchException.
 * Verify the entire handler before moving the wrapping to each call.
 */
final class RecordPatternHandlers {
    final MethodNode method;
    final Set<MethodInsnNode> accessors;

    private RecordPatternHandlers(final MethodNode method, final Set<MethodInsnNode> accessors) {
        this.method = method;
        this.accessors = accessors;
    }

    static RecordPatternHandlers recognize(final MethodNode original, final JavaTypeNames names) {
        if (original.tryCatchBlocks.isEmpty() || "<init>".equals(original.name)) return null;
        final MethodNode method = new MethodNode(ASM9, original.access, original.name, original.desc, original.signature,
            original.exceptions == null ? null : original.exceptions.toArray(new String[0]));
        original.accept(method);
        final BlockBuilder graph = new BlockBuilder(method);
        final TryCatchBlockNode first = method.tryCatchBlocks.get(0);
        final int handler = graph.blockTarget(first.handler);
        final int start = graph.starts.get(handler);
        if (start == 0 || !BlockBuilder.terminal(graph.code.get(start - 1).getOpcode()) ||
            !wrapper(graph.code.subList(start, graph.code.size()))) return null;
        final Set<MethodInsnNode> accessors = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final TryCatchBlockNode region : method.tryCatchBlocks) {
            if (!"java/lang/Throwable".equals(region.type) || graph.blockTarget(region.handler) != handler ||
                !empty(region.visibleTypeAnnotations) || !empty(region.invisibleTypeAnnotations)) return null;
            final int from = graph.starts.get(graph.blockTarget(region.start));
            final int endBlock = graph.blockBoundary(region.end);
            final int to = endBlock == graph.starts.size() ? graph.code.size() : graph.starts.get(endBlock);
            if (from + 1 != to || to > start || !(graph.code.get(from) instanceof MethodInsnNode)) return null;
            final MethodInsnNode call = (MethodInsnNode) graph.code.get(from);
            if (call.getOpcode() != INVOKEVIRTUAL || call.itf || !names.recordAccessor(call.owner, call.name, call.desc) ||
                !accessors.add(call)) return null;
        }
        // The entire suffix is the handler, and must have no normal entry.
        for (int i = 0; i < start; i++) {
            final AbstractInsnNode instruction = graph.code.get(i);
            if (instruction instanceof JumpInsnNode && graph.blockTarget((JumpInsnNode) instruction) >= handler)
                return null;
            if (instruction instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) instruction;
                if (graph.blockTarget(sw.dflt) >= handler || sw.labels.stream().anyMatch(l -> graph.blockTarget(l) >= handler))
                    return null;
            }
            if (instruction instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) instruction;
                if (graph.blockTarget(sw.dflt) >= handler || sw.labels.stream().anyMatch(l -> graph.blockTarget(l) >= handler))
                    return null;
            }
        }
        // Work only on the copy, preserving original metadata for the emitter.
        final int handlerIndex = method.instructions.indexOf(graph.code.get(start));
        while (method.instructions.size() > handlerIndex) method.instructions.remove(method.instructions.getLast());
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
        return new RecordPatternHandlers(method, accessors);
    }

    private static boolean empty(final List<?> list) { return list == null || list.isEmpty(); }

    private static boolean wrapper(final List<AbstractInsnNode> code) {
        // javac stores the caught Throwable; ECJ permutes it around NEW.
        if (code.size() == 8 && code.get(0) instanceof VarInsnNode && code.get(0).getOpcode() == ASTORE) {
            final int slot = ((VarInsnNode) code.get(0)).var;
            return allocation(code.get(1)) && code.get(2).getOpcode() == DUP &&
                load(code.get(3), slot) && toStringCall(code.get(4)) && load(code.get(5), slot) &&
                constructor(code.get(6)) && code.get(7).getOpcode() == ATHROW;
        }
        return code.size() == 8 && allocation(code.get(0)) && code.get(1).getOpcode() == DUP_X1 &&
            code.get(2).getOpcode() == SWAP && code.get(3).getOpcode() == DUP && toStringCall(code.get(4)) &&
            code.get(5).getOpcode() == SWAP && constructor(code.get(6)) && code.get(7).getOpcode() == ATHROW;
    }

    private static boolean load(final AbstractInsnNode instruction, final int slot) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == slot;
    }

    private static boolean allocation(final AbstractInsnNode instruction) {
        return instruction.getOpcode() == NEW && "java/lang/MatchException".equals(((TypeInsnNode) instruction).desc);
    }

    private static boolean toStringCall(final AbstractInsnNode instruction) {
        return call(instruction, INVOKEVIRTUAL, "java/lang/Throwable", "toString", "()Ljava/lang/String;");
    }

    private static boolean constructor(final AbstractInsnNode instruction) {
        return call(instruction, INVOKESPECIAL, "java/lang/MatchException", "<init>", "(Ljava/lang/String;Ljava/lang/Throwable;)V");
    }

    private static boolean call(final AbstractInsnNode instruction, final int opcode, final String owner,
                                final String name, final String desc) {
        if (!(instruction instanceof MethodInsnNode) || instruction.getOpcode() != opcode) return false;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return !call.itf && owner.equals(call.owner) && name.equals(call.name) && desc.equals(call.desc);
    }
}
