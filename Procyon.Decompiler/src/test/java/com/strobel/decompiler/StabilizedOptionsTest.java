package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Decompiled sources have to compile and behave like the original, whatever the options. */
public class StabilizedOptionsTest {
    private static final String SOURCE =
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

    private static final String LAMBDAS =
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    int base = 10;\n" +
        "    static String text(int x) { return \"s\" + x; }\n" +
        "    int add(int x) { return base + x; }\n" +
        "    String members() {\n" +
        "        Function<Integer, Integer> f = x -> x + base;\n" +
        "        Function<Integer, Integer> g = this::add;\n" +
        "        Supplier<Integer> h = () -> this.add(1);\n" +
        "        return \"\" + f.apply(1) + g.apply(2) + h.get();\n" +
        "    }\n" +
        "    static String references(int n, final String prefix) {\n" +
        "        Function<Integer, String> a = Sample::text;\n" +
        "        Function<String, Integer> b = String::length;\n" +
        "        Supplier<List<String>> c = ArrayList::new;\n" +
        "        IntFunction<String[]> d = String[]::new;\n" +
        "        Function<String, StringBuilder> e = StringBuilder::new;\n" +
        "        Supplier<Integer> f = prefix.concat(\"q\")::length;\n" +
        "        BinaryOperator<Integer> g = Math::max;\n" +
        "        Function<Integer, String> h = String::valueOf;\n" +
        "        Comparator<String> order = (x, y) -> y.compareTo(x);\n" +
        "        List<String> list = c.get(); list.add(\"a\"); list.add(\"b\"); Collections.sort(list, order);\n" +
        "        Supplier<Supplier<String>> nested = () -> () -> prefix.concat(String.valueOf(n));\n" +
        "        return a.apply(n) + b.apply(prefix) + list + d.apply(2).length + e.apply(\"z\") + f.get()\n" +
        "            + g.apply(3, n) + h.apply(7) + nested.get().get();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return new Sample().members() + references(4, \"pre\");\n" +
        "    }\n" +
        "}\n";

    private static final String CROWDED =
        "import java.util.List;\n" +
        "import java.util.ArrayList;\n" +
        "import java.util.Map;\n" +
        "import java.util.HashMap;\n" +
        "public class Sample {\n" +
        "    static int sum(int n) { List<Integer> l = new ArrayList<Integer>(); Map<Integer, Integer> m = new HashMap<Integer, Integer>();\n" +
        "        for (int i = 0; i < n; i++) { l.add(i); }\n" +
        "        if (l.size() > 2) { m.put(1, 2); } else { m.put(2, 3); } return l.size() + m.size(); }\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "    public static String run() {\n" +
        "        return \"\" + sum(5);\n" +
        "    }\n" +
        "}\n";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void mergesVariablesWithoutBreakingTheCode() throws Exception {
        assertRoundTrips("-g:none", "--merge-variables");
        assertRoundTrips("-g", "--merge-variables");
    }

    @Test
    public void simplifiesOnlyTheReferencesWhichKeepTheirMeaning() throws Exception {
        assertRoundTrips("-g:none", "--simplify-member-references");

        final String code = assertRoundTrips("-g", "--simplify-member-references");

        assertTrue(code, code.contains("other.value"));
        assertTrue(code, code.contains("count + Sample.count"));
        assertTrue(code, code.contains("Sample.this.value + count + Sample.name()") ||
                         code.contains("Sample.this.value + count + name()"));
        assertTrue(code, code.contains("Base.name() + Sample.name()"));
    }

    @Test
    public void stretchesLinesWithoutBreakingTheCode() throws Exception {
        assertRoundTrips("-g", "--stretch-lines");
        assertRoundTrips("-g:none", "--stretch-lines", "--with-line-numbers");

        final String code = assertRoundTrips("-g", "--stretch-lines", "--with-line-numbers");
        assertStatementKeptItsLine(code);
    }

    private static void assertStatementKeptItsLine(final String code) {
        assertEquals(code, lineOf(SOURCE, "p = 5;"), lineOf(code, "p = 5;"));
    }

    private static int lineOf(final String code, final String text) {
        final String[] lines = code.split("\\R");

        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(text)) {
                return i + 1;
            }
        }

        return 0;
    }

    @Test
    public void stretchesLinesOnTheConsole() throws Exception {
        final File classFile = new File(compile("original", "-g", SOURCE), "Sample.class");
        final String printed = decompile("--stretch-lines", "--with-line-numbers", classFile.getAbsolutePath());

        assertTrue(printed, printed.contains("/*"));
        assertStatementKeptItsLine(printed);
    }

    @Test
    public void keepsEnumDeclarationsForOldTargets() throws Exception {
        final String code = assertRoundTrips("-g", "--compiler-target", "1.4");

        assertFalse(code, code.contains("$VALUES"));
    }

    @Test
    public void writesLambdasAsAnonymousClassesForOldTargets() throws Exception {
        for (final String debug : new String[] { "-g", "-g:none" }) {
            final String code = assertRoundTripsOf(LAMBDAS, debug, "--compiler-target", "1.7");

            assertFalse(code, code.contains("->"));
            assertFalse(code, code.contains("::"));
        }
    }

    @Test
    public void shortensCrowdedCodeWhileStretching() throws Exception {
        final String code = assertRoundTripsOf(CROWDED, "-g", "--stretch-lines");

        assertTrue(code, code.contains("import java.util.*;"));
        assertEquals(code, lineOf(CROWDED, "return \"\" + sum(5);"), lineOf(code, "return \"\" + sum(5);"));
    }

    @Test
    public void rejectsUnknownCompilerTargets() {
        final CommandLineOptions options = new CommandLineOptions();

        try {
            new com.beust.jcommander.JCommander(options).parse("--compiler-target", "banana");
            throw new AssertionError("accepted");
        }
        catch (final com.beust.jcommander.ParameterException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("banana"));
        }
    }

    private String assertRoundTrips(final String debug, final String... options) throws Exception {
        return assertRoundTripsOf(SOURCE, debug, options);
    }

    private String assertRoundTripsOf(final String source, final String debug, final String... options) throws Exception {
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

    private File compile(final String name, final String debug, final String code) throws IOException {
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

    private static Object run(final File classes) throws Exception {
        try (final URLClassLoader loader = new URLClassLoader(new URL[] { classes.toURI().toURL() }, null)) {
            return loader.loadClass("Sample").getMethod("run").invoke(null);
        }
    }

    private static String decompile(final String... arguments) throws IOException {
        final PrintStream console = System.out;
        final ByteArrayOutputStream printed = new ByteArrayOutputStream();

        try {
            System.setOut(new PrintStream(printed, true, "UTF-8"));
            DecompilerDriver.main(arguments);
        }
        finally {
            System.setOut(console);
        }

        return new String(printed.toByteArray(), StandardCharsets.UTF_8);
    }
}
