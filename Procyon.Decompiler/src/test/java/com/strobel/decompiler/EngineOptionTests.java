/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler;

import com.beust.jcommander.JCommander;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

import static org.junit.Assert.*;

public class EngineOptionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void defaultCliReadsClassFileAndJar() throws Exception {
        final File input = folder.newFolder();
        final File java = new File(input, "Example.java");
        Files.write(java.toPath(), "public class Example { public static int twice(int n) { return n * 2; } }".getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", input.getPath(), java.getPath()));
        final File classFile = new File(input, "Example.class");
        final File jar = new File(input, "example.jar");
        try (JarOutputStream archive = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            archive.putNextEntry(new JarEntry("Example.class"));
            archive.write(Files.readAllBytes(classFile.toPath()));
        }
        final File classOutput = folder.newFolder(), jarOutput = folder.newFolder();
        DecompilerDriver.main("--suppress-banner", "-o", classOutput.getPath(), classFile.getPath());
        DecompilerDriver.main("--suppress-banner", "-o", jarOutput.getPath(), "-jar", jar.getPath());
        final String result = new String(Files.readAllBytes(new File(classOutput, "Example.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(result, result.contains("return (p0 * 2);"));
        assertArrayEquals(Files.readAllBytes(new File(classOutput, "Example.java").toPath()),
                          Files.readAllBytes(new File(jarOutput, "Example.java").toPath()));
    }

    @Test
    public void jarWritesMemberTypesOnlyWithinTheirOwner() throws Exception {
        final File input = folder.newFolder();
        final File java = new File(input, "Example.java");
        Files.write(java.toPath(), ("public class Example { static class Member { static int value() { return 3; } } " +
            "public static int run() { return Member.value(); } }").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", input.getPath(), java.getPath()));
        final File jar = new File(input, "example.jar");
        // Deliberately put the member before the owner in ZIP order.
        try (JarOutputStream archive = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            for (final String entry : new String[] { "Example$Member.class", "Example.class" }) {
                archive.putNextEntry(new JarEntry(entry));
                archive.write(Files.readAllBytes(new File(input, entry).toPath()));
                archive.closeEntry();
            }
        }
        final File output = folder.newFolder();
        DecompilerDriver.main("--suppress-banner", "-o", output.getPath(), "-jar", jar.getPath());
        assertFalse(new File(output, "Example$Member.java").exists());
        final File source = new File(output, "Example.java");
        assertTrue(source.isFile());
        final File rebuilt = folder.newFolder();
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", rebuilt.getPath(), source.getPath()));
        assertTrue(new File(rebuilt, "Example$Member.class").isFile());
    }

    @Test
    public void defaultDoesNotSelectLegacy() {
        final CommandLineOptions options = new CommandLineOptions();
        JCommander.newBuilder().addObject(options).build().parse("Sample.class");
        assertFalse(options.getLegacyEngine());
    }

    @Test
    public void bothLegacySpellingsSelectClassicAnalysis() {
        for (final String option : new String[] { "-leg", "--legacy" }) {
            final CommandLineOptions options = new CommandLineOptions();
            JCommander.newBuilder().addObject(options).build().parse(option, "Sample.class");
            assertTrue(options.getLegacyEngine());
        }
    }
}
