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

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Reconstruct ECJ's lazy enum switch map, retaining its NoSuchFieldError guards
 * and volatile publication. Keep the integer dispatch so a missing enum
 * constant or an unmapped ordinal has exactly the original behavior. */
final class EnumSwitchTable {
    private final String owner;
    final FieldNode field;
    final MethodNode method;
    private String enumOwner;
    /** Whether any switch still reads the table. */
    boolean used;
    private final Map<String, Integer> mappings = new LinkedHashMap<>();
    private final BlockBuilder graph;
    private int index;

    EnumSwitchTable(final ClassNode type, final FieldNode field) {
        this.owner = type.name;
        this.field = field;
        JavaSourceEmitter.identifier(field.name);
        require(field.access == (ACC_PRIVATE | ACC_STATIC | ACC_VOLATILE | ACC_SYNTHETIC) &&
            "[I".equals(field.desc) && field.signature == null && field.value == null &&
            empty(field.visibleAnnotations) && empty(field.invisibleAnnotations) &&
            empty(field.visibleTypeAnnotations) && empty(field.invisibleTypeAnnotations) && empty(field.attrs));
        method = type.methods.stream().filter(m -> m.name.equals(field.name) && m.desc.equals("()[I"))
            .findFirst().orElseThrow(this::unsupported);
        require(method.access == (ACC_STATIC | ACC_SYNTHETIC) && method.signature == null &&
            empty(method.visibleAnnotations) && empty(method.invisibleAnnotations) &&
            empty(method.visibleTypeAnnotations) && empty(method.invisibleTypeAnnotations) &&
            empty(method.visibleLocalVariableAnnotations) && empty(method.invisibleLocalVariableAnnotations) &&
            method.visibleParameterAnnotations == null && method.invisibleParameterAnnotations == null &&
            empty(method.exceptions) && empty(method.attrs) && method.annotationDefault == null);
        graph = new BlockBuilder(method);
        for (final AbstractInsnNode instruction : graph.code)
            require(empty(instruction.visibleTypeAnnotations) && empty(instruction.invisibleTypeAnnotations));
        field(GETSTATIC, owner, field.name, "[I"); op(DUP);
        final int missing = jump(IFNULL);
        op(ARETURN); require(index == missing); op(POP);
        final MethodInsnNode values = call(INVOKESTATIC);
        enumOwner = values.owner;
        require(values.name.equals("values") && values.desc.equals("()[L" + enumOwner + ";"));
        op(ARRAYLENGTH);
        final AbstractInsnNode allocation = next();
        require(allocation instanceof IntInsnNode && allocation.getOpcode() == NEWARRAY &&
            ((IntInsnNode) allocation).operand == T_INT);
        var(ASTORE, 0);
        final Set<TryCatchBlockNode> used = new HashSet<>();
        while (peek() == ALOAD && index + 1 < graph.code.size() && graph.code.get(index + 1).getOpcode() == GETSTATIC) {
            final int start = index;
            var(ALOAD, 0);
            final AbstractInsnNode get = next();
            require(get instanceof FieldInsnNode && get.getOpcode() == GETSTATIC);
            final FieldInsnNode constant = (FieldInsnNode) get;
            require(constant.owner.equals(enumOwner) && constant.desc.equals("L" + enumOwner + ";"));
            JavaSourceEmitter.identifier(constant.name);
            final MethodInsnNode ordinal = call(INVOKEVIRTUAL);
            require(ordinal.owner.equals(enumOwner) && ordinal.name.equals("ordinal") && ordinal.desc.equals("()I"));
            final int value = integer();
            require(mappings.putIfAbsent(constant.name, value) == null);
            op(IASTORE);
            final int end = index, target = jump(GOTO), handler = index;
            op(POP); require(index == target);
            final TryCatchBlockNode guard = method.tryCatchBlocks.stream().filter(h ->
                "java/lang/NoSuchFieldError".equals(h.type) && boundary(h.start) == start &&
                boundary(h.end) == end && boundary(h.handler) == handler).findFirst().orElseThrow(this::unsupported);
            require(used.add(guard) && empty(guard.visibleTypeAnnotations) && empty(guard.invisibleTypeAnnotations));
        }
        var(ALOAD, 0); op(DUP); field(PUTSTATIC, owner, field.name, "[I"); op(ARETURN);
        require(index == graph.code.size() && used.size() == method.tryCatchBlocks.size());
    }

    String enumOwner() { return enumOwner; }
    Map<String, Integer> mappings() { return mappings; }

    void emit(final StringBuilder out, final JavaTypeNames names) {
        final String enumType = names.javaType(Type.getObjectType(enumOwner));
        out.append("    private static volatile int[] ").append(field.name).append(";\n");
        out.append("    static int[] ").append(method.name).append("() {\n")
            .append("        int[] table = ").append(field.name).append(";\n")
            .append("        if (table != null) return table;\n")
            .append("        table = new int[").append(enumType).append(".values().length];\n");
        for (final Map.Entry<String, Integer> mapping : mappings.entrySet())
            out.append("        try { table[").append(enumType).append('.').append(mapping.getKey())
                .append(".ordinal()] = ").append(mapping.getValue())
                .append("; } catch (java.lang.NoSuchFieldError ignored) {}\n");
        out.append("        ").append(field.name).append(" = table;\n")
            .append("        return table;\n    }\n");
    }

    private int boundary(final LabelNode label) {
        final int block = graph.blockBoundary(label);
        return block == graph.starts.size() ? graph.code.size() : graph.starts.get(block);
    }
    private int peek() { return index < graph.code.size() ? graph.code.get(index).getOpcode() : -1; }
    private AbstractInsnNode next() { require(index < graph.code.size()); return graph.code.get(index++); }
    private void op(final int opcode) { require(next().getOpcode() == opcode); }
    private void var(final int opcode, final int slot) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof VarInsnNode && instruction.getOpcode() == opcode && ((VarInsnNode) instruction).var == slot);
    }
    private int jump(final int opcode) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof JumpInsnNode && instruction.getOpcode() == opcode);
        return boundary(((JumpInsnNode) instruction).label);
    }
    private void field(final int opcode, final String owner, final String name, final String desc) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof FieldInsnNode && instruction.getOpcode() == opcode);
        final FieldInsnNode f = (FieldInsnNode) instruction;
        require(f.owner.equals(owner) && f.name.equals(name) && f.desc.equals(desc));
    }
    private MethodInsnNode call(final int opcode) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof MethodInsnNode && instruction.getOpcode() == opcode && !((MethodInsnNode) instruction).itf);
        return (MethodInsnNode) instruction;
    }
    private int integer() {
        final AbstractInsnNode instruction = next();
        final int op = instruction.getOpcode();
        if (op >= ICONST_M1 && op <= ICONST_5) return op - ICONST_0;
        if (op == BIPUSH || op == SIPUSH) return ((IntInsnNode) instruction).operand;
        if (op == LDC && ((LdcInsnNode) instruction).cst instanceof Integer) return (Integer) ((LdcInsnNode) instruction).cst;
        throw unsupported();
    }
    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private void require(final boolean condition) { if (!condition) throw unsupported(); }
    private UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported enum switch table " + owner + "." + field.name);
    }
}
