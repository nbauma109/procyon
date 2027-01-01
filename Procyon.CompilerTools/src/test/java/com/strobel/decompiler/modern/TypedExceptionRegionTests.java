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
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

import static org.junit.Assert.*;

public class TypedExceptionRegionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void nestedSequentialAndSiblingCatchesPreserveBehavior() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "static int fail(int n) { effects++; if(n == 1) throw new IllegalArgumentException(\"one\"); " +
            "if(n == 2) throw new IllegalStateException(\"two\"); return 100/n; } " +
            "public static int nested(int n) { effects=0; int a=5; try { effects+=10; " +
            "try { a=fail(n); } catch(ArithmeticException e){effects+=20; a=-1;} effects+=30; " +
            "if(n==3) throw new IllegalStateException(\"three\"); } " +
            "catch(IllegalStateException e){effects+=40; a=-2;} return a+effects; } " +
            "public static int sequential(int n) { effects=0; int a=5; " +
            "try {a=fail(n);}catch(ArithmeticException e){effects+=20; a=-1;} " +
            "try{a+=fail(n+1);}catch(IllegalArgumentException e){effects+=40; a=-2;} return a+effects;} " +
            "public static int multiple(int n){effects=0; int a;try{a=fail(n);}" +
            "catch(IllegalArgumentException e){effects+=2;a=-1;}" +
            "catch(RuntimeException e){effects+=3;a=-2;}return a+effects;} " +
            "public static int rethrow(int n){effects=0; try{try{effects=fail(n);}" +
            "catch(IllegalArgumentException e){effects+=20; throw new IllegalStateException(\"wrapped\");}}" +
            "catch(IllegalStateException e){effects+=40;}return effects;} " +
            "public static int returned(int n){effects=0; try{try{return fail(n);}" +
            "catch(ArithmeticException e){return -1;}}catch(IllegalStateException e){return -2;}} " +
            "public static int returnedMultiple(int n){effects=0; try{return fail(n);}" +
            "catch(IllegalArgumentException e){return -1;}catch(RuntimeException e){return -2;}} }");
        final String source = ModernDecompiler.decompile(bytes(original), name -> null).source;
        assertTrue(source, source.contains("} catch (java.lang.IllegalArgumentException"));
        assertTrue(source, source.contains("} catch (java.lang.RuntimeException"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (final String method : new String[]{"nested", "sequential", "multiple", "rethrow", "returned", "returnedMultiple"})
                for (final int n : new int[]{-3, -1, 0, 1, 2, 3, 5}) {
                    assertEquals(method + " " + n, outcome(left, method, n), outcome(right, method, n));
                    assertEquals(method + " effects " + n, left.getField("effects").get(null), right.getField("effects").get(null));
                }
        }
    }

    @Test
    public void refusesToReverseExceptionTablePriority() throws Exception {
        final ClassNode node = nestedFixture();
        final MethodNode method = run(node);
        // The JVM now gives the enclosing RuntimeException handler priority
        // over the otherwise matching inner ArithmeticException handler.
        Collections.swap(method.tryCatchBlocks, 0, 1);
        assertRejected(node);
    }

    @Test
    public void refusesToExpandEnclosingProtectionAcrossInnerHandler() throws Exception {
        final ClassNode node = nestedFixture();
        final MethodNode method = run(node);
        final TryCatchBlockNode inner = method.tryCatchBlocks.get(0), outer = method.tryCatchBlocks.get(1);
        // The inner handler now runs outside the outer protected range.
        outer.end = inner.handler;
        assertRejected(node);
    }

    private ClassNode nestedFixture() throws Exception {
        final File original = compile("public class Fixture { public static int effects; " +
            "public static int run(int n) { effects=0; try { effects++; " +
            "try { effects+=100/n; } catch(ArithmeticException e) { effects+=20; throw new IllegalArgumentException(); } " +
            "effects+=30; } catch(RuntimeException e) { effects+=40; } return effects; } }");
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(original)).accept(node, 0);
        return node;
    }

    private static MethodNode run(final ClassNode node) {
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        assertEquals(2, method.tryCatchBlocks.size());
        return method;
    }

    private static void assertRejected(final ClassNode node) throws Exception {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> null);
            fail("A contraction that changes exception interception must fail explicitly");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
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

    private static byte[] bytes(final File dir) throws Exception {
        return Files.readAllBytes(new File(dir, "Fixture.class").toPath());
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
