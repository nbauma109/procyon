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
import java.util.HashMap;
import java.util.Map;
import static org.objectweb.asm.Opcodes.*;

/** Recognizes the hidden enclosing-instance parameter and field of a member class.
 * Do not infer either from a dollar sign in a binary name. */
final class EnclosingInstance {
    final String owner, outer, simpleName, outerSimpleName, helper;
    final FieldNode field;
    private final Map<String, Integer> prefixes = new HashMap<>();
    private final Map<String, String> delegations = new HashMap<>();
    private final java.util.Set<String> accessors = new java.util.HashSet<>();

    EnclosingInstance(final ClassNode type, final InnerClassNode member, final JavaTypeNames names) {
        owner = type.name;
        outer = member.outerName;
        simpleName = member.innerName;
        final InnerClassNode outerMember = names.member(outer);
        outerSimpleName = outerMember == null ? outer.substring(outer.lastIndexOf('/') + 1) : outerMember.innerName;
        if (outerSimpleName == null || !"java/lang/Object".equals(type.superName) ||
            (type.access & (ACC_INTERFACE | ACC_ENUM | ACC_RECORD)) != 0)
            throw unsupported("member superclass or kind");
        FieldNode candidate = null;
        final String descriptor = Type.getObjectType(outer).getDescriptor();
        for (final FieldNode f : type.fields) {
            if ((f.access & ACC_SYNTHETIC) == 0) continue;
            if ((f.access & (ACC_STATIC | ACC_FINAL)) != ACC_FINAL ||
                !descriptor.equals(f.desc) || !f.name.matches("this\\$[0-9]+")) continue;
            if (candidate != null || f.signature != null || f.value != null ||
                f.visibleAnnotations != null || f.invisibleAnnotations != null ||
                f.visibleTypeAnnotations != null || f.invisibleTypeAnnotations != null || f.attrs != null)
                throw unsupported("ambiguous enclosing field");
            candidate = f;
        }
        field = candidate;
        String helperName = "procyonEnclosingInstance";
        // Avoid colliding with an actual method declaration.
        for (;;) {
            boolean conflict = false;
            for (final MethodNode method : type.methods)
                if (method.name.equals(helperName)) { conflict = true; break; }
            if (!conflict) break;
            helperName += "$";
        }
        helper = helperName;
        for (final MethodNode method : type.methods) {
            if (!"<init>".equals(method.name)) continue;
            final Type[] parameters = Type.getArgumentTypes(method.desc);
            if (parameters.length == 0 || !descriptor.equals(parameters[0].getDescriptor()) ||
                method.signature != null || !method.tryCatchBlocks.isEmpty())
                throw unsupported("constructor descriptor");
            final BlockBuilder graph = new BlockBuilder(method);
            if (graph.starts.isEmpty()) throw unsupported("empty constructor");
            final int end = graph.end(0);
            // javac 25 null-checks the enclosing argument in the constructor:
            // before storing it, or alone when it omits the unused field.
            final boolean guarded = field != null && 5 < end && load(graph.code.get(0), 0) &&
                nullChecked(type, graph, 1, end) && graph.code.get(5) instanceof FieldInsnNode &&
                graph.code.get(5).getOpcode() == PUTFIELD && matches((FieldInsnNode) graph.code.get(5));
            final boolean discarded = field == null && nullChecked(type, graph, 0, end) &&
                4 < end && graph.code.get(4).getOpcode() == POP;
            final boolean before = guarded || field != null && storeAt(graph, 0, end);
            // this(...) forwards the raw enclosing argument unchanged. Its
            // visible arguments remain ordinary Java constructor expressions.
            if (!before && end >= 4 && load(graph.code.get(0), 0) && load(graph.code.get(1), 1)) {
                MethodInsnNode target = null;
                int at = 2;
                for (; at < end; at++) {
                    final AbstractInsnNode instruction = graph.code.get(at);
                    if (instruction.getOpcode() == INVOKESPECIAL && instruction instanceof MethodInsnNode) {
                        target = (MethodInsnNode) instruction;
                        break;
                    }
                    if (instruction instanceof VarInsnNode && ((VarInsnNode) instruction).var <= 1)
                        throw unsupported("delegating constructor enclosing argument escapes");
                }
                if (target == null || target.itf || !owner.equals(target.owner) || !"<init>".equals(target.name) ||
                    method.desc.equals(target.desc) || at + 1 >= end)
                    throw unsupported("constructor delegation");
                final Type[] forwarded = Type.getArgumentTypes(target.desc);
                if (forwarded.length == 0 || !descriptor.equals(forwarded[0].getDescriptor()))
                    throw unsupported("delegating constructor descriptor");
                rejectEnclosingUses(graph, at + 1);
                prefixes.put(method.desc, at + 1);
                delegations.put(method.desc, target.desc);
                continue;
            }
            final int call = guarded ? 6 : discarded ? 5 : before ? 3 : 0;
            if (call + 2 >= end || !load(graph.code.get(call), 0) ||
                !(graph.code.get(call + 1) instanceof MethodInsnNode))
                throw unsupported("constructor prefix " + describePrefix(type, graph));
            final MethodInsnNode init = (MethodInsnNode) graph.code.get(call + 1);
            if (init.getOpcode() != INVOKESPECIAL || init.itf || !"java/lang/Object".equals(init.owner) ||
                !"<init>".equals(init.name) || !"()V".equals(init.desc))
                throw unsupported("constructor delegation");
            final boolean after = field != null && !before && storeAt(graph, call + 2, end);
            if (field != null && !before && !after) throw unsupported("missing enclosing field initialization");
            final int prefix = call + 2 + (after ? 3 : 0);
            if (prefix >= end) throw unsupported("constructor prefix boundary");
            rejectEnclosingUses(graph, prefix);
            prefixes.put(method.desc, prefix);
            delegations.put(method.desc, null);
        }
        if (prefixes.isEmpty()) throw unsupported("missing constructor");
        FinalFieldInitialization.validateDelegation(delegations);
        for (final MethodNode method : type.methods) {
            if (field == null || method.access != (ACC_STATIC | ACC_SYNTHETIC) ||
                !method.name.matches("access\\$[0-9]+") || !method.tryCatchBlocks.isEmpty() ||
                !method.desc.equals(Type.getMethodDescriptor(Type.getObjectType(outer), Type.getObjectType(owner))) ||
                method.signature != null || method.visibleAnnotations != null || method.invisibleAnnotations != null ||
                method.visibleTypeAnnotations != null || method.invisibleTypeAnnotations != null ||
                method.visibleParameterAnnotations != null || method.invisibleParameterAnnotations != null ||
                method.attrs != null || (method.exceptions != null && !method.exceptions.isEmpty())) continue;
            final BlockBuilder graph = new BlockBuilder(method);
            if (graph.code.size() == 3 && load(graph.code.get(0), 0) &&
                graph.code.get(1) instanceof FieldInsnNode && graph.code.get(1).getOpcode() == GETFIELD &&
                matches((FieldInsnNode) graph.code.get(1)) && graph.code.get(2).getOpcode() == ARETURN)
                accessors.add(method.name + method.desc);
        }
    }

