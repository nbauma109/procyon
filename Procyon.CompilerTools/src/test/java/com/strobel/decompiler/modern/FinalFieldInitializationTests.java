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
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;

import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class FinalFieldInitializationTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String FIXTURE =
        "public class Fixture { public static int effects; public final int x; public final long y;" +
        "public Fixture(int n) { if (n<0) throw new IllegalArgumentException(); " +
        "if(n==0) this.x=10; else this.x=n; this.y=2L*x; effects+=x; } " +
        "public Fixture() { this(3); effects++; } " +
        "public Fixture(long n) { this.x=(int)n; this.y=n; effects+=this.x; } }";

    @Test
    public void preservesFinalModifiersAndConstructorPaths() throws Exception {
        final File original = compile(FIXTURE);
        final String source = decompile(original);
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (final String name : new String[]{"x", "y"})
                assertTrue(Modifier.isFinal(right.getField(name).getModifiers()));
            for (final int n : new int[]{-1, 0, 7})
                assertEquals(outcome(left, new Class<?>[]{int.class}, n),
                             outcome(right, new Class<?>[]{int.class}, n));
            assertEquals(outcome(left, new Class<?>[0]), outcome(right, new Class<?>[0]));
            assertEquals(outcome(left, new Class<?>[]{long.class}, 19L),
                         outcome(right, new Class<?>[]{long.class}, 19L));
        }
    }

    @Test
    public void preservesDefaultValueReadThroughAliasedReceiver() throws Exception {
        final File original = compile("public class Fixture { public final int x; public static int effects; " +
            "public Fixture() { effects=((Fixture)this).x; x=8; } }");
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            left.getConstructor().newInstance();
            right.getConstructor().newInstance();
            assertEquals(0, right.getField("effects").get(null));
            assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
        }
    }

    @Test
    public void rejectsMissingAssignmentOnOneNormalPath() throws Exception {
        final ClassNode node = read(compile(FIXTURE));
        final MethodNode method = node.methods.stream().filter(m -> "(I)V".equals(m.desc)).findFirst().get();
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == PUTFIELD && "x".equals(((FieldInsnNode) instruction).name)) {
                method.instructions.set(instruction, new InsnNode(POP2));
                break;
            }
        }
        reject(node, "missing assignment");
    }

    @Test
    public void rejectsFinalWriteToAnotherReceiver() throws Exception {
        final ClassNode node = read(compile("public class Fixture { public final int x; " +
            "public Fixture(Fixture other) { x=1; } }"));
        final MethodNode method = node.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().get();
        boolean delegated = false;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == INVOKESPECIAL) delegated = true;
            if (delegated && instruction.getOpcode() == ALOAD) {
                ((VarInsnNode) instruction).var = 1;
                break;
            }
        }
        reject(node, "final instance field write");
    }

    @Test
    public void rejectsRepeatedAssignmentAndDelegationCycles() throws Exception {
        final ClassNode node = read(compile("public class Fixture { public final int x; " +
            "public Fixture() { x=1; } public Fixture(int n) { this(); } }"));
        final MethodNode method = node.methods.stream().filter(m -> "()V".equals(m.desc)).findFirst().get();
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == PUTFIELD) {
                final InsnList extra = new InsnList();
                extra.add(new VarInsnNode(ALOAD, 0));
                extra.add(new InsnNode(ICONST_2));
                extra.add(new FieldInsnNode(PUTFIELD, "Fixture", "x", "I"));
                method.instructions.insert(instruction, extra);
                break;
            }
        }
        reject(node, "repeated assignment");

        final ClassNode cycle = read(compile("public class Fixture { public final int x; " +
            "public Fixture() { x=1; } public Fixture(int n) { this(); } }"));
        final MethodNode first = cycle.methods.stream().filter(m -> "()V".equals(m.desc)).findFirst().get();
        first.instructions.clear();
        first.instructions.add(new VarInsnNode(ALOAD, 0));
        first.instructions.add(new InsnNode(ICONST_1));
        first.instructions.add(new MethodInsnNode(INVOKESPECIAL, "Fixture", "<init>", "(I)V", false));
        first.instructions.add(new InsnNode(RETURN));
        first.localVariables.clear();
        reject(cycle, "invalid constructor delegation");
    }

    private static String outcome(final Class<?> type, final Class<?>[] params, final Object... args) throws Exception {
        try {
            final Object value = type.getConstructor(params).newInstance(args);
            return type.getField("x").get(value) + ":" + type.getField("y").get(value) + ":" +
                type.getField("effects").get(null);
        }
        catch (InvocationTargetException e) {
            return e.getCause().getClass().getName();
        }
    }

    private static ClassNode read(final File dir) throws Exception {
        final ClassNode node = new ClassNode();
        new ClassReader(Files.readAllBytes(new File(dir, "Fixture.class").toPath())).accept(node, 0);
        return node;
    }

    private static void reject(final ClassNode node, final String message) throws Exception {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("Accepted unsupported final field initialization");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static String decompile(final File dir) throws Exception {
        return ModernDecompiler.decompile(Files.readAllBytes(new File(dir, "Fixture.class").toPath()), name -> null).source;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
