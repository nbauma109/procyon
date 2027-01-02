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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Concatenations and enum and string switches read as source, not as their
 * lowering, and still behave as the original. The ECJ classes are its output
 * for the adjacent source; javac compiles that source here. */
public class SourceShapeTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void rebuildsJavacConcatenationsAndSwitches() throws Exception {
        final File classes = compile(new String(resource("Concatenation.java.txt"), StandardCharsets.UTF_8));

        assertSourceShape(name -> {
            try {
                final File file = new File(classes, name + ".class");
                return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
            }
            catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        }, classes);
    }

    @Test
    public void rebuildsEcjConcatenationsAndSwitches() throws Exception {
        final File classes = folder.newFolder();

        for (final String name : new String[] { "Concatenation", "Concatenation$Color", "Concatenation$Noisy" })
            Files.write(new File(classes, name + ".class").toPath(), resource(name + ".class"));

        assertSourceShape(name -> {
            try {
                return resource(name + ".class");
            }
            catch (IOException | AssertionError missing) {
                return null;
            }
        }, classes);
    }

    private interface Classes {
        byte[] read(String name);
    }

    private void assertSourceShape(final Classes resolver, final File original) throws Exception {
        final String source = ModernDecompiler.decompile(resolver.read("Concatenation"), resolver::read).source;

        assertTrue(source, source.contains("String leading = String.valueOf(first) + mark(\"m\") + second;"));
        assertTrue(source, source.contains("return leading + String.valueOf(chars) + text"));
        // Only the two conversions above change meaning without valueOf.
        assertEquals(source, 3, source.split("String\\.valueOf", -1).length);
        for (final String label : new String[] { "case RED:", "case GREEN:", "case \"Aa\":", "case \"BB\":" })
            assertTrue(source, source.contains(label));
        for (final String lowering : new String[] { "StringBuilder()", "ordinal()", "hashCode()", "$SWITCH_TABLE$" })
            assertFalse(source, source.replace("new StringBuilder();", "").contains(lowering));

        try (URLClassLoader left = loader(original); URLClassLoader right = loader(compile(source))) {
            assertEquals(run(left), run(right));
        }
    }

    private static Object run(final ClassLoader loader) throws Exception {
        return loader.loadClass("Concatenation").getMethod("run").invoke(null);
    }

    private static URLClassLoader loader(final File directory) throws IOException {
        return new URLClassLoader(new URL[] { directory.toURI().toURL() }, null);
    }

    private File compile(final String source) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Concatenation.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-XDstringConcat=inline", "-d", directory.getPath(), file.getPath()));
        return directory;
    }

    private static byte[] resource(final String name) throws IOException {
        try (InputStream input = SourceShapeTests.class.getResourceAsStream("/modern-ecj/" + name)) {
            assertNotNull(name, input);
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) >= 0; ) bytes.write(buffer, 0, read);
            return bytes.toByteArray();
        }
    }
}
