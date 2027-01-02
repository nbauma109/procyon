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

/** Older javac uses a synthetic class containing only eager enum switch maps.
 * Keep its independent class initialization, exact integer mapping and linkage
 * error guards rather than assuming that switch labels are enum ordinals. */
final class JavacEnumSwitchMap {
    final String owner, enclosing, simpleName;
    private final Map<String, Table> tables = new LinkedHashMap<>();
    private final BlockBuilder graph;
    private final MethodNode initializer;
    private final Set<TryCatchBlockNode> guards = new HashSet<>();
    private int index;
    private String localEnum;
    /** Whether any switch still reads the map. */
    boolean used;

    private static final class Table {
        final String enumOwner;
        final Map<String, Integer> entries = new LinkedHashMap<>();

        Table(final String enumOwner) { this.enumOwner = enumOwner; }
    }

    JavacEnumSwitchMap(final ClassNode type, final ClassNode parent, final InnerClassNode inner) {
        owner = type.name;
        enclosing = parent.name;
        final Set<String> occupied = new HashSet<>();
        occupied.add(parent.name.substring(parent.name.lastIndexOf('/') + 1));
        for (final InnerClassNode member : parent.innerClasses)
            if (member.innerName != null) occupied.add(member.innerName);
        for (final FieldNode field : parent.fields) occupied.add(field.name);
        int suffix = 0;
        String candidate;
        do { candidate = "ProcyonEnumSwitchMap" + ++suffix; } while (occupied.contains(candidate));
        simpleName = candidate;

        require(type.access == (ACC_SUPER | ACC_SYNTHETIC) &&
            "java/lang/Object".equals(type.superName) && type.interfaces.isEmpty() &&
            enclosing.equals(type.outerClass) && type.outerMethod == null && type.outerMethodDesc == null &&
            (type.nestHostClass == null || type.nestHostClass.equals(parent.name) ||
                type.nestHostClass.equals(parent.nestHostClass)) &&
            empty(type.nestMembers) && empty(type.permittedSubclasses) && empty(type.recordComponents) &&
            type.signature == null && empty(type.visibleAnnotations) && empty(type.invisibleAnnotations) &&
            empty(type.visibleTypeAnnotations) && empty(type.invisibleTypeAnnotations) && empty(type.attrs) &&
            ((inner.access & ~ACC_SYNTHETIC) == ACC_STATIC) && inner.outerName == null && inner.innerName == null &&
            type.innerClasses.stream().anyMatch(i -> owner.equals(i.name) && i.outerName == null &&
                i.innerName == null && i.access == inner.access) &&
            type.innerClasses.stream().noneMatch(i -> owner.equals(i.outerName)) &&
            !type.fields.isEmpty() && type.methods.size() == 1);

        final Set<String> fields = new HashSet<>();
        for (final FieldNode field : type.fields) {
            require(field.access == (ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC) &&
                field.name.startsWith("$SwitchMap$") && "[I".equals(field.desc) &&
                field.signature == null && field.value == null && empty(field.visibleAnnotations) &&
                empty(field.invisibleAnnotations) && empty(field.visibleTypeAnnotations) &&
                empty(field.invisibleTypeAnnotations) && empty(field.attrs) && fields.add(field.name));
            JavaSourceEmitter.identifier(field.name);
        }
        initializer = type.methods.get(0);
        require("<clinit>".equals(initializer.name) && "()V".equals(initializer.desc) &&
            initializer.access == ACC_STATIC && initializer.signature == null &&
            empty(initializer.exceptions) && empty(initializer.visibleAnnotations) &&
            empty(initializer.invisibleAnnotations) && empty(initializer.visibleTypeAnnotations) &&
            empty(initializer.invisibleTypeAnnotations) && empty(initializer.visibleLocalVariableAnnotations) &&
            empty(initializer.invisibleLocalVariableAnnotations) && initializer.visibleParameterAnnotations == null &&
            initializer.invisibleParameterAnnotations == null && initializer.annotationDefault == null && empty(initializer.attrs));
        graph = new BlockBuilder(initializer);
        for (final AbstractInsnNode instruction : graph.code)
            require(empty(instruction.visibleTypeAnnotations) && empty(instruction.invisibleTypeAnnotations));
        while (peek() == INVOKESTATIC) readTable(fields);
        op(RETURN);
        require(index == graph.code.size() && fields.equals(tables.keySet()) &&
            guards.size() == initializer.tryCatchBlocks.size());
    }

    private void readTable(final Set<String> fields) {
        final MethodInsnNode values = call(INVOKESTATIC);
        final String enumOwner = values.owner;
        require("values".equals(values.name) && ("()[L" + enumOwner + ";").equals(values.desc));
        op(ARRAYLENGTH);
        final AbstractInsnNode allocation = next();
        require(allocation instanceof IntInsnNode && allocation.getOpcode() == NEWARRAY &&
            ((IntInsnNode) allocation).operand == T_INT);
        final FieldInsnNode write = field(PUTSTATIC);
        require(owner.equals(write.owner) && "[I".equals(write.desc) && fields.contains(write.name));
        final Table table = new Table(enumOwner);
        require(tables.putIfAbsent(write.name, table) == null);
        while (peek() == GETSTATIC) readMapping(write.name, table);
        require(!table.entries.isEmpty());
    }

