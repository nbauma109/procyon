package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SyntheticAccessorTests extends DecompilerTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private static final String SOURCE =
        "public class Sample {\n" +
        "    static class Secret {\n" +
        "        private static int twice() { return 2; }\n" +
        "        private static void touch(int i) { }\n" +
        "    }\n" +
        "    static class Heir extends Secret {\n" +
        "        static int read() { return Secret.twice(); }\n" +
        "        static void poke() { Secret.touch(1); }\n" +
        "    }\n" +
        "    static class Other {\n" +
        "        static int read() { return Secret.twice(); }\n" +
        "    }\n" +
        "    static int fromOuter() { return Secret.twice(); }\n" +
        "    private static int own() { return 3; }\n" +
        "    static class Near {\n" +
        "        static int read() { return own(); }\n" +
        "    }\n" +
        "    static class Shadow {\n" +
        "        static int own(int i) { return i; }\n" +
        "        static int read() { return Sample.own() + own(1); }\n" +
        "    }\n" +
        "    static class Deeper {\n" +
        "        static Object make() {\n" +
        "            return new Object() {\n" +
        "                public int hashCode() { return Secret.twice() + own(); }\n" +
        "            };\n" +
        "        }\n" +
        "        static Runnable lambda() { return () -> Secret.touch(own()); }\n" +
        "        static int local() {\n" +
        "            class Local { int get() { return Secret.twice() + own(); } }\n" +
        "            return new Local().get();\n" +
        "        }\n" +
        "    }\n" +
        "}\n";

    @Test
    public void testInlinedStaticCallsStayQualified() throws IOException {
        final File original = compile("original", SOURCE);
        final String output = decompile(new File(original, "Sample.class"), defaultSettings());

        assertContains(output, "return Secret.twice();", 3);
        assertContains(output, "Secret.touch(1);", 1);
        assertContains(output, "return Sample.own() + own(1);", 1);
        assertContains(output, "return Secret.twice() + own();", 2);
        assertContains(output, "Secret.touch(own())", 1);
        // Where the simple name reaches the method, no qualifier is added.
        assertContains(output, "return own();", 1);

        compile("recompiled", output);
    }

    @Test
    public void testSimplifiedInlinedStaticCallsRecompile() throws IOException {
        final File original = compile("original", SOURCE);
        final DecompilerSettings settings = defaultSettings();

        settings.setSimplifyMemberReferences(true);
        compile("recompiled", decompile(new File(original, "Sample.class"), settings));
    }

    private static String decompile(final File classFile, final DecompilerSettings settings) throws IOException {
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(classFile.getCanonicalPath(), output, settings);

        return output.toString();
    }

    private static void assertContains(final String output, final String expected, final int count) {
        assertEquals(output, count, (output.length() - output.replace(expected, "").length()) / expected.length());
    }

    /**
     * Compiles for Java 8, which reaches private members of other nested classes through accessors.
     */
    private File compile(final String directory, final String code) throws IOException {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("A Java development kit is required to compile the fixture", compiler);

        final File root = temporaryFolder.newFolder(directory);
        final File source = new File(root, "Sample.java");

        Files.write(source.toPath(), code.getBytes(StandardCharsets.UTF_8));

        final ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        final int result = compiler.run(null, diagnostics, diagnostics,
                                        "-source", "8", "-target", "8", "-g",
                                        "-encoding", "UTF-8",
                                        "-d", root.getAbsolutePath(),
                                        source.getAbsolutePath());

        assertEquals(code + diagnostics.toString(StandardCharsets.UTF_8.name()), 0, result);
        assertTrue(new File(root, "Sample.class").isFile());

        return root;
    }
}
