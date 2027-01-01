/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

/** Class files rather than record syntax, so the supplemental suite runs on JDK 8. */
public class RecordLoweringTests {
    private static final String OWNER = "Sample";
    private static final String[] NAMES = { "wide", "fraction", "values" };
    private static final String[] DESCRIPTORS = { "J", "D", "[Ljava/lang/String;" };

    @Test
    public void regeneratesWideComponentsAndVarargsButKeepsAnExplicitAccessor() {
        final String source = ModernDecompiler.decompile(record(false)).source;
        assertTrue(source, source.contains("public record Sample(long wide, double fraction, java.lang.String... values)"));
        assertTrue(source, source.contains("public long wide()"));
        assertFalse(source, source.contains("public double fraction()"));
        assertFalse(source, source.contains("hashCode()"));
        assertFalse(source, source.contains("private final"));
    }

    @Test
    public void regeneratesEmptyRecord() {
        final String source = ModernDecompiler.decompile(record(true)).source;
        assertEquals("public record Sample() {\n}\n", source);
    }

    @Test
    public void retainsModifiedCanonicalConstructor() {
        final ClassNode node = new MetadataFile(record(false)).type;
        final MethodNode ctor = node.methods.stream().filter(m -> m.name.equals("<init>")).findFirst().get();
        ctor.instructions.insertBefore(ctor.instructions.getLast(), new MethodInsnNode(
            INVOKESTATIC, "java/lang/System", "gc", "()V", false));
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        final String source = ModernDecompiler.decompile(writer.toByteArray()).source;
        assertTrue(source, source.contains("java.lang.System.gc()"));
        assertTrue(source, source.contains("this.wide = wide"));
        assertTrue(source, source.contains("public Sample(long wide, double fraction, java.lang.String... values)"));
    }

    @Test
    public void rejectsNonmatchingObjectMethodBootstrapRatherThanReplacingIt() {
        final ClassNode node = new MetadataFile(record(false)).type;
        final MethodNode hash = node.methods.stream().filter(m -> m.name.equals("hashCode")).findFirst().get();
        for (final AbstractInsnNode instruction : hash.instructions)
            if (instruction instanceof InvokeDynamicInsnNode)
                ((InvokeDynamicInsnNode) instruction).bsmArgs[1] = "wrong;component;names";
        assertUnsupported(node, "ObjectMethods");
    }

    private static void assertUnsupported(final ClassNode type, final String message) {
        final ClassWriter writer = new ClassWriter(0);
        type.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray());
            fail("Should not discard a nonmatching record member");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }

    private static byte[] record(final boolean empty) {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V16, ACC_PUBLIC | ACC_FINAL | ACC_SUPER | ACC_RECORD, OWNER, null, "java/lang/Record", null);
        final int count = empty ? 0 : NAMES.length;
        final Type[] parameters = new Type[count];
        for (int i = 0; i < count; i++) {
            parameters[i] = Type.getType(DESCRIPTORS[i]);
            writer.visitRecordComponent(NAMES[i], DESCRIPTORS[i], null).visitEnd();
            writer.visitField(ACC_PRIVATE | ACC_FINAL, NAMES[i], DESCRIPTORS[i], null, null).visitEnd();
            final MethodVisitor accessor = writer.visitMethod(ACC_PUBLIC, NAMES[i], "()" + DESCRIPTORS[i], null, null);
            accessor.visitCode();
            accessor.visitVarInsn(ALOAD, 0);
            accessor.visitFieldInsn(GETFIELD, OWNER, NAMES[i], DESCRIPTORS[i]);
            if (i == 0) { // user-defined accessor
                accessor.visitInsn(LCONST_1);
                accessor.visitInsn(LADD);
            }
            accessor.visitInsn(parameters[i].getOpcode(IRETURN));
            accessor.visitMaxs(0, 0);
            accessor.visitEnd();
        }

        final MethodVisitor ctor = writer.visitMethod(ACC_PUBLIC | (empty ? 0 : ACC_VARARGS), "<init>",
            Type.getMethodDescriptor(Type.VOID_TYPE, parameters), null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Record", "<init>", "()V", false);
        int slot = 1;
        for (int i = 0; i < count; i++) {
            ctor.visitVarInsn(ALOAD, 0);
            ctor.visitVarInsn(parameters[i].getOpcode(ILOAD), slot);
            ctor.visitFieldInsn(PUTFIELD, OWNER, NAMES[i], DESCRIPTORS[i]);
            slot += parameters[i].getSize();
        }
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        final Handle bootstrap = new Handle(H_INVOKESTATIC, "java/lang/runtime/ObjectMethods", "bootstrap",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/TypeDescriptor;" +
            "Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/invoke/MethodHandle;)Ljava/lang/Object;", false);
        final Object[] args = new Object[count + 2];
        args[0] = Type.getObjectType(OWNER);
        args[1] = empty ? "" : String.join(";", NAMES);
        for (int i = 0; i < count; i++)
            args[i + 2] = new Handle(H_GETFIELD, OWNER, NAMES[i], DESCRIPTORS[i], false);
        final String[] names = { "equals", "hashCode", "toString" };
        final String[] descs = { "(Ljava/lang/Object;)Z", "()I", "()Ljava/lang/String;" };
        for (int i = 0; i < names.length; i++) {
            final MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_FINAL, names[i], descs[i], null, null);
            method.visitCode();
            method.visitVarInsn(ALOAD, 0);
            if (i == 0) method.visitVarInsn(ALOAD, 1);
            method.visitInvokeDynamicInsn(names[i], "(L" + OWNER + ";" + descs[i].substring(1), bootstrap, args);
            method.visitInsn(i == 2 ? ARETURN : IRETURN);
            method.visitMaxs(0, 0);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
