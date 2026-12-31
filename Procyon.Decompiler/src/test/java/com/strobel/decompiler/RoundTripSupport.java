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
    static final String SOURCE =
        "import java.util.function.IntSupplier;\n" +
        "public class Sample {\n" +
        "    static int count = 3;\n" +
        "    static int first = Sample.second + 1;\n" +
        "    static int second = 2;\n" +
        "    int value = 7;\n" +
        "    static String name() { return \"outer\"; }\n" +
        "    static class Base { static String name() { return \"base\"; } }\n" +
        "    static class Derived extends Base { static String names() { return Base.name() + Sample.name(); } }\n" +
        "    class Member {\n" +
        "        int value = 100;\n" +
        "        String read(Sample other) { return \"\" + other.value + Sample.this.value + Sample.count + Sample.name(); }\n" +
        "        int shadowed() { int count = 50; return count + Sample.count; }\n" +
        "        int lambda() { java.util.function.IntUnaryOperator f = count -> count + Sample.count; return f.applyAsInt(1); }\n" +
        "    }\n" +
        "    static String slots(boolean flag) {\n" +
        "        StringBuilder s = new StringBuilder();\n" +
        "        { int a = 1; s.append(a); }\n" +
        "        { int b = 2; IntSupplier f = () -> b; s.append(f.getAsInt()); }\n" +
        "        { int c = 3; c++; s.append(c); }\n" +
        "        { char d = 'x'; s.append(d); }\n" +
        "        { boolean e = flag; s.append(e); }\n" +
        "        { int g = 9; s.append(g); }\n" +
        "        { final int h = 5; class Local { int get() { return h; } } s.append(new Local().get()); }\n" +
        "        { int i = 6; Object o = new Object() { public String toString() { return \"\" + i; } }; s.append(o); }\n" +
        "        { boolean j = flag & s.length() > 0; s.append(j); }\n" +
        "        { int k = 0; if (flag) k = 1; s.append(k); }\n" +
        "        { boolean l = false; if (flag) l = true; s.append(l); }\n" +
        "        { int m = 1; if (flag) m = 0; s.append(m + 1); }\n" +
        "        { boolean n = s.length() > 3; n ^= flag; s.append(n); }\n" +
        "        { int o = s.length(); s.append(o); }\n" +
        "        return s.toString();\n" +
        "    }\n" +
        "    static String parameter(int p) {\n" +
        "        String s = \"\" + p;\n" +
        "        { int a = p + 1; s += a; }\n" +
        "        p = 5;\n" +
        "        { int b = 8; s += b + p; }\n" +
        "        return s;\n" +
        "    }\n" +
        "    enum Color { RED, GREEN }\n" +
        "    public static String run() {\n" +
        "        Sample other = new Sample(); other.value = 11;\n" +
        "        Member m = new Sample().new Member();\n" +
        "        return m.read(other) + m.shadowed() + m.lambda() + first + second + Derived.names()\n" +
        "            + slots(true) + parameter(1) + Color.GREEN;\n" +
        "    }\n" +
        "}\n";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** Options of the compiler besides the debug level, such as the release of the samples. */
    final List<String> compilerOptions = new ArrayList<>();

    final String assertRoundTrips(final String debug, final String... options) throws Exception {
        return assertRoundTripsOf(SOURCE, debug, options);
    }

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
        final List<String> arguments = new ArrayList<>(compilerOptions);

        arguments.addAll(Arrays.asList(debug, "-nowarn", "-d", classes.getPath(), source.getPath()));

        final int status = ToolProvider.getSystemJavaCompiler().run(
            null, null, errors, arguments.toArray(new String[0])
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
            DecompilerDriver.main(java.util.stream.Stream.concat(java.util.stream.Stream.of("-leg"), java.util.Arrays.stream(arguments)).toArray(String[]::new));
        }
        finally {
            System.setOut(console);
        }

        return new String(printed.toByteArray(), StandardCharsets.UTF_8);
    }
}
