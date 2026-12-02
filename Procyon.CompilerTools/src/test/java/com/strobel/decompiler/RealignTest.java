package com.strobel.decompiler;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class RealignTest extends DecompilerTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Before
    public void compileFixture() throws IOException {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("A Java development kit is required to compile the fixture", compiler);

        final File source = temporaryFolder.newFile("RealignFixture.java");
        Files.write(source.toPath(), readFixture("RealignFixture.input.txt").getBytes(StandardCharsets.UTF_8));

        final ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        final int result = compiler.run(null, diagnostics, diagnostics,
                                        "-source", "8", "-target", "8", "-g",
                                        "-encoding", "UTF-8",
                                        "-d", temporaryFolder.getRoot().getAbsolutePath(),
                                        source.getAbsolutePath());
        assertEquals(diagnostics.toString(StandardCharsets.UTF_8.name()), 0, result);
    }

    private static String readFixture(final String name) throws IOException {
        try (final InputStream input = RealignTest.class.getResourceAsStream("/realign/" + name)) {
            if (input == null) {
                throw new IOException("Missing realignment fixture: " + name);
            }

            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            int count;

            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }

            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void verifyFixture(final String name, final DecompilerSettings settings) throws IOException {
        final File classFile = new File(temporaryFolder.getRoot(),
                                        "com/strobel/decompiler/RealignFixture$" + name + ".class");
        verifyOutput(classFile.getCanonicalPath(), settings, readFixture(name + ".expected.txt"));
    }

    @Test
    public void testReOrderMembers() throws IOException {
        verifyFixture("ReOrderMembers", lineNumberSettings());
    }

    @Test
    public void testRewriteInit() throws IOException {
        verifyFixture("RewriteInit", lineNumberSettings());
    }

    @Test
    public void testRewriteInit2() throws IOException {
        verifyFixture("RewriteInit2", lineNumberSettings());
    }

    @Test
    public void testRewriteInit3() throws IOException {
        verifyFixture("RewriteInit3", lineNumberSettings());
    }

    @Test
    public void testRewriteInitThrowable() throws Throwable {
        Decompiler.decompile(
            "java/lang/Throwable",
            new PlainTextOutput(),
            lineNumberSettings()
        );
    }

    private static DecompilerSettings lineNumberSettings() {
        DecompilerSettings lineNumberSettings = defaultSettings();
        lineNumberSettings.setShowDebugLineNumbers(true);
        return lineNumberSettings;
    }

    @Test
    public void testStaticInitializerIsNotSplitBetweenVariableAndUse() throws IOException {
        verifyFixture("RewriteInitWithVariable", defaultSettings());
    }

    @Test
    public void testStaticInitializerBlocksStayInOrderAroundLambdas() throws IOException {
        verifyFixture("StaticLambdas", defaultSettings());
    }
}
