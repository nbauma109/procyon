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
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/** Anonymous subclasses, with superclass arguments and captured variables. */
public class AnonymousSubclassTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String SOURCE =
        "public class Subclasses {\n" +
        "    static abstract class Base {\n" +
        "        protected final String name;\n" +
        "        Base() { name = \"base\"; }\n" +
        "        Base(String name, int twice) { this.name = name + twice; }\n" +
        "        static String stars(String value) { return '*' + value; }\n" +
        "        String shout() { return name.toUpperCase(); }\n" +
        "        abstract String run();\n" +
        "    }\n" +
        "    private int hits = 7;\n" +
        "    static String plain() {\n" +
        "        return new Base() { String run() { return shout(); } }.run();\n" +
        "    }\n" +
        "    static String forwarded(final String name, final String message) {\n" +
        "        Base base = new Base(name, 2) {\n" +
        "            String run() { return stars(message) + this.name; }\n" +
        "        };\n" +
        "        return base.run() + base.shout();\n" +
        "    }\n" +
        "    String enclosed(final String suffix) {\n" +
        "        return new Base(suffix, hits) { String run() { return name + hits + suffix; } }.run();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return plain() + forwarded(\"a\", \"m\") + new Subclasses().enclosed(\"z\");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void rebuildsAnonymousSubclasses() throws Exception {
        final File original = compile(SOURCE);
        final String decompiled = ModernDecompiler.decompile(
            Files.readAllBytes(new File(original, "Subclasses.class").toPath()), name -> read(original, name)).source;

        assertEquals(decompiled, run(original), run(compile(decompiled)));
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("Subclasses").getMethod("run").invoke(null);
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

    private File compile(final String source) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(folder.newFolder(), "Subclasses.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-d", directory.getPath(), file.getPath()));
        return directory;
    }
}
