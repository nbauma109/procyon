/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** Method and parameter annotations are written back, bridges which javac
 * generates again are left to it, and generic storage keeps compiling. */
public class DeclarationShapeTests implements Opcodes {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String SOURCE =
        "import java.lang.annotation.*;\n" +
        "public class Annotated extends Annotated_Base<String> implements Comparable<Annotated> {\n" +
        "    @Deprecated public static int old() { return 1; }\n" +
        "    @SafeVarargs public static <T> int count(T... values) { return values.length; }\n" +
        "    public static int marked(@Annotated_Marker(\"first\") int first, int second) { return first + second; }\n" +
        "    @Annotated_Marker(value = \"m\") public Annotated() { }\n" +
        "    public int compareTo(Annotated other) { return 0; }\n" +
        "    @Override public String describe(String value) { return value; }\n" +
        "    @Override public Annotated self() { return this; }\n" +
        "    @Override protected void accept(String value) { }\n" +
        "    @Override protected Annotated clone() { return this; }\n" +
        "}\n" +
        "class Annotated_Base<T> {\n" +
        "    public T describe(T value) { return null; }\n" +
        "    public Object self() { return null; }\n" +
        "    protected void accept(T value) { }\n" +
        "}\n" +
        "@Retention(RetentionPolicy.RUNTIME) @interface Annotated_Marker { String value(); }\n";

    @Test
    public void keepsMethodAnnotationsAndRegeneratesBridges() throws Exception {
        final File original = compile("Annotated", SOURCE);
        final String decompiled = ModernDecompiler.decompile(
            Files.readAllBytes(new File(original, "Annotated.class").toPath()), name -> read(original, name)).source;
        final File copy = folder.newFolder();

        // The supertypes are not part of the unit, so they come from the original.
        compile(copy, "Annotated", decompiled, original);
        Files.copy(new File(original, "Annotated_Base.class").toPath(), new File(copy, "Annotated_Base.class").toPath());
        Files.copy(new File(original, "Annotated_Marker.class").toPath(), new File(copy, "Annotated_Marker.class").toPath());

        assertEquals(decompiled, members(original), members(copy));
    }

    @Test
    public void keepsClassAnnotations() throws Exception {
        final File original = compile("Labelled", "import java.lang.annotation.*;\n" +
            "@Deprecated @Labelled_Tag(\"t\") public class Labelled {\n" +
            "    @Deprecated static class Nested { }\n" +
            "}\n" +
            "@Retention(RetentionPolicy.RUNTIME) @interface Labelled_Tag { String value(); }\n");
        final String decompiled = ModernDecompiler.decompile(
            Files.readAllBytes(new File(original, "Labelled.class").toPath()), name -> read(original, name)).source;
        final File copy = folder.newFolder();
        compile(copy, "Labelled", decompiled, original);
        Files.copy(new File(original, "Labelled_Tag.class").toPath(), new File(copy, "Labelled_Tag.class").toPath());

        for (final String name : Arrays.asList("Labelled", "Labelled$Nested"))
            assertEquals(decompiled, annotations(original, name), annotations(copy, name));
    }

