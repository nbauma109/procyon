package com.strobel.decompiler;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The command lines of the "Java Decompiler" page of the Procyon wiki. */
public class WikiCommandLineTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private File classFile;

    @Before
    public void compileSample() throws IOException {
        final File source = folder.newFile("Greeter.java");

        Files.write(
            source.toPath(),
            Collections.singletonList("public class Greeter { public String greet() { return \"hello\"; } }"),
            StandardCharsets.UTF_8
        );

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, source.getPath()));
        classFile = new File(folder.getRoot(), "Greeter.class");
    }

    @Test
    public void showsTheUsageWithoutArguments() throws UnsupportedEncodingException {
        assertPrints("--raw-bytecode");
        assertPrints("--raw-bytecode", "-?");
    }

    @Test
    public void decompilesAClassToTheConsole() throws UnsupportedEncodingException {
        assertPrints("public static int parseInt", "java.lang.Integer");
        assertPrints("return \"hello\";", classFile.getAbsolutePath());
    }

    @Test
    public void printsRawBytecode() throws UnsupportedEncodingException {
        assertPrints("areturn", "-r", classFile.getAbsolutePath());
    }

    @Test
    public void printsTheBytecodeAst() throws UnsupportedEncodingException {
        assertPrints("ldc:String(\"hello\")", "-b", classFile.getAbsolutePath());
        assertPrints("ldc", "-b", "-u", classFile.getAbsolutePath());
    }

    @Test
    public void decompilesAWholeJarToADirectory() throws IOException {
        final File jar = folder.newFile("greeter.jar");

        try (final JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            out.putNextEntry(new JarEntry("Greeter.class"));
            out.write(Files.readAllBytes(classFile.toPath()));
        }

        final File target = folder.newFolder("out");

        DecompilerDriver.main("-jar", jar.getAbsolutePath(), "-o", target.getAbsolutePath());

        final String written = new String(Files.readAllBytes(new File(target, "Greeter.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(written, written.contains("return \"hello\";"));
    }

    private static void assertPrints(final String expected, final String... arguments) throws UnsupportedEncodingException {
        final PrintStream console = System.out;
        final ByteArrayOutputStream printed = new ByteArrayOutputStream();

        try (final PrintStream capture = new PrintStream(printed, true, "UTF-8")) {
            System.setOut(capture);
            DecompilerDriver.main(arguments);
        }
        finally {
            System.setOut(console);
        }

        final String text = new String(printed.toByteArray(), StandardCharsets.UTF_8);

        assertTrue(text, text.contains(expected));
    }
}
