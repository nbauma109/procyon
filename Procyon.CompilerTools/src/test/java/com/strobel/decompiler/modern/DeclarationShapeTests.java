/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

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

/** Method and parameter annotations are written back, bridges which javac
 * generates again are left to it, and generic storage keeps compiling. */
public class DeclarationShapeTests {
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