    private static String annotations(final File directory, final String name) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return Arrays.toString(loader.loadClass(name).getDeclaredAnnotations());
        }
    }

    private static final String STORAGE =
        "import java.lang.reflect.Array;\n" +
        "import java.util.Arrays;\n" +
        "import java.util.ArrayList;\n" +
        "public class Storage<T> {\n" +
        "    static <E> ArrayList<E> listed(E[] values) { return new ArrayList<E>(Arrays.asList(values)); }\n" +
        "    static ArrayList<Object> listed(int size) { return new ArrayList<Object>(size); }\n" +
        "    static String joined(String[] values) { ArrayList<String> list = listed(values); return list.toString(); }\n" +
        "    private T[] items;\n" +
        "    private T last;\n" +
        "    @SuppressWarnings(\"unchecked\") public Storage(Class<T> type, int size) {\n" +
        "        items = (T[]) Array.newInstance(type, size);\n" +
        "    }\n" +
        "    public Storage(T[] source) {\n" +
        "        items = Arrays.copyOf(source, source.length, (Class<? extends T[]>) source.getClass());\n" +
        "    }\n" +
        "    public void set(T value) { last = value; items[0] = value; }\n" +
        "    public <E> Storage(E first, E second) { super(); }\n" +
        "    @SuppressWarnings(\"unchecked\") static <X extends Throwable> void raise(Throwable t) throws X { throw (X) t; }\n" +
        "    static String raised() {\n" +
        "        try { Storage.<Exception>raise(new Exception(\"c\")); return \"\"; }\n" +
        "        catch (Exception e) { return e.getMessage(); }\n" +
        "    }\n" +
        "    private String shown(T value) { return String.valueOf(value); }\n" +
        "    @SuppressWarnings(\"unchecked\") public String show(Object value) { return shown((T) value); }\n" +
        "    public static String run() {\n" +
        "        Storage<String> first = new Storage<String>(String.class, 2);\n" +
        "        first.set(\"a\");\n" +
        "        Storage<String> second = new Storage<String>(first.items);\n" +
        "        return Arrays.toString(second.items) + first.last + second.items.getClass().getSimpleName() + joined(second.items) + second.show(\"b\") + raised() + new Storage<String>(1, 2).show(\"d\");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void castsValuesStoredAsATypeVariable() throws Exception {
        final File original = compile("Storage", STORAGE);
        final String decompiled = ModernDecompiler.decompile(
            Files.readAllBytes(new File(original, "Storage.class").toPath()), name -> read(original, name)).source;

        assertEquals(decompiled, run(original), run(compile("Storage", decompiled)));
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("Storage").getMethod("run").invoke(null);
        }
    }

    /** Some compilers record the constructor access tag as a member of its class. */
    @Test
    public void skipsAnAccessSentinelRecordedAsAMember() throws Exception {
        final File original = folder.newFolder();
        final File source = new File(folder.newFolder(), "Sentinel.java");
        Files.write(source.toPath(), ("public class Sentinel {\n" +
            "    private Sentinel() { }\n" +
            "    public static class Maker { public static Object make() { return new Sentinel(); } }\n" +
            "}\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "8", "-target", "8", "-d", original.getPath(), source.getPath()));

        final String decompiled = ModernDecompiler.decompile(recordAsMember(original, "Sentinel"), name -> {
            final byte[] bytes = read(original, name);
            return bytes == null ? null : recordAsMember(bytes, "Sentinel");
        }).source;

        compile("Sentinel", decompiled);
    }

    /** The private calls and fields an inner class reaches through a bridge are written directly. */
    @Test
    public void writesWhatAnAccessBridgeForwardsTo() throws Exception {
        final File original = folder.newFolder();
        final File source = new File(folder.newFolder(), "Bridged.java");
        Files.write(source.toPath(), ("public class Bridged {\n" +
            "    private int count = 2;\n" +
            "    private static String tag(int n, long m) { return \"t\" + n + m; }\n" +
            "    private String named(String s) { return s + count; }\n" +
            "    public String run() {\n" +
            "        return new Object() { public String toString() { return tag(count, 3L) + named(\"x\"); } }.toString();\n" +
            "    }\n" +
            "}\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-source", "8", "-target", "8", "-d", original.getPath(), source.getPath()));

        final String decompiled = ModernDecompiler.decompile(read(original, "Bridged"), name -> read(original, name)).source;

        assertFalse(decompiled, decompiled.contains("access$"));
        assertEquals(decompiled, call(original, "Bridged"), call(compile("Bridged", decompiled), "Bridged"));
    }

    /** A concatenation which a build tool moved into a method is written as {@code +} again. */
    @Test
    public void writesADesugaredConcatenationAsPlus() throws Exception {
        final File original = compile("Joined", "public class Joined {\n" +
            "    public String run() { return join(\"a\", 'b'); }\n" +
            "    static String join(String first, char second) { return first; }\n" +
            "}\n");
        final ClassNode node = new ClassNode();
        new ClassReader(read(original, "Joined")).accept(node, ClassReader.SKIP_DEBUG);
        final String descriptor = "(Ljava/lang/String;C)Ljava/lang/String;";
        final MethodNode helper = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "stringConcat$0",
            descriptor, null, null);
        helper.visitTypeInsn(NEW, "java/lang/StringBuilder");
        helper.visitInsn(DUP);
        helper.visitMethodInsn(INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        helper.visitLdcInsn("<");
        append(helper, "Ljava/lang/String;");
        helper.visitVarInsn(ALOAD, 0);
        append(helper, "Ljava/lang/String;");
        helper.visitVarInsn(ILOAD, 1);
        append(helper, "C");
        helper.visitMethodInsn(INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        helper.visitInsn(ARETURN);
        helper.visitMaxs(3, 2);
        for (final MethodNode method : node.methods)
            for (final AbstractInsnNode instruction : method.instructions)
                if (instruction instanceof MethodInsnNode && "join".equals(((MethodInsnNode) instruction).name))
                    ((MethodInsnNode) instruction).name = "stringConcat$0";
        node.methods.add(helper);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);

        final String decompiled = ModernDecompiler.decompile(writer.toByteArray(), name -> null).source;

        assertFalse(decompiled, decompiled.contains("stringConcat"));
        assertEquals(decompiled, "<ab", call(compile("Joined", decompiled), "Joined"));
    }

    /** A body which only returns leaves the continuation to its catches. */
    @Test
    public void keepsCatchesWhichContinueAfterAReturningBody() throws Exception {
        final File original = compile("Caught",
            "public class Caught {\n" +
            "    static String parsed(String s) {\n" +
            "        try { return \"n\" + Integer.parseInt(s); }\n" +
            "        catch (NumberFormatException e) { }\n" +
            "        catch (IllegalStateException e) { }\n" +
            "        return \"none\";\n" +
            "    }\n" +
            "    static String guarded(String s) {\n" +
            "        try { if (!s.isEmpty()) { return s; } }\n" +
            "        catch (RuntimeException e) { s = \"null\"; }\n" +
            "        try { return s + Integer.parseInt(s); }\n" +
            "        catch (NumberFormatException e) { return \"bad\" + s; }\n" +
            "    }\n" +
            "    public String run() {\n" +
            "        return parsed(\"1\") + parsed(\"x\") + guarded(\"a\") + guarded(\"\") + guarded(null);\n" +
            "    }\n" +
            "}\n");

        final String decompiled = ModernDecompiler.decompile(read(original, "Caught"), name -> read(original, name)).source;

        assertEquals(decompiled, call(original, "Caught"), call(compile("Caught", decompiled), "Caught"));
    }

    private static void append(final MethodNode method, final String type) {
        method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
            "(" + type + ")Ljava/lang/StringBuilder;", false);
    }

    private static Object call(final File directory, final String name) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            final Class<?> type = loader.loadClass(name);
            return type.getMethod("run").invoke(type.getConstructor().newInstance());
        }
    }

    private static byte[] recordAsMember(final File directory, final String name) {
        return recordAsMember(read(directory, name), name);
    }

    private static byte[] recordAsMember(final byte[] bytes, final String outer) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);

        for (final InnerClassNode entry : node.innerClasses) {
            if ((outer + "$1").equals(entry.name)) {
                entry.outerName = outer;
            }
        }

        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static List<String> members(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            final Class<?> type = loader.loadClass("Annotated");
            final List<String> members = new ArrayList<>();

            for (final Method method : type.getDeclaredMethods())
                members.add(method + " " + Arrays.toString(method.getDeclaredAnnotations()) +
                    Arrays.deepToString(method.getParameterAnnotations()));
            members.add(Arrays.toString(type.getDeclaredConstructors()[0].getDeclaredAnnotations()));
            Collections.sort(members);
            return members;
        }
    }

    private static byte[] read(final File directory, final String name) {
        try {
            final File file = new File(directory, name + ".class");
            return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
        }
        catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private File compile(final String name, final String source) throws IOException {
        final File directory = folder.newFolder();
        compile(directory, name, source, directory);
        return directory;
    }

    private void compile(final File output, final String name, final String source, final File classPath)
            throws IOException {
        final File file = new File(folder.newFolder(), name + ".java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-cp", classPath.getPath(), "-d", output.getPath(), file.getPath()));
    }
}
