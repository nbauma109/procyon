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
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.*;
import java.util.ArrayList;
import java.util.List;

import static org.objectweb.asm.Opcodes.*;

/** Analyze operand stack shapes before importing blocks, independently of source lowering.
 *  Primitive values follow JVM verification categories; references retain descriptors
 *  when possible, and unrelated reference descriptors conservatively join to Object.
 *  This is stack dataflow, not a complete JVM verifier or hierarchy resolver.
 */
final class StackFrames {
    private StackFrames() {}

    static Frame<BasicValue>[] analyze(final String owner, final MethodNode method) {
        final Frame<BasicValue>[] frames;
        try {
            frames = new Analyzer<>(new Interpreter()).analyze(owner, method);
        }
        catch (final AnalyzerException e) {
            throw new UnsupportedOperationException("Modern engine: stack analysis failed for " + method.name, e);
        }
        return frames;
    }

    static Type localType(final Frame<BasicValue> frame, final int slot) {
        final Type type = frame.getLocal(slot).getType();
        if (type == null) throw new UnsupportedOperationException("Modern engine: uninitialized local slot " + slot);
        return BasicInterpreter.NULL_TYPE.equals(type) ? Type.getObjectType("java/lang/Object") : type;
    }

    static List<List<Type>> entries(final Frame<BasicValue>[] frames, final MethodNode method, final BlockBuilder graph) {
        final List<List<Type>> entries = new ArrayList<>();
        for (final int start : graph.starts) {
            final Frame<BasicValue> frame = frames[method.instructions.indexOf(graph.code.get(start))];
            if (frame == null) throw new UnsupportedOperationException("Modern engine: unreachable block");
            final List<Type> types = new ArrayList<>();
            for (int i = 0; i < frame.getStackSize(); i++) {
                final Type type = frame.getStack(i).getType();
                if (type == null) throw new UnsupportedOperationException("Modern engine: incompatible stack join");
                types.add(BasicInterpreter.NULL_TYPE.equals(type) ? Type.getObjectType("java/lang/Object") : type);
            }
            entries.add(types);
        }
        return entries;
    }

    private static final class Interpreter extends BasicInterpreter {
        Interpreter() { super(ASM9); }

        @Override public BasicValue newValue(final Type type) {
            if (type != null && (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY))
                return new BasicValue(type);
            return super.newValue(type);
        }

        @Override public BasicValue merge(final BasicValue left, final BasicValue right) {
            if (left.equals(right)) return left;
            if (left.isReference() && right.isReference()) {
                if (NULL_TYPE.equals(left.getType())) return right;
                if (NULL_TYPE.equals(right.getType())) return left;
                return BasicValue.REFERENCE_VALUE;
            }
            return super.merge(left, right);
        }

        @Override public BasicValue binaryOperation(final AbstractInsnNode instruction, final BasicValue left,
                                                   final BasicValue right) throws AnalyzerException {
            if (instruction.getOpcode() == AALOAD && left.getType() != null &&
                left.getType().getSort() == Type.ARRAY)
                return newValue(Type.getType(left.getType().getDescriptor().substring(1)));
            return super.binaryOperation(instruction, left, right);
        }
    }
}