    /** Report the actual short prefix when a compiler introduces a new
     * lowering, rather than weakening the enclosing-instance proof. */
    private static String describePrefix(final ClassNode type, final BlockBuilder graph) {
        final StringBuilder result = new StringBuilder("[");
        for (int i = 0; i < Math.min(8, graph.end(0)); i++) {
            if (i != 0) result.append(", ");
            final AbstractInsnNode instruction = graph.code.get(i);
            result.append(instruction.getOpcode());
            if (instruction instanceof VarInsnNode) result.append(" slot ").append(((VarInsnNode) instruction).var);
            else if (instruction instanceof FieldInsnNode) {
                final FieldInsnNode field = (FieldInsnNode) instruction;
                result.append(' ').append(field.name).append(field.desc);
                for (final FieldNode declaration : type.fields)
                    if (declaration.name.equals(field.name) && declaration.desc.equals(field.desc))
                        result.append(" flags=0x").append(Integer.toHexString(declaration.access));
            }
            else if (instruction instanceof MethodInsnNode) {
                final MethodInsnNode method = (MethodInsnNode) instruction;
                result.append(' ').append(method.owner).append('.').append(method.name).append(method.desc);
            }
        }
        return result.append(']').toString();
    }

    /** Match exactly {@code ALOAD 1; DUP; Objects.requireNonNull; POP},
     * which javac emits for class file version 69 and later. It is dropped
     * from source because recompiling regenerates it. */
    static boolean nullChecked(final ClassNode type, final BlockBuilder graph, final int index, final int end) {
        if ((type.version & 0xFFFF) < 69 || index + 3 >= end || !load(graph.code.get(index), 1) ||
            graph.code.get(index + 1).getOpcode() != DUP || !(graph.code.get(index + 2) instanceof MethodInsnNode) ||
            graph.code.get(index + 3).getOpcode() != POP) return false;
        final MethodInsnNode check = (MethodInsnNode) graph.code.get(index + 2);
        return check.getOpcode() == INVOKESTATIC && !check.itf && "java/util/Objects".equals(check.owner) &&
            "requireNonNull".equals(check.name) && "(Ljava/lang/Object;)Ljava/lang/Object;".equals(check.desc);
    }

