/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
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

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Classes compiled by JDK 8 itself, which later compilers cannot reproduce. */
public class LegacyResourceShapeTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void rebuildsJdk8TryWithResources() throws Exception {
        final String source = ModernDecompiler.decompile(resource("LegacyTwr.class"),
            name -> resource(name + ".class")).source;
        assertTrue(source, source.contains("try ("));
        assertFalse(source, source.contains("addSuppressed"));
        final File dir = folder.newFolder();
        final File java = new File(dir, "LegacyTwr.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "8", "-target", "8", "-d", dir.getPath(), java.getPath()));
        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toURI().toURL()}, null)) {
            // Resources close in reverse order, and close failures are
            // suppressed only beneath a body failure.
            final Object result = loader.loadClass("LegacyTwr").getMethod("run").invoke(null);
            assertEquals("0close a0close b0body0babababa", result);
        }
    }

    /** The rewritten method keeps its debug names, and javac 8 passes the
     * supplier's result on without the cast later compilers add. */
    @Test
    public void keepsDebugNamesAndUncastGenericArguments() throws Exception {
        final String source = ModernDecompiler.decompile(resource("LegacyNamed.class"),
            name -> resource(name + ".class")).source;
        assertTrue(source, source.contains("try (StringReader reader = new StringReader(text)) {"));
        assertTrue(source, source.contains("Supplier<String> supplier = () -> text + \"!\";"));
        assertTrue(source, source.contains("return upper.apply(supplier.get());"));
        final File dir = folder.newFolder();
        final File java = new File(dir, "LegacyNamed.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "8", "-target", "8", "-d", dir.getPath(), java.getPath()));
        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toURI().toURL()}, null)) {
            assertEquals("97B!", loader.loadClass("LegacyNamed").getMethod("run").invoke(null));
        }
    }

    private static byte[] resource(final String name) {
        try (InputStream input = LegacyResourceShapeTests.class.getResourceAsStream("/modern-javac8/" + name)) {
            if (input == null) return null;
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) >= 0; ) output.write(buffer, 0, read);
            return output.toByteArray();
        }
        catch (final IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
