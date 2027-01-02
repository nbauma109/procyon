/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 */

package com.strobel.decompiler;

import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.ClasspathTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import org.junit.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;

import static org.junit.Assert.assertTrue;
import static org.objectweb.asm.Opcodes.*;

/**
 * Since JDK 21, javac flags the parameters of bridge methods as synthetic in
 * {@code MethodParameters}. Calls to such a bridge, as to
 * {@code StringBuilder.setLength(int)}, keep their arguments. The classes are
 * built here so that the JDK running the test does not matter.
 */
public class BridgeParameterTests {
    @Test
    public void keepsTheArgumentsOfACallToABridge() {
        final CompositeTypeLoader loader = new CompositeTypeLoader(
            new ArrayTypeLoader(bridged()), new ArrayTypeLoader(caller()), new ClasspathTypeLoader()
        );

        for (final DecompilerSettings settings : new DecompilerSettings[] {
                DecompilerSettings.legacyDefaults(), DecompilerSettings.javaDefaults() }) {

            final PlainTextOutput output = new PlainTextOutput();

            settings.setTypeLoader(loader);
            Decompiler.decompile("Caller", output, settings);

            assertTrue(output.toString(), output.toString().contains(".setLength(5);"));
        }
    }

    /** A public class with a visibility bridge, as javac 21 writes it. */
    private static byte[] bridged() {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);

        writer.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Bridged", null, "java/lang/Object", null);

        final MethodVisitor bridge = writer.visitMethod(ACC_PUBLIC | ACC_BRIDGE | ACC_SYNTHETIC,
                                                        "setLength", "(I)V", null, null);
        bridge.visitParameter(null, ACC_SYNTHETIC);
        bridge.visitCode();
        bridge.visitInsn(RETURN);
        bridge.visitMaxs(0, 0);
        bridge.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] caller() {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);

        writer.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Caller", null, "java/lang/Object", null);

        final MethodVisitor constructor = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();

        final MethodVisitor call = writer.visitMethod(ACC_STATIC, "call", "(LBridged;)V", null, null);
        call.visitCode();
        call.visitVarInsn(ALOAD, 0);
        call.visitInsn(ICONST_5);
        call.visitMethodInsn(INVOKEVIRTUAL, "Bridged", "setLength", "(I)V", false);
        call.visitInsn(RETURN);
        call.visitMaxs(0, 0);
        call.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
