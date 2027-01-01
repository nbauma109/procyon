/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class FinallyRegionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void preservesReturnSnapshotAndCleanupExceptions() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "static int body(int n) { effects += 10; return 100 / n; } " +
            "static void cleanup(int n) { effects += 100; if (n <= 0) throw new IllegalStateException(\"cleanup\"); } " +
            "public static int run(int n) { effects = 0; try { return body(n); } finally { cleanup(n); } } " +
            "public static int after(int n) { effects = 0; int x; try { if (n < 0) x = 7; else x = body(n); } " +
            "finally { effects++; } return x + effects; } " +
            "public static int snapshot(int n) { try { return n; } finally { n++; effects = n; } } }");
        assertRoundTrip(original, "run", "after", "snapshot");
    }

    @Test
    public void reconstructsConditionalLoopAndSwitchCleanup() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "public static int conditional(int n) { effects = 0; try { return 100 / n; } " +
            "finally { if (n > 0) effects += 3; else effects += 5; } } " +
            "public static int after(int n) { effects = 0; try { effects = 100 / n; } " +
            "finally { if (n > 0) effects += 7; else effects += 11; } return effects; } " +
            "public static int loop(int n) { effects = 0; try { return 100 / n; } " +
            "finally { for (int i = 0; i < 3; i++) effects += i; } } " +
            "public static int dense(int n) { effects = 0; try { return 100 / n; } " +
            "finally { switch (n) { case 0: effects += 2; break; case 1: effects += 3; break; " +
            "case 2: effects += 4; break; default: effects += 5; } } } " +
            "public static int sparse(int n) { effects = 0; try { return 100 / n; } " +
            "finally { switch (n) { case -3: effects += 2; break; case 100: effects += 3; break; " +
            "default: effects += 5; } } } }");
        assertRoundTrip(original, "conditional", "after", "loop", "dense", "sparse");
    }

    @Test
    public void explicitCleanupThrowReplacesBodyExceptionOrReturn() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "public static int run(int n) { effects = 0; try { return 100 / n; } " +
            "finally { effects++; if (n <= 0) throw new IllegalStateException(\"cleanup\"); } } " +
            "public static int after(int n) { effects = 0; try { effects = 100 / n; } " +
            "finally { effects++; if (n <= 0) throw new IllegalStateException(\"cleanup\"); } return effects; } }");
        assertRoundTrip(original, "run", "after");
    }

    @Test
    public void normalCleanupAfterHandlerLikeEcj() throws Exception {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        writer.visitField(ACC_PUBLIC | ACC_STATIC, "effects", "I", null, null).visitEnd();
        final MethodVisitor constructor = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        final MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, "run", "(I)I", null, null);
        final Label start = new Label(), handler = new Label(), normal = new Label();
        method.visitCode();
        method.visitTryCatchBlock(start, handler, handler, null);
        method.visitInsn(ICONST_0);
        method.visitFieldInsn(PUTSTATIC, "Fixture", "effects", "I");
        method.visitLabel(start);
        method.visitIntInsn(BIPUSH, 100);
        method.visitVarInsn(ILOAD, 0);
        method.visitInsn(IDIV);
        method.visitVarInsn(ISTORE, 1);
        method.visitJumpInsn(GOTO, normal);
        method.visitLabel(handler);
        method.visitVarInsn(ASTORE, 2);
        conditionalCleanup(method);
        method.visitVarInsn(ALOAD, 2);
        method.visitInsn(ATHROW);
        method.visitLabel(normal);
        conditionalCleanup(method);
        method.visitVarInsn(ILOAD, 1);
        method.visitInsn(IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        final File original = folder.newFolder();
        Files.write(new File(original, "Fixture.class").toPath(), writer.toByteArray());
        assertRoundTrip(original, "run");
    }

    @Test
    public void rejectsDifferentExceptionalCleanup() throws Exception {
        final File original = compile("public class Fixture { static int effects; " +
            "public static int run(int n) { try { return 100 / n; } finally { effects++; } } }");
        final ClassNode node = new ClassNode();
        new ClassReader(Files.readAllBytes(new File(original, "Fixture.class").toPath())).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        for (AbstractInsnNode instruction = method.tryCatchBlocks.get(0).handler; instruction != null; instruction = instruction.getNext()) {
            if (instruction.getOpcode() == ICONST_1) {
                method.instructions.set(instruction, new InsnNode(ICONST_2));
                break;
            }
        }
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("The exceptional cleanup must not be replaced by a different normal cleanup");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("finally"));
        }
    }

    @Test
    public void rejectsDifferentExceptionalBranchTarget() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "public static int run(int n) { try { return 100 / n; } " +
            "finally { if (n > 0) effects++; else effects += 2; } } }");
        final ClassNode node = new ClassNode();
        new ClassReader(Files.readAllBytes(new File(original, "Fixture.class").toPath())).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        JumpInsnNode conditional = null, jump = null;
        for (AbstractInsnNode instruction = method.tryCatchBlocks.get(0).handler; instruction != null; instruction = instruction.getNext()) {
            if (!(instruction instanceof JumpInsnNode)) continue;
            if (instruction.getOpcode() == GOTO) { jump = (JumpInsnNode) instruction; break; }
            conditional = (JumpInsnNode) instruction;
        }
        assertNotNull(conditional);
        assertNotNull(jump);
        // Keep all opcodes and operands other than one branch target identical.
        // On one exceptional path both cleanup arms now execute.
        jump.label = conditional.label;
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("Different cleanup control flow must not be discarded");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("finally"));
        }
    }

    @Test
    public void rejectsRenamingInitializedLocal() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "public static int run(int n, int other) { try { return 100 / n; } finally { effects += n; } } }");
        final ClassNode node = new ClassNode();
        new ClassReader(Files.readAllBytes(new File(original, "Fixture.class").toPath())).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        boolean changed = false;
        for (AbstractInsnNode instruction = method.tryCatchBlocks.get(0).handler; instruction != null; instruction = instruction.getNext()) {
            if (instruction.getOpcode() == ILOAD && ((VarInsnNode) instruction).var == 0) {
                ((VarInsnNode) instruction).var = 1;
                changed = true;
                break;
            }
        }
        assertTrue(changed);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("A different initialized local cannot be treated as a scratch-slot rename");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("finally"));
        }
    }

    private static void conditionalCleanup(final MethodVisitor method) {
        final Label otherwise = new Label(), done = new Label();
        method.visitVarInsn(ILOAD, 0);
        method.visitJumpInsn(IFLE, otherwise);
        cleanup(method, ICONST_1);
        method.visitJumpInsn(GOTO, done);
        method.visitLabel(otherwise);
        cleanup(method, ICONST_2);
        method.visitLabel(done);
    }

    private static void cleanup(final MethodVisitor method, final int increment) {
        method.visitFieldInsn(GETSTATIC, "Fixture", "effects", "I");
        method.visitInsn(increment);
        method.visitInsn(IADD);
        method.visitFieldInsn(PUTSTATIC, "Fixture", "effects", "I");
    }

    private void assertRoundTrip(final File original, final String... methods) throws Exception {
        final String source = ModernDecompiler.decompile(
            Files.readAllBytes(new File(original, "Fixture.class").toPath()), name -> null).source;
        assertTrue(source, source.contains("} finally {"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (final String method : methods) for (final int n : new int[]{-3, 0, 1, 2, 5, 100}) {
                assertEquals(method + " " + n, outcome(left, method, n), outcome(right, method, n));
                assertEquals(method + " effects " + n, left.getField("effects").get(null), right.getField("effects").get(null));
            }
        }
    }

    private static Object outcome(final Class<?> type, final String method, final int n) throws Exception {
        try {
            return type.getMethod(method, int.class).invoke(null, n);
        }
        catch (InvocationTargetException e) {
            return e.getCause().getClass().getName() + ": " + e.getCause().getMessage();
        }
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
