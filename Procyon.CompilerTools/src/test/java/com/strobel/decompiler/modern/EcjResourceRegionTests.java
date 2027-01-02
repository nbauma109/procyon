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

import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

/** ECJ's shared primary/secondary exception protocol, independent of ECJ runtime availability. */
public class EcjResourceRegionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void preservesNullCloseAndSelfSuppressionAcrossCompilers() throws Exception {
        final byte[] original = fixture(false);
        final String source = ModernDecompiler.decompile(original, name -> null).source;
        assertTrue(source, source.contains(".addSuppressed("));
        final File left = folder.newFolder(), right = folder.newFolder();
        Files.write(new File(left, "Fixture.class").toPath(), original);
        final File java = new File(right, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", right.getPath(), java.getPath()));
        try (URLClassLoader a = loader(left); URLClassLoader b = loader(right)) {
            final Class<?> old = a.loadClass("Fixture"), rebuilt = b.loadClass("Fixture");
            for (int mode = 0; mode < 6; mode++) assertEquals(outcome(old, mode), outcome(rebuilt, mode));
            assertEquals("primary:0:1", outcome(rebuilt, 3));
            assertEquals("primary:1:1", outcome(rebuilt, 4));
        }
    }

    /** A JDK reader's close cannot rethrow the body's exception, so the ECJ
     * protocol and javac's syntax behave alike. The class is ECJ's output. */
    @Test
    public void usesResourceSyntaxWhereCloseCannotFail() throws Exception {
        final byte[] original;
        try (java.io.InputStream input = EcjResourceRegionTests.class.getResourceAsStream(
                "/modern-ecj/SilentResource.class")) {
            final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) >= 0; ) bytes.write(buffer, 0, read);
            original = bytes.toByteArray();
        }
        final String source = ModernDecompiler.decompile(original, name -> null).source;
        assertTrue(source, source.contains("try (StringReader reader = new StringReader(text)) {"));
        assertTrue(source, source.contains("return reader.read();"));
        assertFalse(source, source.contains("addSuppressed"));
        assertFalse(source, source.contains("null"));
        final File directory = folder.newFolder();
        final File java = new File(directory, "SilentResource.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-d", directory.getPath(), java.getPath()));
        try (URLClassLoader rebuilt = loader(directory)) {
            assertEquals(97, rebuilt.loadClass("SilentResource").getMethod("run").invoke(null));
        }
    }

    @Test
    public void rejectsWrongSelfSuppressionBranch() throws Exception {
        try {
            ModernDecompiler.decompile(fixture(true), name -> null);
            fail("A different suppression condition must not be reconstructed");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("overlapping exception handlers"));
        }
    }

    @Test
    public void preservesReturnValuesAndSplitCleanupRanges() throws Exception {
        for (final int count : new int[]{1, 2, 3}) {
            for (final boolean reference : new boolean[]{false, true}) {
                final byte[] original = returnFixture(count, reference, false);
                final String source = ModernDecompiler.decompile(original, name -> null).source;
                final File left = folder.newFolder(), right = folder.newFolder();
                Files.write(new File(left, "Fixture.class").toPath(), original);
                final File java = new File(right, "Fixture.java");
                Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
                assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                    "-d", right.getPath(), java.getPath()));
                try (URLClassLoader a = loader(left); URLClassLoader b = loader(right)) {
                    final Class<?> old = a.loadClass("Fixture"), rebuilt = b.loadClass("Fixture");
                    for (int mode = 0; mode < 6; mode++)
                        assertEquals(source, returnOutcome(old, count, reference, mode),
                            returnOutcome(rebuilt, count, reference, mode));
                }
            }
        }
    }

    @Test
    public void rejectsSplitRangeThatDoesNotProtectExceptionalClose() throws Exception {
        try {
            ModernDecompiler.decompile(returnFixture(3, false, true), name -> null);
            fail("Missing exceptional protection must not be reconstructed");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("overlapping exception handlers"));
        }
    }

    private static String returnOutcome(final Class<?> type, final int count,
                                        final boolean reference, final int mode) throws Exception {
        final RuntimeException primary = new RuntimeException("primary");
        final StringBuilder trace = new StringBuilder();
        final Class<?>[] params = new Class<?>[count + 1];
        final Object[] args = new Object[count + 1];
        for (int i = 0; i < count; i++) {
            final int id = i;
            params[i] = AutoCloseable.class;
            args[i] = mode == 0 ? null : (AutoCloseable) () -> {
                trace.append(id);
                if (mode == 3) throw primary;
                if (mode >= 4) throw new IllegalStateException("close" + id);
            };
        }
        final java.util.function.Supplier<Object> body = () -> {
            trace.append('b');
            if (mode >= 2 && mode <= 4) throw primary;
            return reference ? "saved" : 0x123456789abcdefL;
        };
        params[count] = reference ? java.util.function.Supplier.class : java.util.function.LongSupplier.class;
        args[count] = reference ? body : (java.util.function.LongSupplier) () -> (Long) body.get();
        try {
            return type.getMethod("run", params).invoke(null, args) + ":" + trace;
        }
        catch (InvocationTargetException e) {
            final Throwable error = e.getCause();
            final StringBuilder result = new StringBuilder(error.getMessage());
            for (final Throwable suppressed : error.getSuppressed()) result.append('/').append(suppressed.getMessage());
            return result + ":" + trace;
        }
    }

    /** Mirrors ECJ's split ranges around a terminal return, with one operand
     * stack value carried through every normal close. */
    private static byte[] returnFixture(final int count, final boolean reference, final boolean missingSplit) {
        final ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        w.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final MethodVisitor c = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        c.visitCode();
        c.visitVarInsn(ALOAD, 0);
        c.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        c.visitInsn(RETURN);
        c.visitMaxs(0, 0);
        c.visitEnd();
        final String supplier = reference ? "java/util/function/Supplier" : "java/util/function/LongSupplier";
        final String result = reference ? "Ljava/lang/Object;" : "J";
        final StringBuilder descriptor = new StringBuilder("(");
        for (int i = 0; i < count; i++) descriptor.append("Ljava/lang/AutoCloseable;");
        descriptor.append('L').append(supplier).append(";)").append(result);
        final MethodVisitor m = w.visitMethod(ACC_PUBLIC | ACC_STATIC, "run",
            descriptor.toString(), null, new String[]{"java/lang/Exception"});
        final int primary = count + 1, secondary = count + 2;
        final Label start = new Label();
        final Label[] normal = new Label[count + 1], handlers = new Label[count + 1];
        for (int i = 0; i <= count; i++) {
            normal[i] = new Label();
            handlers[i] = new Label();
        }
        m.visitCode();
        for (int i = 0; i <= count; i++) {
            m.visitTryCatchBlock(start, normal[i], handlers[i], null);
            if (i > 0 && !(missingSplit && i == count))
                m.visitTryCatchBlock(handlers[0], handlers[i], handlers[i], null);
        }
        m.visitInsn(ACONST_NULL);
        m.visitVarInsn(ASTORE, primary);
        m.visitInsn(ACONST_NULL);
        m.visitVarInsn(ASTORE, secondary);
        m.visitLabel(start);
        m.visitVarInsn(ALOAD, count);
        m.visitMethodInsn(INVOKEINTERFACE, supplier, reference ? "get" : "getAsLong", "()" + result, true);
        for (int i = 0; i < count; i++) {
            m.visitLabel(normal[i]);
            close(m, count - i - 1, normal[i + 1]);
        }
        m.visitLabel(normal[count]);
        m.visitInsn(reference ? ARETURN : LRETURN);
        for (int i = 0; i <= count; i++) {
            m.visitLabel(handlers[i]);
            if (i == 0) m.visitVarInsn(ASTORE, primary);
            else merge(m, primary, secondary);
            if (i < count) {
                final Label skip = new Label();
                close(m, count - i - 1, skip);
                m.visitLabel(skip);
            }
            m.visitVarInsn(ALOAD, primary);
            m.visitInsn(ATHROW);
        }
        m.visitMaxs(0, 0);
        m.visitEnd();
        w.visitEnd();
        return w.toByteArray();
    }

    private static void merge(final MethodVisitor m, final int primary, final int secondary) {
        final Label compare = new Label(), done = new Label();
        m.visitVarInsn(ASTORE, secondary);
        m.visitVarInsn(ALOAD, primary);
        m.visitJumpInsn(IFNONNULL, compare);
        m.visitVarInsn(ALOAD, secondary);
        m.visitVarInsn(ASTORE, primary);
        m.visitJumpInsn(GOTO, done);
        m.visitLabel(compare);
        m.visitVarInsn(ALOAD, primary);
        m.visitVarInsn(ALOAD, secondary);
        m.visitJumpInsn(IF_ACMPEQ, done);
        m.visitVarInsn(ALOAD, primary);
        m.visitVarInsn(ALOAD, secondary);
        m.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Throwable", "addSuppressed", "(Ljava/lang/Throwable;)V", false);
        m.visitLabel(done);
    }

    private static String outcome(final Class<?> type, final int mode) throws Exception {
        final RuntimeException primary = new RuntimeException("primary"), secondary = new RuntimeException("secondary");
        final int[] effects = {0};
        final Runnable body = () -> { if (mode >= 2 && mode <= 4) throw primary; };
        final AutoCloseable resource = mode == 0 ? null : () -> {
            effects[0]++;
            if (mode == 3) throw primary;
            if (mode >= 4) throw secondary;
        };
        try {
            type.getMethod("run", AutoCloseable.class, Runnable.class).invoke(null, resource, body);
            return "normal:" + effects[0];
        }
        catch (InvocationTargetException e) {
            final Throwable error = e.getCause();
            return error.getMessage() + ":" + error.getSuppressed().length + ":" + effects[0];
        }
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }

    private static byte[] fixture(final boolean wrongBranch) {
        final ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        w.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final MethodVisitor c = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        c.visitCode();
        c.visitVarInsn(ALOAD, 0);
        c.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        c.visitInsn(RETURN);
        c.visitMaxs(0, 0);
        c.visitEnd();
        final MethodVisitor m = w.visitMethod(ACC_PUBLIC | ACC_STATIC, "run",
            "(Ljava/lang/AutoCloseable;Ljava/lang/Runnable;)V", null, new String[]{"java/lang/Exception"});
        final Label start = new Label(), end = new Label(), handler = new Label(), suppress = new Label(),
            exceptionalEnd = new Label(), compare = new Label(), rethrow = new Label(), continuation = new Label();
        m.visitCode();
        m.visitTryCatchBlock(start, end, handler, null);
        m.visitTryCatchBlock(start, suppress, suppress, null);
        m.visitInsn(ACONST_NULL);
        m.visitVarInsn(ASTORE, 2);
        m.visitInsn(ACONST_NULL);
        m.visitVarInsn(ASTORE, 3);
        m.visitLabel(start);
        m.visitVarInsn(ALOAD, 1);
        m.visitMethodInsn(INVOKEINTERFACE, "java/lang/Runnable", "run", "()V", true);
        m.visitLabel(end);
        close(m, continuation);
        m.visitJumpInsn(GOTO, continuation);
        m.visitLabel(handler);
        m.visitVarInsn(ASTORE, 2);
        close(m, exceptionalEnd);
        m.visitLabel(exceptionalEnd);
        m.visitVarInsn(ALOAD, 2);
        m.visitInsn(ATHROW);
        m.visitLabel(suppress);
        m.visitVarInsn(ASTORE, 3);
        m.visitVarInsn(ALOAD, 2);
        m.visitJumpInsn(IFNONNULL, compare);
        m.visitVarInsn(ALOAD, 3);
        m.visitVarInsn(ASTORE, 2);
        m.visitJumpInsn(GOTO, rethrow);
        m.visitLabel(compare);
        m.visitVarInsn(ALOAD, 2);
        m.visitVarInsn(ALOAD, 3);
        m.visitJumpInsn(wrongBranch ? IF_ACMPNE : IF_ACMPEQ, rethrow);
        m.visitVarInsn(ALOAD, 2);
        m.visitVarInsn(ALOAD, 3);
        m.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Throwable", "addSuppressed", "(Ljava/lang/Throwable;)V", false);
        m.visitLabel(rethrow);
        m.visitVarInsn(ALOAD, 2);
        m.visitInsn(ATHROW);
        m.visitLabel(continuation);
        m.visitInsn(RETURN);
        m.visitMaxs(0, 0);
        m.visitEnd();
        w.visitEnd();
        return w.toByteArray();
    }

    private static void close(final MethodVisitor m, final Label skip) {
        close(m, 0, skip);
    }

    private static void close(final MethodVisitor m, final int resource, final Label skip) {
        m.visitVarInsn(ALOAD, resource);
        m.visitJumpInsn(IFNULL, skip);
        m.visitVarInsn(ALOAD, resource);
        m.visitMethodInsn(INVOKEINTERFACE, "java/lang/AutoCloseable", "close", "()V", true);
    }
}
