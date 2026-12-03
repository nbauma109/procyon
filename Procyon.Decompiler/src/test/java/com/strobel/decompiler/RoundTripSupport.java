package com.strobel.decompiler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;

/**
 * Compiles samples, decompiles them and checks that the result behaves the same.
 */
abstract class RoundTripSupport {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    static int lineOf(final String code, final String text) {
        final String[] lines = code.split("\\R");

        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(text)) {
                return i + 1;
            }
        }

        return 0;
    }

    final String assertRoundTripsOf(final String source, final String debug, final String... options) throws Exception {
        final String name = String.valueOf(System.nanoTime());
        final File original = compile(name + "-original", debug, source);
        final File sources = folder.newFolder(name + "-sources");
        final List<String> arguments = new ArrayList<>(Arrays.asList(options));

        arguments.addAll(Arrays.asList("-o", sources.getAbsolutePath(), new File(original, "Sample.class").getAbsolutePath()));
        decompile(arguments.toArray(new String[0]));

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), StandardCharsets.UTF_8);
        final File recompiled = compile(name + "-recompiled", debug, code);

        assertEquals(code, run(original), run(recompiled));

        return code;
    }

    final File compile(final String name, final String debug, final String code) throws IOException {
        final File sources = folder.newFolder(name + "-java");
        final File classes = folder.newFolder(name);
        final File source = new File(sources, "Sample.java");

        Files.write(source.toPath(), code.getBytes(StandardCharsets.UTF_8));

        final ByteArrayOutputStream errors = new ByteArrayOutputStream();
        final int status = ToolProvider.getSystemJavaCompiler().run(
            null, null, errors, debug, "-nowarn", "-d", classes.getPath(), source.getPath()
        );

        assertEquals(errors.toString() + code, 0, status);

        return classes;
    }

    static Object run(final File classes) throws Exception {
        try (final URLClassLoader loader = new URLClassLoader(new URL[] { classes.toURI().toURL() }, null)) {
            return loader.loadClass("Sample").getMethod("run").invoke(null);
        }
    }

    static String decompile(final String... arguments) throws IOException {
        final PrintStream console = System.out;
        final ByteArrayOutputStream printed = new ByteArrayOutputStream();

        try (final PrintStream capture = new PrintStream(printed, true, "UTF-8")) {
            System.setOut(capture);
            DecompilerDriver.main(arguments);
        }
        finally {
            System.setOut(console);
        }

        return new String(printed.toByteArray(), StandardCharsets.UTF_8);
    }
}