    private void rejectEnclosingUses(final BlockBuilder graph, final int prefix) {
        for (int i = prefix; i < graph.code.size(); i++) {
            final AbstractInsnNode instruction = graph.code.get(i);
            if (instruction instanceof VarInsnNode) {
                final int slot = ((VarInsnNode) instruction).var;
                final int opcode = instruction.getOpcode();
                // ECJ and javac may read the original enclosing receiver in
                // initializer expressions rather than the synthetic field.
                if (slot == 1 && opcode != ALOAD || slot == 0 && (opcode == LSTORE || opcode == DSTORE))
                    throw unsupported("mutable enclosing parameter");
            }
            if (instruction instanceof IincInsnNode && ((IincInsnNode) instruction).var == 1)
                throw unsupported("mutable enclosing parameter");
        }
    }

    boolean delegating(final String descriptor) { return delegations.get(descriptor) != null; }

    private static boolean load(final AbstractInsnNode instruction, final int slot) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == ALOAD &&
            ((VarInsnNode) instruction).var == slot;
    }

    private boolean storeAt(final BlockBuilder graph, final int index, final int end) {
        return index + 2 < end && load(graph.code.get(index), 0) && load(graph.code.get(index + 1), 1) &&
            graph.code.get(index + 2) instanceof FieldInsnNode && graph.code.get(index + 2).getOpcode() == PUTFIELD &&
            matches((FieldInsnNode) graph.code.get(index + 2));
    }

    boolean matches(final FieldInsnNode instruction) {
        return field != null && owner.equals(instruction.owner) && field.name.equals(instruction.name) &&
            field.desc.equals(instruction.desc);
    }

    boolean accessor(final String name, final String descriptor) { return accessors.contains(name + descriptor); }

    boolean constructor(final String descriptor) { return prefixes.containsKey(descriptor); }

    int prefix(final String descriptor) {
        final Integer prefix = prefixes.get(descriptor);
        if (prefix == null) throw unsupported("unverified constructor");
        return prefix;
    }

    /** Whether any code reads the instance through the helper. */
    boolean used;

    String read(final String target) {
        used = true;
        return target + "." + helper + "()";
    }

    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: unsupported enclosing instance " + feature + ": " + owner);
    }
}
