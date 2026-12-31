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
