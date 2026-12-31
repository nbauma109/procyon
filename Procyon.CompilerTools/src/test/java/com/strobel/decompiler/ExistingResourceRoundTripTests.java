package com.strobel.decompiler;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/** Recompiles decompiled {@code try (variable)} statements and compares their behavior with the original. */
public class ExistingResourceRoundTripTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void existingVariablesAsResources() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_9")));

        final File fixture = new File(getClass().getResource("/matrix/correctness/ExistingResources.java.txt").toURI());
        final String source = new String(Files.readAllBytes(fixture.toPath()), StandardCharsets.UTF_8);

        for (final String debug : new String[] { "-g", "-g:none" }) {
            final File original = compile(compiler, source, debug);
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, "ExistingResources.class").getAbsolutePath(), output, DecompilerSettings.legacyDefaults());

            final String decompiled = output.toString();

            assertEquals(decompiled, run(original), run(compile(compiler, decompiled, debug)));
        }
    }

    private File compile(final JavaCompiler compiler, final String source, final String debug) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "ExistingResources.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        assertEquals(source, 0, compiler.run(null, null, null, debug, "--release", "9", "-d", directory.getPath(), file.getPath()));
        return directory;
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("ExistingResources").getMethod("run").invoke(null);
        }
    }
}