    private void readMapping(final String name, final Table table) {
        final int start = index;
        final FieldInsnNode read = field(GETSTATIC);
        require(owner.equals(read.owner) && name.equals(read.name) && "[I".equals(read.desc));
        final FieldInsnNode constant = field(GETSTATIC);
        require(table.enumOwner.equals(constant.owner) && ("L" + table.enumOwner + ";").equals(constant.desc));
        JavaSourceEmitter.identifier(constant.name);
        final MethodInsnNode ordinal = call(INVOKEVIRTUAL);
        require(table.enumOwner.equals(ordinal.owner) && "ordinal".equals(ordinal.name) && "()I".equals(ordinal.desc));
        require(table.entries.putIfAbsent(constant.name, integer()) == null);
        op(IASTORE);
        final int end = index;
        final AbstractInsnNode jump = next();
        require(jump instanceof JumpInsnNode && jump.getOpcode() == GOTO);
        final int handler = index;
        final AbstractInsnNode discard = next();
        require(discard.getOpcode() == POP || discard instanceof VarInsnNode && discard.getOpcode() == ASTORE);
        require(boundary(((JumpInsnNode) jump).label) == index);
        final TryCatchBlockNode guard = initializer.tryCatchBlocks.stream().filter(h ->
            "java/lang/NoSuchFieldError".equals(h.type) && boundary(h.start) == start &&
                boundary(h.end) == end && boundary(h.handler) == handler).findFirst().orElseThrow(this::unsupported);
        require(guards.add(guard) && empty(guard.visibleTypeAnnotations) && empty(guard.invisibleTypeAnnotations));
    }

    Set<String> enumOwners() {
        final Set<String> result = new LinkedHashSet<>();
        for (final Table table : tables.values()) result.add(table.enumOwner);
        return result;
    }

    Map<String, Integer> entries(final String field, final String enumOwner) {
        final Table table = tables.get(field);
        return table == null || !table.enumOwner.equals(enumOwner) ? null : table.entries;
    }

    void localScope(final String enumOwner) { localEnum = enumOwner; }
    boolean isLocal() { return localEnum != null; }

    String target(final FieldInsnNode field, final JavaTypeNames names) {
        used = true;
        require(field.getOpcode() == GETSTATIC && "[I".equals(field.desc) && tables.containsKey(field.name));
        if (isLocal()) {
            names.javaType(Type.getObjectType(localEnum)); // verify lexical scope
            return simpleName;
        }
        return names.javaType(Type.getObjectType(enclosing)) + "." + simpleName;
    }

    void emit(final StringBuilder out, final JavaTypeNames names) {
        out.append(isLocal() ? "    final class " : "    private static final class ").append(simpleName).append(" {\n");
        for (final String field : tables.keySet())
            out.append("        static final int[] ").append(field).append(";\n");
        out.append("        static {\n");
        for (final Map.Entry<String, Table> entry : tables.entrySet()) {
            final String field = entry.getKey();
            final Table table = entry.getValue();
            final String enumType = names.javaType(Type.getObjectType(table.enumOwner));
            out.append("            ").append(field).append(" = new int[").append(enumType).append(".values().length];\n");
            for (final Map.Entry<String, Integer> mapping : table.entries.entrySet())
                out.append("            try { ").append(field).append('[').append(enumType).append('.')
                    .append(mapping.getKey()).append(".ordinal()] = ").append(mapping.getValue())
                    .append("; } catch (java.lang.NoSuchFieldError ignored) {}\n");
        }
        out.append("        }\n    }\n");
    }

    private int boundary(final LabelNode label) {
        final int block = graph.blockBoundary(label);
        return block == graph.starts.size() ? graph.code.size() : graph.starts.get(block);
    }
    private int peek() { return index < graph.code.size() ? graph.code.get(index).getOpcode() : -1; }
    private AbstractInsnNode next() { require(index < graph.code.size()); return graph.code.get(index++); }
    private void op(final int opcode) { require(next().getOpcode() == opcode); }
    private FieldInsnNode field(final int opcode) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof FieldInsnNode && instruction.getOpcode() == opcode);
        return (FieldInsnNode) instruction;
    }
    private MethodInsnNode call(final int opcode) {
        final AbstractInsnNode instruction = next();
        require(instruction instanceof MethodInsnNode && instruction.getOpcode() == opcode && !((MethodInsnNode) instruction).itf);
        return (MethodInsnNode) instruction;
    }
    private int integer() {
        final AbstractInsnNode instruction = next();
        final int opcode = instruction.getOpcode();
        if (opcode >= ICONST_M1 && opcode <= ICONST_5) return opcode - ICONST_0;
        if (opcode == BIPUSH || opcode == SIPUSH) return ((IntInsnNode) instruction).operand;
        if (opcode == LDC && ((LdcInsnNode) instruction).cst instanceof Integer) return (Integer) ((LdcInsnNode) instruction).cst;
        throw unsupported();
    }
    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private void require(final boolean condition) { if (!condition) throw unsupported(); }
    private UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported javac enum switch map " + owner);
    }
}
