/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** JVM implementation of the modern pipeline's metadata-file boundary. */
final class MetadataFile {
    final ClassNode type;
    /** The local variable tables of the methods of {@link #type}. */
    final Map<MethodNode, List<LocalNames.Range>> locals = new IdentityHashMap<>();
    /** The first source line of each method which records line numbers. */
    final Map<MethodNode, Integer> lines = new IdentityHashMap<>();

    MetadataFile(final byte[] bytes) {
        type = new ClassNode();
        new ClassReader(bytes).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        parameterNames(bytes);
    }

    /** The engine reads instructions without debug information. Take only the
     * parameter names from it, and record them as method parameters. */
    private void parameterNames(final byte[] bytes) {
        final ClassNode debug = new ClassNode();
        new ClassReader(bytes).accept(debug, ClassReader.SKIP_FRAMES);
        for (final MethodNode method : type.methods) {
            method.parameters = null;
            for (final MethodNode source : debug.methods)
                if (method.name.equals(source.name) && method.desc.equals(source.desc))
                {
                    method.parameters = parameterNames(source);
                    if (source.localVariables != null) locals.put(method, ranges(source));
                    for (final AbstractInsnNode node : source.instructions)
                        if (node instanceof LineNumberNode) lines.merge(method, ((LineNumberNode) node).line, Math::min);
                }
        }
    }

    private static List<LocalNames.Range> ranges(final MethodNode method) {
        final Map<AbstractInsnNode, Integer> ordinals = new IdentityHashMap<>();
        int ordinal = 0;
        for (final AbstractInsnNode node : method.instructions) {
            ordinals.put(node, ordinal);
            if (node.getOpcode() >= 0) ordinal++;
        }
        final List<LocalNames.Range> result = new ArrayList<>();
        for (final LocalVariableNode local : method.localVariables)
            result.add(new LocalNames.Range(local.index, local.name, local.desc, local.signature,
                ordinals.get(local.start), ordinals.get(local.end)));
        return result;
    }

    private static List<ParameterNode> parameterNames(final MethodNode method) {
        if (method.localVariables == null) return null;
        final List<ParameterNode> result = new ArrayList<>();
        int slot = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (final Type parameter : Type.getArgumentTypes(method.desc)) {
            String found = null;
            for (final LocalVariableNode local : method.localVariables)
                if (local.index == slot && local.desc.equals(parameter.getDescriptor()) &&
                    startsMethod(method, local)) found = local.name;
            if (found == null) return null;
            result.add(new ParameterNode(found, 0));
            slot += parameter.getSize();
        }
        return result;
    }

    private static boolean startsMethod(final MethodNode method, final LocalVariableNode local) {
        for (AbstractInsnNode node = method.instructions.getFirst(); node != null; node = node.getNext()) {
            if (node == local.start) return true;
            if (node.getOpcode() >= 0) return false;
        }
        return false;
    }
}
