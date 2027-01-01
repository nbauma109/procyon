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
import org.objectweb.asm.ClassReader;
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

public class AllocationExpressionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String FIXTURE =
        "public class Fixture { public static int effects; " +
        "public static class Resource implements AutoCloseable { " +
        "final String name; final boolean fail; Resource(String n, boolean f) { name=n; fail=f; effects++; } " +
        "public void close() { effects+=10; if(fail) throw new IllegalStateException(\"close \"+name); } } " +
        "public static int run(int n) { effects=0; try(Resource r=new Resource(\"x\",n==1)) { " +
        "effects+=100; if(n==2)throw new IllegalArgumentException(\"body \"+r.name); return effects; } } }";

    private static final String ORDER =
        "public class Fixture { public static int effects; " +
        "public static class Init { static { effects=effects*10+1; } Init(String s) { effects=effects*10+3; } } " +
        "static String arg() { effects=effects*10+2; return \"arg\"; } " +
        "public static int order() { effects=0; new Init(\"prefix \"+arg()); return effects; } " +
        "public static class Box { final int value; Box(int v) { value=v; } } " +
        "public static int conditional(int n) { return new Box(n==0?1:2).value; } }";

    @Test
    public void preservesConditionalResourceArgumentsAndFailingBody() throws Exception {
        final String version = System.getProperty("java.specification.version");
        org.junit.Assume.assumeTrue("canonical javac resource lowering requires JDK 11+",
            Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version) >= 11);
        final File original = compile(FIXTURE);
        final String source = ModernDecompiler.decompile(bytes(original, "Fixture"), name -> bytes(original, name)).source;
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> old = a.loadClass("Fixture"), result = b.loadClass("Fixture");
            for (int n = 0; n < 4; n++)
                assertEquals(source, outcome(old, n), outcome(result, n));
        }
    }

    @Test
    public void preservesAllocationBeforeArgumentEvaluation() throws Exception {
        final File original = compile(ORDER);
        final String source = ModernDecompiler.decompile(bytes(original, "Fixture"), name -> bytes(original, name)).source;
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> old = a.loadClass("Fixture"), result = b.loadClass("Fixture");
            assertEquals(123, old.getMethod("order").invoke(null));
            assertEquals(123, result.getMethod("order").invoke(null));
            for (int n : new int[]{0, 1, -3})
                assertEquals(old.getMethod("conditional", int.class).invoke(null, n),
                    result.getMethod("conditional", int.class).invoke(null, n));
        }
    }

    @Test
    public void rejectsDiamondWithAnExtraEntryOrExceptionBoundary() throws Exception {
        final File original = compile("public class Fixture { public Fixture(int n) {} " +
            "public static Fixture make(int n) { return new Fixture(n==0?1:2); } }");
        final ClassNode clazz = new ClassNode();
        new ClassReader(bytes(original, "Fixture")).accept(clazz, 0);
        final MethodNode method = clazz.methods.stream().filter(m -> "make".equals(m.name)).findFirst().get();
        final java.util.List<AllocationExpression> allocations =
            AllocationExpression.recognize(method, new BlockBuilder(method));
        assertEquals(1, allocations.size());
        assertEquals(1, allocations.get(0).diamonds.size());
        final BlockBuilder graph = new BlockBuilder(method);
        final int index = allocations.get(0).diamonds.keySet().iterator().next();
        final JumpInsnNode branch = (JumpInsnNode) graph.code.get(index);
        final JumpInsnNode join = (JumpInsnNode) graph.code.get(index + 2);
        // An extra incoming branch invalidates the private diamond even if
        // the additional block would later be rejected by the verifier.
        final JumpInsnNode extra = new JumpInsnNode(GOTO, join.label);
        method.instructions.add(extra);
        assertTrue(AllocationExpression.recognize(method, new BlockBuilder(method)).isEmpty());
        method.instructions.remove(extra);
        method.tryCatchBlocks.add(new TryCatchBlockNode(branch.label, join.label, join.label, "java/lang/Throwable"));
        assertTrue(AllocationExpression.recognize(method, new BlockBuilder(method)).isEmpty());
    }

    @Test
    public void refusesToMoveAnObjectStringConversionBeforeAnotherArgument() throws Exception {
        final org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
            org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final org.objectweb.asm.MethodVisitor ctor = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        final org.objectweb.asm.MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, "make",
            "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/IllegalArgumentException;", null, null);
        method.visitCode();
        method.visitTypeInsn(NEW, "java/lang/IllegalArgumentException");
        method.visitInsn(DUP);
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ALOAD, 1);
        method.visitInvokeDynamicInsn("makeConcat", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/String;",
            new org.objectweb.asm.Handle(H_INVOKESTATIC, "java/lang/invoke/StringConcatFactory", "makeConcat",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;)" +
                "Ljava/lang/invoke/CallSite;", false));
        method.visitMethodInsn(INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>", "(Ljava/lang/String;)V", false);
        method.visitInsn(ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("Potentially effectful conversions must not move inside the allocation");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("effectful concatenation inside allocation"));
        }
    }

    private static String outcome(final Class<?> type, final int n) throws Exception {
        String result;
        try {
            result = String.valueOf(type.getMethod("run", int.class).invoke(null, n));
        }
        catch (InvocationTargetException e) {
            result = e.getCause().getClass().getName() + ":" + e.getCause().getMessage();
        }
        return result + ":" + type.getField("effects").get(null);
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static byte[] bytes(final File dir, final String name) throws java.io.IOException {
        final File path = new File(dir, name + ".class");
        return path.isFile() ? Files.readAllBytes(path.toPath()) : null;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
