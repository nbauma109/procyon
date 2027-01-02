/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

/** Supplemental behavioral tests that need a Java 21 compiler and runtime. */
public class ModernJava21Tests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void recordPatternAccessorsWrapOnlyTheirOwnExceptions() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        final String source = "public class Fixture { " +
            "static int calls; public static int calls() { return calls; } " +
            "record Point(int value) { public int value() { calls++; " +
            "if (value < 0) throw new IllegalStateException(\"accessor\"); return value; } } " +
            "static int guard(int n) { if (n == 0) throw new IllegalArgumentException(\"guard\"); return n; } " +
            "public static int instance(int n) { calls = 0; Object o = new Point(n); " +
            "if (o instanceof Point(int value)) return guard(value); return -1; } " +
            "public static int switched(int n) { calls = 0; Object o = new Point(n); " +
            "return switch(o) { case Point(int value) when value > 1 -> guard(value); " +
            "case Point(int value) -> guard(value); default -> -1; }; } " +
            "public static int direct(int n) { calls = 0; return new Point(n).value(); } }";
        for (final String debug : new String[] { "-g", "-g:none" }) {
            final File original = compile(compiler, source, debug);
            final PlainTextOutput output = new PlainTextOutput();
            Decompiler.decompile(new File(original, "Fixture.class").getAbsolutePath(), output, DecompilerSettings.javaDefaults());
            final File rebuilt = compile(compiler, output.toString(), debug);
            try (URLClassLoader left = new URLClassLoader(new URL[] { original.toURI().toURL() }, null);
                 URLClassLoader right = new URLClassLoader(new URL[] { rebuilt.toURI().toURL() }, null)) {
                final Class<?> a = left.loadClass("Fixture"), b = right.loadClass("Fixture");
                for (final String method : new String[] { "instance", "switched", "direct" }) {
                    for (final int n : new int[] { -1, 0, 1, 2 }) {
                        assertEquals(output.toString(), outcome(a, method, n), outcome(b, method, n));
                    }
                }
            }
        }
    }

    private static String outcome(final Class<?> type, final String name, final int n) throws Exception {
        String result;
        try {
            result = "return:" + type.getMethod(name, int.class).invoke(null, n);
        }
        catch (java.lang.reflect.InvocationTargetException e) {
            final StringBuilder errors = new StringBuilder();
            for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause())
                errors.append(cause.getClass().getName()).append(':').append(cause.getMessage()).append(';');
            result = errors.toString();
        }
        return result + " calls:" + type.getMethod("calls").invoke(null);
    }

    @Test
    public void switchBootstrapPreservesRestartIndexAndLabelKinds() throws Exception {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(V21, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final MethodVisitor constructor = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        final MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, "select", "(Ljava/lang/Object;I)I", null, null);
        method.visitCode();
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ILOAD, 1);
        method.visitInvokeDynamicInsn("typeSwitch", "(Ljava/lang/Object;I)I",
            new Handle(H_INVOKESTATIC, "java/lang/runtime/SwitchBootstraps", "typeSwitch",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;", false),
            97, "a", Type.getType("[I"), Type.getType("Ljava/lang/String;"), Type.getType("Ljava/lang/String;"));
        method.visitInsn(IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        final File original = folder.newFolder();
        Files.write(new File(original, "Fixture.class").toPath(), writer.toByteArray());
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getAbsolutePath(), output);
        final File rebuilt = compile(ToolProvider.getSystemJavaCompiler(), output.toString(), "-g");
        try (URLClassLoader left = new URLClassLoader(new URL[] { original.toURI().toURL() }, null);
             URLClassLoader right = new URLClassLoader(new URL[] { rebuilt.toURI().toURL() }, null)) {
            final Class<?> a = left.loadClass("Fixture"), b = right.loadClass("Fixture");
            final Object asymmetric = new Object() {
                @Override public boolean equals(final Object other) { return "a".equals(other); }
                @Override public int hashCode() { return "a".hashCode(); }
            };
            for (final Object value : new Object[] { null, 97, 97L, 97.9, 'a', "a", "b", new int[1], new Object(), asymmetric }) {
                for (int restart = -1; restart <= 6; restart++) {
                    assertEquals(output.toString(), select(a, value, restart), select(b, value, restart));
                }
            }
        }
    }

    @Test
    public void arbitrarySharedAccessorHandlerIsNotDiscarded() throws Exception {
        final File original = compile(ToolProvider.getSystemJavaCompiler(),
            "public class Fixture { record Pair(int x, int y) {} " +
            "public static int match(Object o) { if (o instanceof Pair(int x, int y)) return x+y; return -1; } }", "-g");
        final File classFile = new File(original, "Fixture.class");
        final org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(Files.readAllBytes(classFile.toPath())).accept(node, 0);
        final org.objectweb.asm.tree.MethodNode match = node.methods.stream().filter(m -> "match".equals(m.name)).findFirst().get();
        assertTrue(match.tryCatchBlocks.size() > 1);
        final org.objectweb.asm.tree.LabelNode handler = match.tryCatchBlocks.get(0).handler;
        match.instructions.insert(handler, new org.objectweb.asm.tree.MethodInsnNode(
            INVOKESTATIC, "java/lang/System", "gc", "()V", false));
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        Files.write(classFile.toPath(), writer.toByteArray());
        try {
            Decompiler.decompile(classFile.getAbsolutePath(), new PlainTextOutput());
            fail("An arbitrary shared catch body must not be discarded");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    @Test
    public void existingResourceSyntaxPreservesCheckedCloseAndSuppression() throws Exception {
        final String source = "public class Fixture { public static int run(AutoCloseable resource, int n) throws Exception { " +
            "try (resource) { return 100 / n; } } }";
        final File original = compile(ToolProvider.getSystemJavaCompiler(), source, "-g");
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getAbsolutePath(), output);
        assertTrue(output.toString(), output.toString().contains("try (AutoCloseable "));
        final File rebuilt = compile(ToolProvider.getSystemJavaCompiler(), output.toString(), "-g");
        try (URLClassLoader a = new URLClassLoader(new URL[]{original.toURI().toURL()}, null);
             URLClassLoader b = new URLClassLoader(new URL[]{rebuilt.toURI().toURL()}, null)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (final int n : new int[]{0, 1, -3})
                for (final boolean fail : new boolean[]{false, true}) {
                    final int[] closes = {0, 0};
                    final AutoCloseable l = () -> { closes[0]++; if (fail) throw new java.io.IOException("close"); };
                    final AutoCloseable r = () -> { closes[1]++; if (fail) throw new java.io.IOException("close"); };
                    assertEquals(resourceOutcome(left, l, n), resourceOutcome(right, r, n));
                    assertArrayEquals(new int[]{1, 1}, closes);
                    assertEquals(resourceOutcome(left, null, n), resourceOutcome(right, null, n));
                }
        }
    }

    private static String resourceOutcome(final Class<?> type, final AutoCloseable resource, final int n) throws Exception {
        try {
            return "return:" + type.getMethod("run", AutoCloseable.class, int.class).invoke(null, resource, n);
        }
        catch (java.lang.reflect.InvocationTargetException e) {
            final Throwable error = e.getCause();
            final StringBuilder result = new StringBuilder(error.getClass().getName()).append(':').append(error.getMessage());
            for (final Throwable suppressed : error.getSuppressed())
                result.append(" suppressed:").append(suppressed.getClass().getName()).append(':').append(suppressed.getMessage());
            return result.toString();
        }
    }

    private static Object select(final Class<?> type, final Object value, final int restart) throws Exception {
        try {
            return type.getMethod("select", Object.class, int.class).invoke(null, value, restart);
        }
        catch (java.lang.reflect.InvocationTargetException e) {
            return e.getCause().getClass().getName();
        }
    }

    /** javac 23 and later select among repeated exact primitive labels. */
    @Test
    public void primitiveTypeSwitchKeepsTheRestartIndex() throws Exception {
        final ClassWriter type = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        type.visit(V21, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final MethodVisitor constructor = type.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        final ConstantDynamic label = new ConstantDynamic("I", "Ljava/lang/Class;", new Handle(H_INVOKESTATIC,
            "java/lang/invoke/ConstantBootstraps", "primitiveClass",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Class;", false));
        final MethodVisitor method = type.visitMethod(ACC_PUBLIC | ACC_STATIC, "run", "(II)I", null, null);
        method.visitCode();
        method.visitVarInsn(ILOAD, 0);
        method.visitVarInsn(ILOAD, 1);
        method.visitInvokeDynamicInsn("typeSwitch", "(II)I", new Handle(H_INVOKESTATIC,
            "java/lang/runtime/SwitchBootstraps", "typeSwitch", "(Ljava/lang/invoke/MethodHandles$Lookup;" +
            "Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;", false),
            label, label);
        method.visitInsn(IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        type.visitEnd();

        final String source = ModernDecompiler.decompile(type.toByteArray(), name -> null).source;
        try (URLClassLoader rebuilt = new URLClassLoader(new URL[] {
                compile(ToolProvider.getSystemJavaCompiler(), source, "-g").toURI().toURL() }, null)) {
            final java.lang.reflect.Method run = rebuilt.loadClass("Fixture").getMethod("run", int.class, int.class);
            for (int restart = 0; restart <= 2; restart++) assertEquals(source, restart, run.invoke(null, 7, restart));
            try {
                run.invoke(null, 7, 3);
                fail("A restart index past the labels must still be rejected");
            }
            catch (java.lang.reflect.InvocationTargetException expected) {
                assertTrue(expected.getCause() instanceof IndexOutOfBoundsException);
            }
        }
    }

    @Test
    public void recordPatternSwitchIsRebuilt() throws Exception {
        final String input = "public class Fixture {\n" +
            "    sealed interface Shape {}\n" +
            "    record Circle(int radius) implements Shape {}\n" +
            "    record Square(int side) implements Shape {}\n" +
            "    static String describe(Shape shape) {\n" +
            "        return switch (shape) {\n" +
            "            case Circle circle when circle.radius() > 1 -> \"big circle\";\n" +
            "            case Circle circle -> \"circle\";\n" +
            "            case Square(int side) -> \"square \" + side;\n" +
            "        };\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return describe(new Circle(2)) + describe(new Circle(1)) + describe(new Square(3));\n" +
            "    }\n" +
            "}\n";
        final File classes = compile(ToolProvider.getSystemJavaCompiler(), input, "-g");
        final String source = ModernDecompiler.decompile(Files.readAllBytes(new File(classes, "Fixture.class").toPath()),
            name -> {
                try {
                    return Files.readAllBytes(new File(classes, name + ".class").toPath());
                }
                catch (java.io.IOException missing) {
                    return null;
                }
            }).source;

        assertTrue(source, source.contains("case Circle circle when circle.radius() > 1 -> \"big circle\";"));
        assertTrue(source, source.contains("case Square(int side) -> \"square \" + side;"));

        try (URLClassLoader rebuilt = new URLClassLoader(new URL[] {
                compile(ToolProvider.getSystemJavaCompiler(), source, "-g").toURI().toURL() }, null)) {
            assertEquals("big circlecirclesquare 3", rebuilt.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    /** ECJ keeps the restart index on the stack and binds record components
     * directly. The classes are ECJ's output for the adjacent source. */
    @Test
    public void ecjRecordPatternSwitchIsRebuilt() throws Exception {
        final String source = ModernDecompiler.decompile(ecj("RecordSwitch"), ModernJava21Tests::ecj).source;

        assertTrue(source, source.contains("case P(int a, String b) when a > 1 -> \"big \" + b;"));
        assertTrue(source, source.contains("case Q(long x, int y, Object z) when y > 3 -> \"eq\";"));

        try (URLClassLoader rebuilt = new URLClassLoader(new URL[] {
                compile(ToolProvider.getSystemJavaCompiler(), source.replace("RecordSwitch", "Fixture"), "-g")
                    .toURI().toURL() }, null)) {
            assertEquals("big xy1q3eqr", rebuilt.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    /** Guards joined with {@code &&} and {@code ||}, and long and floating
     * point comparisons including NaN, from both compilers. */
    @Test
    public void compoundGuardsAreRebuilt() throws Exception {
        final String input = new String(ecjResource("CompoundGuards.java.txt"), StandardCharsets.UTF_8);
        final File classes = compile(ToolProvider.getSystemJavaCompiler(),
            input.replace("CompoundGuards", "Fixture"), "-g");

        assertCompoundGuards("Fixture", name -> {
            try {
                final File file = new File(classes, name + ".class");
                return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
            }
            catch (java.io.IOException failure) {
                throw new IllegalStateException(failure);
            }
        }, classes);

        final File compiled = folder.newFolder();

        for (final String suffix : new String[] { "", "$P", "$Q", "$R", "$S", "$T" })
            Files.write(new File(compiled, "CompoundGuards" + suffix + ".class").toPath(),
                ecj("CompoundGuards" + suffix));

        assertCompoundGuards("CompoundGuards", ModernJava21Tests::ecj, compiled);
    }

    private void assertCompoundGuards(final String type, final java.util.function.Function<String, byte[]> resolver,
                                      final File original) throws Exception {
        final String source = ModernDecompiler.decompile(resolver.apply(type), resolver::apply).source;

        for (final String guard : new String[] {
                "when a > 1 && b != null ->", "when p.a() < 0 || p.b() == null ->",
                "when p.a() > 0 && p.b().length() > 0 || p.b().isEmpty() ->",
                "when !(n <= 0 && !flag) && (n < 10 || !flag) ->",
                "when x > 5L && x != 7L ->", "when v < 1.0d || !(f >= 2.0f) ->",
                "when !(r.d() > 3.0d) && r.f() <= 4.0f ->" })
            assertTrue(source, source.contains(guard));

        try (URLClassLoader left = new URLClassLoader(new URL[] { original.toURI().toURL() }, null);
             URLClassLoader right = new URLClassLoader(new URL[] { compile(ToolProvider.getSystemJavaCompiler(),
                 source.replace(type, "Fixture"), "-g").toURI().toURL() }, null)) {
            assertEquals(left.loadClass(type).getMethod("run").invoke(null),
                         right.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    private static byte[] ecjResource(final String name) throws java.io.IOException {
        try (java.io.InputStream input = ModernJava21Tests.class.getResourceAsStream("/modern-ecj/" + name)) {
            final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) >= 0; ) bytes.write(buffer, 0, read);
            return bytes.toByteArray();
        }
    }

    private static byte[] ecj(final String name) {
        try (java.io.InputStream input = ModernJava21Tests.class.getResourceAsStream("/modern-ecj/" + name + ".class")) {
            if (input == null) return null;
            final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) >= 0; ) bytes.write(buffer, 0, read);
            return bytes.toByteArray();
        }
        catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private File compile(final JavaCompiler compiler, final String source, final String debug) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Fixture.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final List<String> arguments = new ArrayList<>(Arrays.asList(debug, "--release", "21", "-d", directory.getPath()));

        arguments.add(file.getPath());

        assertEquals(source, 0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        return directory;
    }

}
