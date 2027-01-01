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
import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class JavacEnumSwitchMapTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** A resolver answers null for classes it does not have. */
    private static byte[] sibling(final String name) throws IOException {
        return JavacEnumSwitchMapTests.class.getResource("/modern/samples/EnumSwitches/" + name + ".class") == null ?
            null : sample(name);
    }

    private static byte[] sample(final String name) throws IOException {
        try (InputStream input = JavacEnumSwitchMapTests.class.getResourceAsStream(
                "/modern/samples/EnumSwitches/" + name + ".class")) {
            assertNotNull(name, input);
            return ModernDecompiler.read(input);
        }
    }

    @Test
    public void reconstructsCheckedInJavac11SwitchMap() throws Exception {
        final String source = ModernDecompiler.decompile(sample("EnumSwitches"), JavacEnumSwitchMapTests::sibling).source;
        assertTrue(source, source.contains("catch (java.lang.NoSuchFieldError ignored)"));
        assertTrue(source, source.contains("EnumSwitches.Color.BLUE.ordinal()] = 1"));
        assertTrue(source, source.contains("EnumSwitches.Color.RED.ordinal()] = 2"));
        final File rebuilt = compile("EnumSwitches", source);
        try (URLClassLoader loader = loader(rebuilt)) {
            final Class<?> type = loader.loadClass("EnumSwitches");
            final Class<?> color = loader.loadClass("EnumSwitches$Color");
            final java.lang.reflect.Method describe = type.getDeclaredMethod("describe", color);
            describe.setAccessible(true);
            final Object[] constants = color.getEnumConstants();
            assertEquals("go away", describe.invoke(null, constants[0]));
            assertEquals("hi", describe.invoke(null, constants[1]));
            assertEquals("?", describe.invoke(null, constants[2]));
        }
    }

    @Test
    public void rejectsModifiedSwitchMapHandlerRatherThanDiscardingIt() throws Exception {
        final ClassNode map = read(sample("EnumSwitches$1"));
        map.methods.get(0).tryCatchBlocks.get(0).type = "java/lang/Throwable";
        try {
            ModernDecompiler.decompile(sample("EnumSwitches"),
                name -> "EnumSwitches$1".equals(name) ? bytes(map) : sample(name));
            fail("A broader catch must not be changed into NoSuchFieldError");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("javac enum switch map"));
        }
    }

    @Test
    public void multipleMapsKeepTheirIndependentValuesAndUnmappedOrdinals() throws Exception {
        final File original = compile("Fixture", "public class Fixture { " +
            "enum First { A, B { String label() { return \"special\"; } }, C; " +
            "String label() { return \"ordinary\"; } } enum Second { X, Y, Z } " +
            "static class ProcyonEnumSwitchMap1 {} }");
        final Path rootFile = new File(original, "Fixture.class").toPath();
        final ClassNode root = read(Files.readAllBytes(rootFile));
        final String holder = "Fixture$1";
        // On pre-nestmate javac, a synthetic anonymous class can also act
        // as a dummy parameter for the enum's access constructor. Preserve
        // that metadata while replacing the empty sentinel with switch maps.
        final InnerClassNode existing = root.innerClasses.stream().filter(i -> holder.equals(i.name))
            .findFirst().orElse(null);
        final int innerAccess = existing == null ? ACC_STATIC | ACC_SYNTHETIC : existing.access;
        if (existing == null) root.visitInnerClass(holder, null, null, innerAccess);
        final ClassWriter map = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        map.visit(V1_8, ACC_SUPER | ACC_SYNTHETIC, holder, null, "java/lang/Object", null);
        map.visitOuterClass("Fixture", null, null);
        map.visitInnerClass(holder, null, null, innerAccess);
        final MethodVisitor initialization = map.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
        initialization.visitCode();
        addTable(map, initialization, root, holder, "First", "A", "B", 9, -2);
        addTable(map, initialization, root, holder, "Second", "Y", "X", 17, 4);
        initialization.visitInsn(RETURN);
        initialization.visitMaxs(0, 0);
        initialization.visitEnd();
        map.visitEnd();
        Files.write(rootFile, bytes(root));
        Files.write(new File(original, holder + ".class").toPath(), map.toByteArray());
        final String source = ModernDecompiler.decompile(Files.readAllBytes(rootFile),
            name -> Files.readAllBytes(new File(original, name + ".class").toPath())).source;
        assertTrue(source, source.contains("class ProcyonEnumSwitchMap2"));
        final File rebuilt = compile("Fixture", source);
        for (final File dir : new File[] { original, rebuilt }) {
            try (URLClassLoader loader = loader(dir)) {
                final Class<?> type = loader.loadClass("Fixture");
                for (final String name : new String[] { "First", "Second" }) {
                    final Class<?> enumType = loader.loadClass("Fixture$" + name);
                    final java.lang.reflect.Method lookup = type.getMethod("lookup" + name, enumType);
                    final Object[] constants = enumType.getEnumConstants();
                    assertEquals("First".equals(name) ? 9 : 4, lookup.invoke(null, constants[0]));
                    assertEquals("First".equals(name) ? -2 : 17, lookup.invoke(null, constants[1]));
                    assertEquals(0, lookup.invoke(null, constants[2]));
                    try {
                        lookup.invoke(null, new Object[] { null });
                        fail("Null selector must still throw");
                    }
                    catch (java.lang.reflect.InvocationTargetException expected) {
                        assertTrue(expected.getCause() instanceof NullPointerException);
                    }
                }
            }
        }
    }

    @Test
    public void relocatesLocalEnumHolderWithoutChangingItsMapping() throws Exception {
        final String version = System.getProperty("java.specification.version");
        org.junit.Assume.assumeTrue(Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version) >= 16);
        final File original = folder.newFolder();
        final Path java = new File(original, "Fixture.java").toPath();
        Files.write(java, ("public class Fixture { public static int run(int n) { " +
            "enum Kind { A, B, C } return Kind.values()[n].ordinal(); } }").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "16", "-target", "16", "-g", "-d", original.getPath(), java.toString()));

        final Path rootFile = new File(original, "Fixture.class").toPath();
        final ClassNode root = read(Files.readAllBytes(rootFile));
        final String holder = "Fixture$1", local = "Fixture$1Kind", field = "$SwitchMap$Fixture$1Kind";
        root.visitInnerClass(holder, null, null, ACC_STATIC | ACC_SYNTHETIC);
        final ClassWriter map = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        map.visit(V16, ACC_SUPER | ACC_SYNTHETIC, holder, null, "java/lang/Object", null);
        map.visitOuterClass("Fixture", null, null);
        map.visitInnerClass(holder, null, null, ACC_STATIC | ACC_SYNTHETIC);
        map.visitField(ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC, field, "[I", null, null).visitEnd();
        final MethodVisitor initialize = map.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
        initialize.visitCode();
        initialize.visitMethodInsn(INVOKESTATIC, local, "values", "()[L" + local + ";", false);
        initialize.visitInsn(ARRAYLENGTH);
        initialize.visitIntInsn(NEWARRAY, T_INT);
        initialize.visitFieldInsn(PUTSTATIC, holder, field, "[I");
        addMapping(initialize, holder, field, local, "A", 9);
        addMapping(initialize, holder, field, local, "B", -2);
        initialize.visitInsn(RETURN);
        initialize.visitMaxs(0, 0);
        initialize.visitEnd();
        map.visitEnd();
        Files.write(new File(original, holder + ".class").toPath(), map.toByteArray());

        final MethodNode run = root.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        run.instructions.clear();
        run.tryCatchBlocks.clear();
        run.localVariables = null;
        run.visitFieldInsn(GETSTATIC, holder, field, "[I");
        run.visitMethodInsn(INVOKESTATIC, local, "values", "()[L" + local + ";", false);
        run.visitVarInsn(ILOAD, 0);
        run.visitInsn(AALOAD);
        run.visitMethodInsn(INVOKEVIRTUAL, local, "ordinal", "()I", false);
        run.visitInsn(IALOAD);
        run.visitInsn(IRETURN);
        run.visitMaxs(3, 1);
        Files.write(rootFile, bytes(root));
        final ModernDecompiler.ClassBytes resolver = name -> {
            final Path path = new File(original, name + ".class").toPath();
            return Files.isRegularFile(path) ? Files.readAllBytes(path) : null;
        };
        final String source = ModernDecompiler.decompile(Files.readAllBytes(rootFile), resolver).source;
        assertTrue(source, source.contains("enum Kind"));
        assertTrue(source, source.contains("final class ProcyonEnumSwitchMap"));
        assertTrue(source, source.contains("Kind.A.ordinal()] = 9"));
        final File rebuilt = folder.newFolder();
        final Path rebuiltSource = new File(rebuilt, "Fixture.java").toPath();
        Files.write(rebuiltSource, source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "16", "-target", "16", "-d", rebuilt.getPath(), rebuiltSource.toString()));
        for (final File dir : new File[] { original, rebuilt }) try (URLClassLoader loader = loader(dir)) {
            final java.lang.reflect.Method method = loader.loadClass("Fixture").getMethod("run", int.class);
            assertEquals(9, method.invoke(null, 0));
            assertEquals(-2, method.invoke(null, 1));
            assertEquals(0, method.invoke(null, 2));
        }

        // A second method could not name the relocated holder. Reject this
        // bytecode instead of silently moving a shared cache out of scope.
        final MethodVisitor outside = root.visitMethod(ACC_PUBLIC | ACC_STATIC, "outside", "()I", null, null);
        outside.visitCode();
        outside.visitFieldInsn(GETSTATIC, holder, field, "[I");
        outside.visitInsn(ARRAYLENGTH);
        outside.visitInsn(IRETURN);
        outside.visitMaxs(1, 0);
        outside.visitEnd();
        try {
            ModernDecompiler.decompile(bytes(root), resolver);
            fail("Out-of-scope use of local enum switch holder");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("out-of-scope switch field"));
        }
    }

    private static void addTable(final ClassWriter map, final MethodVisitor initialization, final ClassNode root,
                                 final String holder, final String name, final String first, final String second,
                                 final int a, final int b) {
        final String enumName = "Fixture$" + name, descriptor = "L" + enumName + ";";
        final String field = "$SwitchMap$" + enumName;
        map.visitField(ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC, field, "[I", null, null).visitEnd();
        initialization.visitMethodInsn(INVOKESTATIC, enumName, "values", "()[" + descriptor, false);
        initialization.visitInsn(ARRAYLENGTH);
        initialization.visitIntInsn(NEWARRAY, T_INT);
        initialization.visitFieldInsn(PUTSTATIC, holder, field, "[I");
        addMapping(initialization, holder, field, enumName, first, a);
        addMapping(initialization, holder, field, enumName, second, b);
        final MethodVisitor lookup = root.visitMethod(ACC_PUBLIC | ACC_STATIC, "lookup" + name,
            "(" + descriptor + ")I", null, null);
        lookup.visitCode();
        lookup.visitFieldInsn(GETSTATIC, holder, field, "[I");
        lookup.visitVarInsn(ALOAD, 0);
        lookup.visitMethodInsn(INVOKEVIRTUAL, enumName, "ordinal", "()I", false);
        lookup.visitInsn(IALOAD);
        lookup.visitInsn(IRETURN);
        lookup.visitMaxs(2, 1);
        lookup.visitEnd();
    }

    private static void addMapping(final MethodVisitor method, final String owner, final String field,
                                   final String enumName, final String constant, final int value) {
        final Label start = new Label(), end = new Label(), handler = new Label(), next = new Label();
        method.visitTryCatchBlock(start, end, handler, "java/lang/NoSuchFieldError");
        method.visitLabel(start);
        method.visitFieldInsn(GETSTATIC, owner, field, "[I");
        method.visitFieldInsn(GETSTATIC, enumName, constant, "L" + enumName + ";");
        method.visitMethodInsn(INVOKEVIRTUAL, enumName, "ordinal", "()I", false);
        method.visitLdcInsn(value);
        method.visitInsn(IASTORE);
        method.visitLabel(end);
        method.visitJumpInsn(GOTO, next);
        method.visitLabel(handler);
        method.visitVarInsn(ASTORE, 0);
        method.visitLabel(next);
    }

    private static ClassNode read(final byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] bytes(final ClassNode node) {
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private File compile(final String name, final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, name + ".java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "8", "-target", "8", "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[] { dir.toURI().toURL() }, null);
    }
}
