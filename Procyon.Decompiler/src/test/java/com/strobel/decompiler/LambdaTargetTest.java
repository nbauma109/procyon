package com.strobel.decompiler;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Lambdas and method references for targets which have neither.
 */
public class LambdaTargetTest extends RoundTripSupport {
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

    private static final String REFERENCES =
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "\n" +
        "public class Sample {\n" +
        "    private final String name = \"sample\";\n" +
        "    interface Many { String of(String... parts); }\n" +
        "    interface Sink<T> { void accept(T value); }\n" +
        "    static String all(String... parts) { return Arrays.toString(parts); }\n" +
        "    static class Base {\n" +
        "        String hello(String s) { return \"base \" + s; }\n" +
        "    }\n" +
        "    static class Derived extends Base {\n" +
        "        @Override String hello(String s) { return \"derived \" + s; }\n" +
        "        String both() {\n" +
        "            Function<String, String> parent = super::hello;\n" +
        "            Function<String, String> own = this::hello;\n" +
        "            return parent.apply(\"a\") + own.apply(\"b\");\n" +
        "        }\n" +
        "    }\n" +
        "    String members() {\n" +
        "        final StringBuilder out = new StringBuilder();\n" +
        "        IntFunction<int[][]> grid = int[][]::new;\n" +
        "        IntFunction<String[]> row = String[]::new;\n" +
        "        out.append(grid.apply(2).length).append(row.apply(3).length);\n" +
        "        Supplier<Integer> bound = \"abcd\"::length;\n" +
        "        Supplier<String> fresh = new StringBuilder(\"xy\")::toString;\n" +
        "        out.append(bound.get()).append(fresh.get());\n" +
        "        Many many = Sample::all;\n" +
        "        out.append(many.of(\"p\", \"q\"));\n" +
        "        Function<Integer, Integer> abs = Math::abs;\n" +
        "        BiFunction<String, String, Boolean> same = String::equalsIgnoreCase;\n" +
        "        Function<CharSequence, String> text = Object::toString;\n" +
        "        Function<String, Object> parsed = Integer::valueOf;\n" +
        "        ToIntFunction<String> size = String::length;\n" +
        "        out.append(abs.apply(-3)).append(same.apply(\"a\", \"A\")).append(text.apply(\"t\")).append(parsed.apply(\"7\"));\n" +
        "        out.append(size.applyAsInt(\"four\"));\n" +
        "        Sink<Object> sink = out::append;\n" +
        "        sink.accept(\"!\");\n" +
        "        String[] list = { \"b\", \"a\" };\n" +
        "        Comparator<? super String> order = String::compareTo;\n" +
        "        Arrays.sort(list, order);\n" +
        "        Arrays.asList(list).forEach(out::append);\n" +
        "        try {\n" +
        "            throw new IllegalStateException(\"boom\");\n" +
        "        }\n" +
        "        catch (IllegalStateException e) {\n" +
        "            Supplier<String> first = () -> e.getMessage();\n" +
        "            Supplier<String> second = () -> e.getMessage().concat(\"?\");\n" +
        "            out.append(first.get()).append(second.get());\n" +
        "        }\n" +
        "        for (String item : list) {\n" +
        "            Supplier<String> one = () -> item;\n" +
        "            Supplier<String> two = () -> item.concat(item);\n" +
        "            out.append(one.get()).append(two.get());\n" +
        "        }\n" +
        "        for (int i = 0; i < 2; i++) {\n" +
        "            final int copy = i * 2;\n" +
        "            Supplier<String> number = () -> String.valueOf(copy + name.length());\n" +
        "            out.append(number.get());\n" +
        "        }\n" +
        "        task(out);\n" +
        "        out.append(new Derived().both());\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "    static void task(final StringBuilder out) {\n" +
        "        Runnable task = new Runnable() {\n" +
        "            private String suffix = \"#\";\n" +
        "            @Override public void run() {\n" +
        "                Supplier<String> inner = () -> this.suffix;\n" +
        "                Consumer<String> add = s -> out.append(s);\n" +
        "                add.accept(inner.get());\n" +
        "            }\n" +
        "        };\n" +
        "        task.run();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return new Sample().members();\n" +
        "    }\n" +
        "}\n";

    private static final String BODIES =
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "\n" +
        "public class Sample {\n" +
        "    static String blocks(final int seed) {\n" +
        "        final StringBuilder out = new StringBuilder();\n" +
        "        Function<Integer, Integer> twice = x -> {\n" +
        "            int doubled = x * 2;\n" +
        "            if (doubled > seed) { return doubled; }\n" +
        "            return doubled + seed;\n" +
        "        };\n" +
        "        Runnable note = () -> { out.append('n'); out.append(seed); };\n" +
        "        note.run();\n" +
        "        IntFunction<int[][][]> cube = int[][][]::new;\n" +
        "        Function<? super String, ? extends Number> number = Integer::valueOf;\n" +
        "        ToLongFunction<Integer> wide = Integer::longValue;\n" +
        "        out.append(twice.apply(1)).append(cube.apply(2).length).append(number.apply(\"8\"));\n" +
        "        out.append(wide.applyAsLong(9));\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return blocks(1) + blocks(20);\n" +
        "    }\n" +
        "}\n";

    private static final String KEPT =
        "import java.io.Serializable;\n" +
        "\n" +
        "public class Sample {\n" +
        "    interface Marker { }\n" +
        "    public static String run() {\n" +
        "        final StringBuilder out = new StringBuilder();\n" +
        "        Runnable stored = (Runnable & Serializable) () -> out.append(\"s\");\n" +
        "        Runnable marked = (Runnable & Marker) () -> out.append(\"m\");\n" +
        "        stored.run();\n" +
        "        marked.run();\n" +
        "        return out.toString() + (stored instanceof Serializable) + (marked instanceof Marker);\n" +
        "    }\n" +
        "}\n";

    @Test
    public void writesLambdasWithStatementBodiesAsAnonymousClasses() throws Exception {
        for (final String debug : new String[] { "-g", "-g:none" }) {
            final String code = assertRoundTripsOf(BODIES, debug, "--compiler-target", "1.7");

            assertFalse(code, code.contains("->"));
            assertFalse(code, code.contains("::"));
        }
    }

    @Test
    public void keepsLambdasWhichNeedMoreThanTheirInterface() throws Exception {
        final File classes = compile("kept", "-g", KEPT);
        final File sources = folder.newFolder("kept-sources");

        decompile("--compiler-target", "1.7", "-o", sources.getAbsolutePath(),
                  new File(classes, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("stored = () ->"));
        assertTrue(code, code.contains("marked = () ->"));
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
    public void writesMethodReferencesAsAnonymousClassesForOldTargets() throws Exception {
        for (final String debug : new String[] { "-g", "-g:none" }) {
            final String code = assertRoundTripsOf(REFERENCES, debug, "--compiler-target", "1.7");

            assertFalse(code, code.contains("::"));
            assertFalse(code, code.contains("final final"));
        }
    }
}
