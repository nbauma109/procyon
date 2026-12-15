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

    private static final String THROWING =
        "import java.io.IOException;\n" +
        "import java.util.concurrent.Callable;\n" +
        "public class Sample {\n" +
        "    interface Action<X extends Exception> { void run() throws X; }\n" +
        "    static String fail() throws IOException { throw new IOException(\"ref\"); }\n" +
        "    public static String run() {\n" +
        "        Callable<String> lambda = () -> { throw new IOException(\"body\"); };\n" +
        "        Callable<String> reference = Sample::fail;\n" +
        "        Action<IOException> action = () -> { fail(); };\n" +
        "        StringBuilder out = new StringBuilder();\n" +
        "        try { lambda.call(); } catch (Exception e) { out.append(e.getMessage()); }\n" +
        "        try { reference.call(); } catch (Exception e) { out.append(e.getMessage()); }\n" +
        "        try { action.run(); } catch (Exception e) { out.append(e.getMessage()); }\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void declaresTheExceptionsOfTheImplementedMethod() throws Exception {
        assertRoundTripsOf(THROWING, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(THROWING, "-g:none", "--compiler-target", "1.7");
    }

    private static final String REASSIGNED =
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public static String run() {\n" +
        "        IntUnaryOperator next = x -> { x++; return x; };\n" +
        "        UnaryOperator<String> twice = s -> { s += s; return s; };\n" +
        "        return \"\" + next.applyAsInt(1) + twice.apply(\"a\");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void leavesReassignedParametersAssignable() throws Exception {
        assertRoundTripsOf(REASSIGNED, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(REASSIGNED, "-g:none", "--compiler-target", "1.7");
    }

    private static final String SHADOWED =
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    interface Numbered { int value = 9; int number(); }\n" +
        "    static String get() { return \"outer\"; }\n" +
        "    static int value() { return 1; }\n" +
        "    public static String run() {\n" +
        "        Supplier<String> call = () -> get();\n" +
        "        final int value = value();\n" +
        "        Numbered numbered = () -> value;\n" +
        "        return call.get() + numbered.number();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheMeaningOfNamesTheInterfaceWouldHide() throws Exception {
        assertRoundTripsOf(SHADOWED, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(SHADOWED, "-g:none", "--compiler-target", "1.7");
    }

    private static final String COVARIANT =
        "public class Sample {\n" +
        "    interface A { Object get(); }\n" +
        "    interface B { String get(); }\n" +
        "    interface C extends A, B { }\n" +
        "    public static String run() {\n" +
        "        C c = () -> \"ok\";\n" +
        "        return c.get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void implementsTheMostSpecificOfTheInheritedMethods() throws Exception {
        assertRoundTripsOf(COVARIANT, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(COVARIANT, "-g:none", "--compiler-target", "1.7");
    }

    private static final String SPECIALIZING =
        "import java.util.function.Function;\n" +
        "public class Sample {\n" +
        "    interface F extends Function<String, String> { }\n" +
        "    static F trimming() { return x -> x.trim(); }\n" +
        "    public static String run() {\n" +
        "        return trimming().apply(\" t \");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void implementsTheInterfaceAskedForRatherThanItsParent() throws Exception {
        assertRoundTripsOf(SPECIALIZING, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(SPECIALIZING, "-g:none", "--compiler-target", "1.7");
    }

    private static final String SHARED_THROWS =
        "import java.io.*;\n" +
        "import java.sql.SQLException;\n" +
        "public class Sample {\n" +
        "    interface A { void run() throws IOException; }\n" +
        "    interface B { void run() throws SQLException; }\n" +
        "    interface C extends A, B { }\n" +
        "    interface D { void load() throws IOException; }\n" +
        "    interface E { void load() throws FileNotFoundException, SQLException; }\n" +
        "    interface F extends D, E { }\n" +
        "    public static String run() {\n" +
        "        final StringBuilder out = new StringBuilder();\n" +
        "        C quiet = () -> { out.append(\"quiet\"); };\n" +
        "        F narrow = () -> { throw new FileNotFoundException(\"narrow\"); };\n" +
        "        quiet.run();\n" +
        "        try { narrow.load(); } catch (FileNotFoundException e) { out.append(e.getMessage()); }\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void declaresOnlyTheExceptionsWhichAllInheritedMethodsAllow() throws Exception {
        assertRoundTripsOf(SHARED_THROWS, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(SHARED_THROWS, "-g:none", "--compiler-target", "1.7");
    }

    private static final String OVERLOADED =
        "public class Sample {\n" +
        "    interface Empty {\n" +
        "        boolean equals(Object value);\n" +
        "        boolean equals(String value);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        Empty empty = s -> s.isEmpty();\n" +
        "        return \"\" + empty.equals(\"\") + empty.equals(\"a\");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void implementsTheMethodWithTheParametersOfTheLambda() throws Exception {
        assertRoundTripsOf(OVERLOADED, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(OVERLOADED, "-g:none", "--compiler-target", "1.7");
    }

    private static final String HOSTED =
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public static String run() {\n" +
        "        Object host = new Object() {\n" +
        "            boolean negate() { return true; }\n" +
        "            public String toString() {\n" +
        "                Predicate<String> f = x -> this.negate();\n" +
        "                return \"\" + f.test(\"a\");\n" +
        "            }\n" +
        "        };\n" +
        "        return host.toString();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheEnclosingMemberWhichTheInterfaceWouldHide() throws Exception {
        assertRoundTripsOf(HOSTED, "-g", "--compiler-target", "1.7");
        assertRoundTripsOf(HOSTED, "-g:none", "--compiler-target", "1.7");
    }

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

        assertTrue(code, code.contains("stored = (Runnable & Serializable)(() ->"));
        assertTrue(code, code.contains("marked = (Runnable & Marker)(() ->"));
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

    @Test
    public void fallsBackToRawInterfaceWhenTypeArgumentsAreRawOrUnderInferred() throws Exception {
        final String source =
            "import java.util.*;\n" +
            "import java.util.stream.Collector;\n" +
            "import java.util.stream.Collectors;\n" +
            "public class Sample {\n" +
            "    static <T> ThreadLocal<T> passSecond(final int dummy, final java.util.function.Supplier<? extends T> supplier) {\n" +
            "        return ThreadLocal.withInitial(supplier);\n" +
            "    }\n" +
            "    static java.util.function.Supplier<List<String>> pickSupplier() {\n" +
            "        return ArrayList::new;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Map<Character, List<String>> map = new HashMap<>();\n" +
            "        map.computeIfAbsent('a', k -> new ArrayList<>()).add(\"ok\");\n" +
            "        final List<String> collected = map.get('a').stream()\n" +
            "            .collect(Collectors.toCollection(ArrayList::new));\n" +
            "        final int rawSize = Arrays.asList(new ArrayList<>()).stream()\n" +
            "            .map(l -> l.size())\n" +
            "            .findFirst()\n" +
            "            .orElse(0);\n" +
            "        final java.util.function.IntFunction<String> intFn = n -> String.valueOf(n + rawSize);\n" +
            "        final String objStr = Arrays.asList((Object) \"x\").stream()\n" +
            "            .map(o -> o.toString())\n" +
            "            .findFirst()\n" +
            "            .orElse(\"\");\n" +
            "        final ThreadLocal<IdentityHashMap<String, List<String>>> local = ThreadLocal.withInitial(IdentityHashMap::new);\n" +
            "        local.get().put(objStr, collected);\n" +
            "        final ThreadLocal<IdentityHashMap<String, List<String>>> second = passSecond(0, IdentityHashMap::new);\n" +
            "        second.get().putAll(local.get());\n" +
            "        pickSupplier().get().addAll(collected);\n" +
            "        final Collector<String, StringBuilder, String> collector = Collector.of(\n" +
            "            StringBuilder::new,\n" +
            "            StringBuilder::append,\n" +
            "            (left, right) -> left.append(right),\n" +
            "            sb -> {\n" +
            "                sb.append('!');\n" +
            "                return sb.toString();\n" +
            "            }\n" +
            "        );\n" +
            "        final StringBuilder acc = collector.supplier().get();\n" +
            "        collector.accumulator().accept(acc, collected.get(0) + intFn.apply(1) + objStr);\n" +
            "        return collector.finisher().apply(acc);\n" +
            "    }\n" +
            "}\n";

        final String code = assertRoundTripsOf(
            source,
            "-g",
            "--merge-variables",
            "--simplify-member-references",
            "--stretch-lines",
            "--compiler-target", "1.7");

        assertFalse(code, code.contains("->"));
        assertTrue(code, code.contains("computeIfAbsent"));
    }

    @Test
    public void preservesGenericReceiverAndInferredTargetTypes() throws Exception {
        final String source =
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.Stream;\n" +
            "public class Sample<T> {\n" +
            "    static final class Holder<V> {\n" +
            "        final Function<String, V> fn;\n" +
            "        Holder(final Function<String, V> fn) { this.fn = fn; }\n" +
            "        static <V> Holder<V> on(final Function<String, V> fn) { return new Holder<>(fn); }\n" +
            "        static <V> Holder<V> onMap(final Map<String, V> map, final boolean empty) {\n" +
            "            final Map<String, V> copy = new HashMap<>(map);\n" +
            "            return empty ? on(Collections.singletonMap(\"k\", map.get(\"k\"))::get) : on(copy::get);\n" +
            "        }\n" +
            "        static <E> String useMethodTypeParam(final List<E> items) {\n" +
            "            final Supplier<Integer> s = new ArrayList<>(items)::size;\n" +
            "            final Supplier<Integer> emptySize = Collections.emptyMap()::size;\n" +
            "            final List<? extends Number> nums = Collections.singletonList(1);\n" +
            "            final Supplier<Integer> numSize = new ArrayList<>(nums)::size;\n" +
            "            final Object objList = Collections.singletonList(\"a\");\n" +
            "            final Supplier<Integer> castSize = ((List<?>) objList)::size;\n" +
            "            return String.valueOf(s.get() + emptySize.get() + numSize.get() + castSize.get());\n" +
            "        }\n" +
            "    }\n" +
            "    final class Bag {\n" +
            "        final List<T> items = new ArrayList<>();\n" +
            "        void add(final T item) { items.add(item); }\n" +
            "        <X> void acceptAny(final X item) {}\n" +
            "    }\n" +
            "    void acceptDirect(final T item) {}\n" +
            "    void acceptSupplier(final Supplier<T> s) { s.get(); }\n" +
            "    static <U> void feedConsumer(final Supplier<U> s, final Consumer<? super U> c) { c.accept(s.get()); }\n" +
            "    List<T> collect(final Collection<T> input) {\n" +
            "        final Bag bag = new Bag();\n" +
            "        input.forEach(bag::add);\n" +
            "        input.forEach(bag::acceptAny);\n" +
            "        input.forEach(this::acceptDirect);\n" +
            "        acceptSupplier(() -> null);\n" +
            "        feedConsumer(() -> null, (String s) -> {});\n" +
            "        final List<T> copy = new ArrayList<>();\n" +
            "        bag.items.forEach(new ArrayList<>(copy)::add);\n" +
            "        final Consumer<String> specialized = new Sample<String>()::acceptDirect;\n" +
            "        specialized.accept(\"s\");\n" +
            "        return bag.items;\n" +
            "    }\n" +
            "    static <S extends CharSequence> Object id(final S s) { return \"cs:\" + s; }\n" +
            "    static Object id(final Object o) { return \"obj:\" + o; }\n" +
            "    static <S> Object sink(final Function<S, Object> fn, final S value) { return fn.apply(value); }\n" +
            "    static <N extends Number> N foo(final Function<N, Object> fn) { return null; }\n" +
            "    static <N extends Number, R> N fooFree(final Function<N, R> fn) { return null; }\n" +
            "    static <N extends Number, R> N fooWithValue(final Function<N, R> fn, final R value) { return null; }\n" +
            "    <T extends Number> void workShadowed(final Sample raw) {\n" +
            "        final Consumer<Object> c = raw::acceptDirect;\n" +
            "        c.accept(\"x\");\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Holder<String> nullHolder = Holder.on(k -> null);\n" +
            "        final Function<String, String> directNull = k -> null;\n" +
            "        final Integer n = foo((Integer x) -> null);\n" +
            "        final Integer nFree = fooFree((Integer x) -> null);\n" +
            "        final Integer nWithObj = fooWithValue((Integer x) -> null, new Object());\n" +
            "        new Sample<String>().workShadowed(new Sample<String>());\n" +
            "        final Sample raw = new Sample();\n" +
            "        final Consumer<Object> rawAccept = raw::acceptDirect;\n" +
            "        rawAccept.accept(\"r\");\n" +
            "        final Object idResult = sink(Sample::id, \"x\");\n" +
            "        final Holder<String> mapHolder = Holder.onMap(Collections.singletonMap(\"k\", \"v\"), false);\n" +
            "        final Holder<String> unmodHolder = Holder.onMap(Collections.singletonMap(\"k\", \"v\"), true);\n" +
            "        final List<String> list = new ArrayList<>();\n" +
            "        Stream.of(\"a\", \"b\").filter(Objects::nonNull).forEach(list::add);\n" +
            "        final List<String> bagged = new Sample<String>().collect(list);\n" +
            "        return String.valueOf(nullHolder.fn.apply(\"x\")) + directNull.apply(\"x\") + n + nFree + nWithObj + idResult + mapHolder.fn.apply(\"k\") + unmodHolder.fn.apply(\"k\") + Holder.useMethodTypeParam(bagged);\n" +
            "    }\n" +
            "}\n";

        final String code = assertRoundTripsOf(
            source,
            "-g",
            "--merge-variables",
            "--simplify-member-references",
            "--stretch-lines",
            "--compiler-target", "1.7");

        assertFalse(code, code.contains("->"));
        assertFalse(code, code.contains("::"));
    }

    @Test
    public void preservesCollectorsTargetTypes() throws Exception {
        final String source =
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    static String toKey(final String s) { return s; }\n" +
            "    static Map<String, String> toMap(final Map<String, String> map) {\n" +
            "        return map.entrySet().stream().collect(Collectors.toMap(e -> toKey(e.getKey()), Map.Entry::getValue));\n" +
            "    }\n" +
            "    static <T> List<T> filterNodes(final List<Object> nodes, final Class<T> clazz) {\n" +
            "        return nodes.stream().filter(clazz::isInstance).map(clazz::cast)\n" +
            "            .collect(Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList));\n" +
            "    }\n" +
            "    static String[] toArray(final List<String> items) {\n" +
            "        return items.stream().toArray(s -> (String[]) java.lang.reflect.Array.newInstance(String.class, s));\n" +
            "    }\n" +
            "    static List<String> mapBlock(final List<String> items) {\n" +
            "        return items.stream().map(s -> {\n" +
            "            if (s.isEmpty()) {\n" +
            "                return \"\";\n" +
            "            }\n" +
            "            return s.trim();\n" +
            "        }).collect(Collectors.toList());\n" +
            "    }\n" +
            "    static List<String> mapSingleBlock(final List<String> items) {\n" +
            "        return items.stream().map(s -> {\n" +
            "            return s.trim();\n" +
            "        }).collect(Collectors.toList());\n" +
            "    }\n" +
            "    static String useObjectFn(final Function<Object, Object> fn) {\n" +
            "        return String.valueOf(fn.apply(\"a\"));\n" +
            "    }\n" +
            "    static List<String> finish(final List<Integer> list) {\n" +
            "        return Collections.singletonList(String.valueOf(list == null ? 0 : list.size()));\n" +
            "    }\n" +
            "    static <T, R> R adapt(final Function<T, R> fn) {\n" +
            "        return fn.apply(null);\n" +
            "    }\n" +
            "    static <T> List<T> wrap(final Object o) {\n" +
            "        return Collections.emptyList();\n" +
            "    }\n" +
            "    static List<String> wrappedFinish() {\n" +
            "        return wrap(adapt(Sample::finish));\n" +
            "    }\n" +
            "    static Function<Object, Object> fieldObjectFn = String.class::cast;\n" +
            "    static Function<Object, Object> returnObjectFn() {\n" +
            "        return String.class::cast;\n" +
            "    }\n" +
            "    static Function<String, List<?>> returnWildcardListFn() {\n" +
            "        return Collections::singletonList;\n" +
            "    }\n" +
            "    static int useWildcardListFn(final Function<String, List<?>> fn) {\n" +
            "        return fn.apply(\"x\").size();\n" +
            "    }\n" +
            "    static List<Integer> finishZero() {\n" +
            "        return Collections.singletonList(1);\n" +
            "    }\n" +
            "    static <R> R adaptZero(final Supplier<R> s) {\n" +
            "        return s.get();\n" +
            "    }\n" +
            "    static List<String> wrappedFinishZero() {\n" +
            "        return wrap(adaptZero(Sample::finishZero));\n" +
            "    }\n" +
            "    static final class Pair<A, B> { final A first; final B second; Pair(final A a, final B b) { first = a; second = b; } }\n" +
            "    static <R> Pair<R, List<String>> adaptPair(final Supplier<R> s) {\n" +
            "        return new Pair<>(s.get(), Collections.emptyList());\n" +
            "    }\n" +
            "    static <R> R unwrapSecond(final Pair<?, R> p) {\n" +
            "        return p.second;\n" +
            "    }\n" +
            "    static List<String> wrappedPairFinish() {\n" +
            "        return unwrapSecond(adaptPair(Sample::finishZero));\n" +
            "    }\n" +
            "    static final class ObjectHolder {\n" +
            "        final Object value;\n" +
            "        ObjectHolder(final Function<Object, Object> fn) { value = fn.apply(\"e\"); }\n" +
            "    }\n" +
            "    static String useSuperObjectFn(final Function<Object, ? super Object> fn) {\n" +
            "        return String.valueOf(fn.apply(\"f\"));\n" +
            "    }\n" +
            "    static Supplier<Function<Object, Object>> nestedSupplier() {\n" +
            "        return () -> String.class::cast;\n" +
            "    }\n" +
            "    interface Fn<T, U> { U get(); }\n" +
            "    static final class Box<T> { final T val; Box(final T v) { val = v; } }\n" +
            "    static <R, S extends List<?>> Box<R> adaptBox(final Fn<R, S> f) { return new Box<>(null); }\n" +
            "    static <R extends List<?>> R unwrapBox(final Box<R> b) { return b.val; }\n" +
            "    static List<String> wrappedBoxFinish() { return (List<String>) unwrapBox(adaptBox(Sample::finishZero)); }\n" +
            "    static class SwappedBase<A, B> { final A first; final B second; SwappedBase(final A a, final B b) { first = a; second = b; } }\n" +
            "    static final class SwappedBox<A, B> extends SwappedBase<B, A> { SwappedBox(final A a, final B b) { super(b, a); } }\n" +
            "    static <R> SwappedBox<R, List<String>> adaptSwapped(final Supplier<R> s) { return new SwappedBox<>(s.get(), Collections.emptyList()); }\n" +
            "    static <R extends List<?>> R unwrapSwapped(final SwappedBase<R, ?> b) { return b.first; }\n" +
            "    static List<String> wrappedSwappedFinish() { return unwrapSwapped(adaptSwapped(Sample::finishZero)); }\n" +
            "    static Function<Object, ? super Number> superNumberFn() { return Integer.class::cast; }\n" +
            "    static <T> List<T> listOf(final T[] xs) { return Collections.emptyList(); }\n" +
            "    static int arrayAdapted() { final Object o = Sample.<String[], List<String>>adapt(Sample::listOf); return o == null ? 0 : 1; }\n" +
            "    public static String run() {\n" +
            "        fieldObjectFn = String.class::cast;\n" +
            "        final Map<String, String> m = toMap(Collections.singletonMap(\"k\", \"v\"));\n" +
            "        final List<String> l = filterNodes(Arrays.asList(\"a\", 1), String.class);\n" +
            "        final List<String> localUnmod = l.stream().collect(Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList));\n" +
            "        final String[] arr = toArray(localUnmod);\n" +
            "        final List<String> mb = mapBlock(localUnmod);\n" +
            "        final List<String> msb = mapSingleBlock(localUnmod);\n" +
            "        return m.get(\"k\") + l + arr.length + mb.size() + msb.size() + useObjectFn(String.class::cast) + useSuperObjectFn(String.class::cast) + nestedSupplier().get().apply(\"g\") + new ObjectHolder(String.class::cast).value + returnObjectFn().apply(\"b\") + fieldObjectFn.apply(\"d\") + returnWildcardListFn().apply(\"c\").size() + useWildcardListFn(Collections::singletonList) + wrappedFinish().size() + wrappedFinishZero().size() + wrappedPairFinish().size() + wrappedSwappedFinish().size() + (wrappedBoxFinish() == null ? 0 : 1) + superNumberFn().apply(1) + arrayAdapted();\n" +
            "    }\n" +
            "}\n";

        final String code = assertRoundTripsOf(
            source,
            "-g",
            "--merge-variables",
            "--simplify-member-references",
            "--stretch-lines",
            "--compiler-target", "1.7");

        assertFalse(code, code.contains("->"));
        assertFalse(code, code.contains("::"));
    }
}
