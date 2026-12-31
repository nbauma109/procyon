package com.strobel.decompiler;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/**
 * Record decompilation tests, using committed class files or a compiler with record support.
 */
public class RecordTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void recursiveGenericBoundWithLocalRecord() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_16")));

        final String source = "public class Records {\n" +
                              "    record Named<T extends Comparable<T>>(T value) {}\n" +
                              "    public static String run() {\n" +
                              "        record Local(int n) {}\n" +
                              "        Named<Integer> named = new Named<>(1);\n" +
                              "        return named.toString() + new Local(5).n();\n" +
                              "    }\n" +
                              "}\n";

        for (final String debug : new String[] { "-g", "-g:none" }) {
            final File original = compile(compiler, source, debug);
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, "Records.class").getAbsolutePath(), output, DecompilerSettings.legacyDefaults());

            final String decompiled = output.toString();

            assertEquals(decompiled, run(original), run(compile(compiler, decompiled, debug)));
        }
    }

    private File compile(final JavaCompiler compiler, final String source, final String debug) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Records.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        assertEquals(source, 0, compiler.run(null, null, null, debug, "--release", "16", "-d", directory.getPath(), file.getPath()));
        return directory;
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("Records").getMethod("run").invoke(null);
        }
    }

    @Test
    public void keepsTheDeclaredModifiersOfRecords() {
        final StringWriter writer = new StringWriter();

        Decompiler.decompile("RecordModifiers", new PlainTextOutput(writer), DecompilerSettings.legacyDefaults());

        final StringBuilder declarations = new StringBuilder();

        for (final String line : writer.toString().split("\r?\n")) {
            if (line.contains("record ")) {
                declarations.append(line.trim()).append('\n');
            }
        }

        // The implicit modifiers, final and static, are not written.
        assertEquals("public record RecordModifiers(int a) {\n" +
                     "public record Visible(int b) {}\n" +
                     "protected record Inherited(int c) {}\n" +
                     "private record Hidden(int d) {}\n" +
                     "record Local(int e) {}\n",
                     declarations.toString());
    }
}
