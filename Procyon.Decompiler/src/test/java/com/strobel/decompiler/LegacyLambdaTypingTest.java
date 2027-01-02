package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** How the anonymous classes which replace lambdas for a compiler target without them are typed. */
public class LegacyLambdaTypingTest extends RoundTripSupport {
    /** What receives a functional object states its type arguments, and a raw one is made up for by a cast. */
    @Test
    public void typesFunctionalObjectsAsWhatReceivesThem() throws Exception {
        assertRoundTripsOf(
            "import java.security.SecureRandom;\n"
            + "import java.util.*;\n"
            + "import java.util.concurrent.locks.*;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    private static final Supplier<Random> STRONG;\n"
            + "    private Supplier<Lock> lock;\n"
            + "    static {\n"
            + "        STRONG = () -> new SecureRandom();\n"
            + "    }\n"
            + "    void setLock(final Supplier<Lock> supplier) {\n"
            + "        lock = supplier;\n"
            + "    }\n"
            + "    static Set<String> sorted(final List<String> values) {\n"
            + "        return values.stream().map(v -> v.trim()).collect(Collectors.toCollection(LinkedHashSet::new));\n"
            + "    }\n"
            + "    static String joined(final List<?> values) {\n"
            + "        final String result = values.stream().map(Object::toString).collect(Collectors.joining(\" \"));\n"
            + "        return result;\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Sample sample = new Sample();\n"
            + "        final ReentrantLock reentrant = new ReentrantLock();\n"
            + "        sample.setLock(() -> reentrant);\n"
            + "        return \"\" + (STRONG.get() != null) + (sample.lock.get() == reentrant)\n"
            + "            + sorted(Arrays.asList(\" b\", \"a \", \"b\")) + joined(Arrays.asList(1, 2));\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** An instance method which the decompiler does not find is still invoked on the first parameter. */
    @Test
    public void invokesAnUnfoundInstanceMethodOnItsReceiver() throws Exception {
        final File compiled = compile(
            "compiled",
            "-g",
            "public class Sample {\n"
            + "    public static Object run() {\n"
            + "        final java.util.function.Function<Lib, String> name = Lib::name;\n"
            + "        return name.apply(new Lib());\n"
            + "    }\n"
            + "}\n"
            + "class Lib {\n"
            + "    String name() { return \"lib\"; }\n"
            + "}\n"
        );
        final File alone = new File(folder.newFolder("alone"), "Sample.class");

        Files.copy(new File(compiled, "Sample.class").toPath(), alone.toPath());

        final String code = decompile("--compiler-target", "1.7", alone.getAbsolutePath());

        assertTrue(code, code.contains(".name();"));
    }

    /** The erased receiver descriptor must not wipe out the stream's generic entry type. */
    @Test
    public void preservesGenericUnboundReceiversWhenRewritingMethodReferences() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.stream.*;\n"
            + "public class Sample {\n"
            + "    static Map<String, String> reverse(Map<String, String> map) {\n"
            + "        return Collections.unmodifiableMap(map.entrySet().stream()\n"
            + "            .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey)));\n"
            + "    }\n"
            + "    public static String run() { return reverse(Collections.singletonMap(\"a\", \"b\")).toString(); }\n"
            + "}\n",
            "-g", "--compiler-target", "1.7");
    }

    /** Returns, throws clauses and type arguments which the synthetic method of a lambda no longer states. */
    @Test
    public void restoresTheTypesWhichALambdaBodyLost() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<A, B, T extends Throwable> { void run(A a, B b) throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<Long, Integer, T> action, final long n) throws T {\n"
            + "        action.run(n, 1);\n"
            + "    }\n"
            + "    static void pause(final Object lock, final long n) throws InterruptedException {\n"
            + "        perform((a, b) -> Thread.sleep(a + b), n);\n"
            + "    }\n"
            + "    static <T> T[] copy(final T[] source, final Supplier<T[]> allocator) {\n"
            + "        final T[] result = allocator.get();\n"
            + "        System.arraycopy(source, 0, result, 0, source.length);\n"
            + "        return result;\n"
            + "    }\n"
            + "    @SuppressWarnings(\"unchecked\")\n"
            + "    static <T> T[] grow(final T[] array) {\n"
            + "        return copy(array, () -> (T[]) java.lang.reflect.Array.newInstance(array.getClass().getComponentType(), array.length + 1));\n"
            + "    }\n"
            + "    static final ThreadLocal<Set<java.lang.reflect.Type>> VISITING = ThreadLocal.withInitial(HashSet::new);\n"
            + "    static <T> T[] make(final Class<T> type, final int n) {\n"
            + "        return (T[]) java.lang.reflect.Array.newInstance(type, n);\n"
            + "    }\n"
            + "    static <T> T fill(final T source, final Supplier<T> allocator) {\n"
            + "        return allocator.get();\n"
            + "    }\n"
            + "    static <T> T[] resize(final T[] array, final Class<T> type) {\n"
            + "        return fill(array, () -> make(type, array.length + 2));\n"
            + "    }\n"
            + "    static final class Joined<A, R> {\n"
            + "        final Supplier<A> supplier;\n"
            + "        final Function<A, R> finisher;\n"
            + "        Joined(final Supplier<A> supplier, final Function<A, R> finisher) { this.supplier = supplier; this.finisher = finisher; }\n"
            + "        R get() { return finisher.apply(supplier.get()); }\n"
            + "    }\n"
            + "    static Joined<?, String> joined() {\n"
            + "        return new Joined<>(() -> new StringJoiner(\"+\"), StringJoiner::toString);\n"
            + "    }\n"
            + "    static Map<String, String> reverse(final Map<String, String> map) {\n"
            + "        return Collections.unmodifiableMap(map.entrySet().stream().collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey)));\n"
            + "    }\n"
            + "    static Collector<Object, ?, String> joining() {\n"
            + "        return Collector.of(() -> new StringJoiner(\",\"), (t, u) -> t.add(String.valueOf(u)), StringJoiner::merge, StringJoiner::toString);\n"
            + "    }\n"
            + "    static <E> int sum(final Iterable<E> iterable, final ToIntFunction<E> function) {\n"
            + "        int s = 0;\n"
            + "        for (final E e : iterable) s += function.applyAsInt(e);\n"
            + "        return s;\n"
            + "    }\n"
            + "    static <E> int sizes(final Iterable<? extends Collection<E>> iterable) {\n"
            + "        return sum(iterable, Collection::size);\n"
            + "    }\n"
            + "    static final class Faces<T> implements Iterator<T> {\n"
            + "        private final Function<? super String, T> fn;\n"
            + "        private boolean done;\n"
            + "        Faces(final Function<? super String, T> fn) { this.fn = fn; }\n"
            + "        public boolean hasNext() { return !done; }\n"
            + "        public T next() { done = true; return fn.apply(\"face\"); }\n"
            + "    }\n"
            + "    static Iterator<String> faces() { return new Faces<String>(Function.identity()); }\n"
            + "    static <T> Iterable<T> mapped(final Function<String, T> fn) { return () -> new Faces<T>(fn); }\n"
            + "    static int total(final int n) {\n"
            + "        final int[] wrapper = new int[1];\n"
            + "        IntStream.range(0, n).forEach(i -> wrapper[0] += i);\n"
            + "        return wrapper[0];\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        try {\n"
            + "            pause(null, 0);\n"
            + "        } catch (final InterruptedException e) {\n"
            + "            throw new IllegalStateException(e);\n"
            + "        }\n"
            + "        return grow(new String[] {\"a\"}).length + \" \" + VISITING.get().size() + reverse(Collections.singletonMap(\"k\", \"v\"))\n"
            + "            + Stream.of((Object) 1, 2).collect(joining()) + sizes(Collections.<List<Integer>>singletonList(Arrays.asList(1, 2))) + faces().next() + resize(new String[0], String.class).length + joined().get()\n"
            + "            + mapped(s -> s.length()).iterator().next() + total(4);\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A receiver of a super bound and an erased array both need the cast which the reference implied. */
    @Test
    public void castsWhatMethodReferencesPassOn() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "import java.nio.file.*;\n"
            + "import java.nio.file.attribute.*;\n"
            + "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface IOConsumer<T> { void accept(T t) throws IOException; }\n"
            + "    interface IOTri<A, B, C, R> { R apply(A a, B b, C c) throws IOException; }\n"
            + "    static <T> void with(final IOConsumer<T> consumer, final T value) {\n"
            + "        try { consumer.accept(value); } catch (final IOException e) { throw new UncheckedIOException(e); }\n"
            + "    }\n"
            + "    static <A, B, C, R> R uncheck(final IOTri<A, B, C, R> f, final A a, final B b, final C c) {\n"
            + "        try { return f.apply(a, b, c); } catch (final IOException e) { throw new UncheckedIOException(e); }\n"
            + "    }\n"
            + "    static <A extends BasicFileAttributes> A attributes(final Path path, final Class<A> type, final LinkOption... options) {\n"
            + "        return uncheck(Files::readAttributes, path, type, options);\n"
            + "    }\n"
            + "    static final class Source<T> {\n"
            + "        private final T value;\n"
            + "        Source(final T value) { this.value = value; }\n"
            + "        void each(final IOConsumer<IOConsumer<? super T>> sink, final Consumer<? super T> action) {\n"
            + "            with(sink, action::accept);\n"
            + "        }\n"
            + "    }\n"
            + "    static <K, V, E> void put(final Map<K, V> map, final Iterable<? extends E> elements, final Function<E, K> key, final Function<E, V> value) {\n"
            + "        for (final E e : elements) map.put(key.apply(e), value.apply(e));\n"
            + "    }\n"
            + "    static <K, V> void put(final Map<K, V> map, final Iterable<? extends V> elements, final Function<V, K> key) {\n"
            + "        put(map, elements, key, Function.<V>identity());\n"
            + "    }\n"
            + "    static <K, V, E> void put(final SortedMap<K, V> map, final Iterable<? extends E> elements, final Function<E, K> key, final Function<E, V> value) {\n"
            + "        for (final E e : elements) map.put(key.apply(e), value.apply(e));\n"
            + "    }\n"
            + "    static <K, V> void put(final SortedMap<K, V> map, final Iterable<? extends V> elements, final Function<V, K> key) {\n"
            + "        put(map, elements, key, Function.<V>identity());\n"
            + "    }\n"
            + "    static <T> T[] copy(final List<T> list, final Class<T> type) {\n"
            + "        final Object[] array = (Object[]) java.lang.reflect.Array.newInstance(type, list.size());\n"
            + "        return list.toArray((T[]) array);\n"
            + "    }\n"
            + "    static final Collection EMPTY = Collections.emptyList();\n"
            + "    static <T> T[] none(final T[] a) {\n"
            + "        return (T[]) EMPTY.toArray(a);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final SortedMap<Integer, String> map = new TreeMap<>();\n"
            + "        put(map, Arrays.asList(\"a\", \"bb\"), String::length);\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        new Source<String>(\"x\").each(c -> c.accept(\"y\"), b::append);\n"
            + "        return \"\" + map + copy(Arrays.asList(\"c\"), String.class).length + none(new String[0]).length + b\n"
            + "            + attributes(Paths.get(\".\"), BasicFileAttributes.class).isDirectory();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** Private constructors, silent throws clauses and creations passed on are typed like any other. */
    @Test
    public void typesWhatPrivateConstructorsAndSilentThrowsTake() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { void run(StringBuilder b) throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<T> action, final StringBuilder b) throws T {\n"
            + "        action.run(b);\n"
            + "    }\n"
            + "    static String quiet() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        perform(s -> s.append(\"q\"), b);\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "    static final class Joined<A, R> {\n"
            + "        private final Supplier<A> supplier;\n"
            + "        private final Function<A, R> finisher;\n"
            + "        private Joined(final Supplier<A> supplier, final Function<A, R> finisher) { this.supplier = supplier; this.finisher = finisher; }\n"
            + "        R get() { return finisher.apply(supplier.get()); }\n"
            + "    }\n"
            + "    static Joined<?, String> joined() {\n"
            + "        return new Joined<>(() -> new StringJoiner(\"+\", \"[\", \"]\"), StringJoiner::toString);\n"
            + "    }\n"
            + "    static final ThreadLocal<Set<CharSequence>> SEEN = ThreadLocal.withInitial(() -> Collections.newSetFromMap(new IdentityHashMap<>()));\n"
            + "    public static String run() {\n"
            + "        return quiet() + joined().get() + SEEN.get().size();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /**
     * Without {@code var}, a member which an anonymous class adds is reached through a local class.  The fixture is
     * compiled with {@code --release 11} from a variable declared {@code var} and initialized with
     * {@code new Object() { int value; }}.
     */
    @Test
    public void declaresALocalClassWhereVarIsMissing() throws Exception {
        final File compiled = folder.newFolder("varmember");

        for (final String name : new String[] { "Sample", "Sample$1" }) {
            Files.copy(getClass().getResourceAsStream("/class/varmember/" + name + ".class"),
                       new File(compiled, name + ".class").toPath());
        }

        final File sources = folder.newFolder("varmember-sources");

        decompile("--compiler-target", "1.8", "-o", sources.getAbsolutePath(), new File(compiled, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), "UTF-8");

        assertTrue(code, !code.contains("var "));
        assertEquals(code, "10", run(compile("varmember-recompiled", "-g", code)));
    }

    /** A factory returning a lambda which captures nothing gives equal results each time. */
    @Test
    public void givesEqualInstancesFromAFactory() throws Exception {
        assertRoundTripsOf(
            "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Op<T> extends Function<T, T> {\n"
            + "        static <T> Op<T> identity() { return t -> t; }\n"
            + "    }\n"
            + "    static Supplier<String> empty() { return String::new; }\n"
            + "    static Supplier<String> named(final String n) { return () -> n; }\n"
            + "    public static String run() {\n"
            + "        return \"\" + Op.identity().equals(Op.identity()) + (Op.identity().hashCode() == Op.identity().hashCode())\n"
            + "            + empty().equals(empty()) + named(\"a\").equals(named(\"a\")) + Op.<String>identity().apply(\"x\") + Op.identity().equals(empty());\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A throws clause which no single declared exception can stand for is given no checked exception. */
    @Test
    public void givesAThrowsVariableNoCheckedExceptionWhereNoneIsNamed() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { String run() throws T; }\n"
            + "    static <T extends Throwable> String perform(final Action<T> action) throws T {\n"
            + "        return action.run();\n"
            + "    }\n"
            + "    static final String INITIAL = perform(() -> \"i\");\n"
            + "    static String several() throws IOException, InterruptedException {\n"
            + "        return perform(() -> \"s\");\n"
            + "    }\n"
            + "    static String one() throws IOException {\n"
            + "        return perform(() -> \"o\");\n"
            + "    }\n"
            + "    static <T> T[] same(final List<T> list, final T[] array) {\n"
            + "        return list.toArray(array);\n"
            + "    }\n"
            + "    static <T> T[] again(final List<T> list, final T[] array) {\n"
            + "        return same(list, array);\n"
            + "    }\n"
            + "    static Supplier<List<String>> strings() {\n"
            + "        final int size = 1;\n"
            + "        return () -> new ArrayList<String>(size);\n"
            + "    }\n"
            + "    static Supplier<Map<Object, Object>> objects(final int size) {\n"
            + "        return () -> new HashMap<Object, Object>(size);\n"
            + "    }\n"
            + "    static <T> Supplier<List<T>> list(final int size) {\n"
            + "        return () -> new ArrayList<T>(size);\n"
            + "    }\n"
            + "    static Function<Object, String> cast() {\n"
            + "        return o -> (String) o;\n"
            + "    }\n"
            + "    static <A> A give(final Supplier<A> supplier) {\n"
            + "        return supplier.get();\n"
            + "    }\n"
            + "    static <A> List<A> repeat(final A value, final Supplier<A> supplier) {\n"
            + "        return Arrays.asList(value, supplier.get());\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Map<Object, Object> source = new LinkedHashMap<Object, Object>();\n"
            + "        source.put(\"k\", \"v\");\n"
            + "        final Map<Object, Object> copy = source.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));\n"
            + "        final List<List<String>> lists = new ArrayList<List<String>>();\n"
            + "        lists.add(Arrays.asList(\"a\", \"b\"));\n"
            + "        final String sizes = \"\" + lists.stream().map(List::size).collect(Collectors.toList())\n"
            + "            + lists.stream().collect(Collectors.toMap(l -> l.get(0), List::size));\n"
            + "        String thrown = \"\";\n"
            + "        try {\n"
            + "            thrown = several() + one();\n"
            + "        } catch (final IOException e) {\n"
            + "            thrown = \"x\";\n"
            + "        } catch (final InterruptedException e) {\n"
            + "            thrown = \"y\";\n"
            + "        }\n"
            + "        final Number number = give(() -> Integer.valueOf(3));\n"
            + "        final List<CharSequence> repeated = repeat((CharSequence) \"r\", () -> \"s\");\n"
            + "        return INITIAL + thrown + again(Arrays.asList(\"z\"), new String[0]).length + strings().get() + objects(2).get()\n"
            + "            + Sample.<String>list(1).get() + cast().apply(\"c\") + number + repeated + copy + sizes;\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A catch clause around a call with a generic throws clause needs what the callback throws. */
    @Test
    public void typesAThrowsVariableByWhatTheCallbackThrows() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { void run(StringBuilder b) throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<T> action, final StringBuilder b) throws T {\n"
            + "        action.run(b);\n"
            + "    }\n"
            + "    static void bad(final StringBuilder b) throws Throwable {\n"
            + "        throw new Throwable(\"bad\");\n"
            + "    }\n"
            + "    static void read(final StringBuilder b) throws IOException {\n"
            + "        throw new FileNotFoundException(\"missing\");\n"
            + "    }\n"
            + "    static String caught() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        try {\n"
            + "            perform(x -> bad(x), b);\n"
            + "        } catch (final Throwable e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(Sample::read, b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(x -> {\n"
            + "                x.append('-');\n"
            + "                read(x);\n"
            + "            }, b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        perform(x -> {\n"
            + "            try {\n"
            + "                read(x);\n"
            + "            } catch (final IOException e) {\n"
            + "                x.append(\"inner\");\n"
            + "            }\n"
            + "        }, b);\n"
            + "        try {\n"
            + "            perform(x -> {\n"
            + "                if (x.length() > 1000) {\n"
            + "                    throw new EOFException();\n"
            + "                }\n"
            + "                throw new FileNotFoundException(\"thrown\");\n"
            + "            }, b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        try {\n"
            + "            Sample.<IOException>perform(x -> x.append('!'), b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return caught();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** What a callback throws is what leaves it: not what it catches itself, nor what is unchecked. */
    @Test
    public void leavesAsideWhatACallbackDoesNotThrowOnwards() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "import java.util.concurrent.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { void run(StringBuilder b) throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<T> action, final StringBuilder b) throws T {\n"
            + "        action.run(b);\n"
            + "    }\n"
            + "    static class Source {\n"
            + "        Source() throws FileNotFoundException {\n"
            + "        }\n"
            + "        static void unchecked(final StringBuilder b) throws IllegalStateException {\n"
            + "            b.append('u');\n"
            + "        }\n"
            + "        static void linked(final StringBuilder b) throws LinkageError {\n"
            + "            b.append('l');\n"
            + "        }\n"
            + "    }\n"
            + "    static <X extends Exception> void generic(final StringBuilder b, final X x) throws X {\n"
            + "        perform(y -> {\n"
            + "            if (y.length() < 0) {\n"
            + "                throw x;\n"
            + "            }\n"
            + "            y.append('g');\n"
            + "        }, b);\n"
            + "    }\n"
            + "    static void two(final StringBuilder b) throws IOException, InterruptedException {\n"
            + "        perform(y -> y.append('t'), b);\n"
            + "        perform(Source::unchecked, b);\n"
            + "        perform(Source::linked, b);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        try {\n"
            + "            perform(x -> {\n"
            + "                if (x.length() > 1000) {\n"
            + "                    throw new TimeoutException();\n"
            + "                }\n"
            + "                throw new FileNotFoundException(\"mixed\");\n"
            + "            }, b);\n"
            + "        } catch (final Exception e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(x -> new Source(), b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            perform((Action<IOException>) x -> {\n"
            + "                final Callable<String> inner = () -> {\n"
            + "                    throw new InterruptedException();\n"
            + "                };\n"
            + "                final Object nested = new Object() {\n"
            + "                    void fail() throws InterruptedException {\n"
            + "                        throw new InterruptedException();\n"
            + "                    }\n"
            + "                };\n"
            + "                try {\n"
            + "                    throw new FileNotFoundException(\"swallowed\");\n"
            + "                } catch (final RuntimeException e) {\n"
            + "                    x.append(\"no\");\n"
            + "                } catch (final IOException e) {\n"
            + "                    x.append(e.getMessage());\n"
            + "                }\n"
            + "                x.append(inner != null && nested != null);\n"
            + "            }, b);\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            Sample.<IOException>perform(x -> x.append('!'), b);\n"
            + "        } catch (final RuntimeException e) {\n"
            + "            b.append(\"never\");\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(x -> x.append('?'), b);\n"
            + "        } catch (final RuntimeException e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            generic(b, new Exception());\n"
            + "            two(b);\n"
            + "        } catch (final Exception e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "    static Sample unused;\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** Factory lambdas, broad catch clauses and wildcard results are each rewritten as their context allows. */
    @Test
    public void rewritesLambdasUnderBroadCatchesAndWildcardResults() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { void run(StringBuilder b) throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<T> action, final StringBuilder b) throws T {\n"
            + "        action.run(b);\n"
            + "    }\n"
            + "    interface Equality { boolean equals(String a, String b); }\n"
            + "    interface Hasher { int hashCode(String s); }\n"
            + "    static Equality equality() {\n"
            + "        return (a, b) -> a.length() == b.length();\n"
            + "    }\n"
            + "    static Hasher hasher() {\n"
            + "        return s -> s.length();\n"
            + "    }\n"
            + "    static Supplier<List<?>> anything(final int size) {\n"
            + "        return () -> new ArrayList<Object>(size);\n"
            + "    }\n"
            + "    static Supplier<Map<?, Object>> mixed(final int size) {\n"
            + "        return () -> new HashMap<Object, Object>(size);\n"
            + "    }\n"
            + "    static String finalize(final String s) {\n"
            + "        return s + \";\";\n"
            + "    }\n"
            + "    static String clone(final String s) {\n"
            + "        return s + \",\";\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        try {\n"
            + "            perform(x -> x.append('a'), b);\n"
            + "        } catch (final Exception e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(x -> x.append('b'), b);\n"
            + "        } catch (final Throwable e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        try {\n"
            + "            perform(x -> {\n"
            + "                try {\n"
            + "                    if (x.length() > 1000) {\n"
            + "                        throw new FileNotFoundException();\n"
            + "                    }\n"
            + "                    if (x.length() < 100) {\n"
            + "                        throw new InterruptedException(\"escapes\");\n"
            + "                    }\n"
            + "                } catch (final FileNotFoundException e) {\n"
            + "                    x.append(\"never\");\n"
            + "                } finally {\n"
            + "                    x.append('c');\n"
            + "                }\n"
            + "            }, b);\n"
            + "        } catch (final InterruptedException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        final Supplier<String> named = () -> finalize(\"f\") + clone(\"c\");\n"
            + "        final List<Iterator<Object>> iterators = new ArrayList<Iterator<Object>>();\n"
            + "        final List<Object> items = new ArrayList<Object>();\n"
            + "        items.add(\"n\");\n"
            + "        iterators.add(items.iterator());\n"
            + "        return b.toString() + equality().equals(\"ab\", \"cd\") + hasher().hashCode(\"xyz\") + anything(1).get() + mixed(1).get()\n"
            + "            + named.get() + iterators.stream().map(Iterator::next).collect(java.util.stream.Collectors.toList());\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A local class of the source and one made for an anonymous object are placed in the same method. */
    @Test
    public void placesALocalClassBesideOneMadeForAnAnonymousObject() throws Exception {
        final File compiled = folder.newFolder("varlocals");

        for (final String name : new String[] { "Sample", "Sample$1", "Sample$1ObjectType", "Sample$1Other", "Sample$2" }) {
            Files.copy(getClass().getResourceAsStream("/class/varlocals/" + name + ".class"),
                       new File(compiled, name + ".class").toPath());
        }

        final File sources = folder.newFolder("varlocals-sources");

        decompile("--compiler-target", "1.8", "-o", sources.getAbsolutePath(), new File(compiled, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), "UTF-8");

        assertTrue(code, code.contains("class Other") && code.contains("class ObjectType"));
        // The name made for the anonymous object steps aside for the class which the source declares.
        assertTrue(code, code.contains("class ObjectType2"));
    }

    /** A sibling argument, an overload or a catch clause each limit what a rewritten lambda may be typed with. */
    @Test
    public void keepsTheTypesWhichTheSurroundingsOfALambdaAllow() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static <T> String consume(T a, T b, Consumer<T> c) {\n"
            + "        c.accept(a);\n"
            + "        c.accept(b);\n"
            + "        return \";\";\n"
            + "    }\n"
            + "    static <T> String one(T a, Consumer<T> c) {\n"
            + "        c.accept(a);\n"
            + "        return \".\";\n"
            + "    }\n"
            + "    static Object val() {\n"
            + "        return Integer.valueOf(7);\n"
            + "    }\n"
            + "    static List<String> wrap(List<Object> in) {\n"
            + "        return Arrays.asList(\"objects\" + in.size());\n"
            + "    }\n"
            + "    static List<String> wrap(ArrayList<String> in) {\n"
            + "        return Arrays.asList(\"strings\");\n"
            + "    }\n"
            + "    interface Fn<A, T> {\n"
            + "        T apply(A receiver, T value);\n"
            + "    }\n"
            + "    static class Box<X> {\n"
            + "        final X x;\n"
            + "        Box(X x) {\n"
            + "            this.x = x;\n"
            + "        }\n"
            + "        X get(Object value) {\n"
            + "            return x;\n"
            + "        }\n"
            + "    }\n"
            + "    static <A, T> T call(Fn<A, T> fn, A a, T t) {\n"
            + "        return fn.apply(a, t);\n"
            + "    }\n"
            + "    static <T> T apply(Function<List<String>, T> f, Iterable<? extends List<String>> unused) {\n"
            + "        return f.apply(new ArrayList<String>());\n"
            + "    }\n"
            + "    interface Action<T extends Throwable> {\n"
            + "        void run() throws T;\n"
            + "    }\n"
            + "    static <T extends Throwable> void run(Action<T> a) throws T {\n"
            + "        a.run();\n"
            + "    }\n"
            + "    static void thrower(StringBuilder b) throws Throwable {\n"
            + "        try {\n"
            + "            Sample.<Throwable>run(() -> {\n"
            + "                throw new IOException(\"io\");\n"
            + "            });\n"
            + "        } catch (InterruptedException e) {\n"
            + "            b.append(\"never\");\n"
            + "        } catch (IOException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        b.append(consume(\"s\", val(), x -> b.append(x)));\n"
            + "        b.append(one(null, x -> b.append(x)));\n"
            + "        b.append(one(5, x -> b.append(x)));\n"
            + "        final Supplier<List<String>> wrapped = () -> wrap(new ArrayList<Object>());\n"
            + "        b.append(wrapped.get());\n"
            + "        final Object got = call(Box::get, new Box<String>(\"boxed\"), (Object) \"v\");\n"
            + "        b.append(got);\n"
            + "        final Iterable<? extends List<String>> i = new ArrayList<List<String>>();\n"
            + "        b.append(1 + apply(l -> 42, i));\n"
            + "        try {\n"
            + "            thrower(b);\n"
            + "        } catch (Throwable e) {\n"
            + "            b.append(\"never\");\n"
            + "        }\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A constructor or an initializer of a local class answers to its own throws clause, not to what surrounds it. */
    @Test
    public void narrowsAThrowsVariableInAConstructorOfALocalClass() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Action<T extends Throwable> { void run() throws T; }\n"
            + "    static <T extends Throwable> void perform(final Action<T> a) throws T {\n"
            + "        a.run();\n"
            + "    }\n"
            + "    static String nested() throws Throwable {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        class Local {\n"
            + "            Local() throws IOException {\n"
            + "                perform(() -> {\n"
            + "                    throw new FileNotFoundException(\"ctor\");\n"
            + "                });\n"
            + "            }\n"
            + "        }\n"
            + "        try {\n"
            + "            new Local();\n"
            + "        } catch (final IOException e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        try {\n"
            + "            class Caught {\n"
            + "                Caught() throws IOException {\n"
            + "                    perform(() -> {\n"
            + "                        throw new EOFException(\"caught\");\n"
            + "                    });\n"
            + "                }\n"
            + "\n"
            + "                final int size;\n"
            + "                {\n"
            + "                    perform(() -> b.append('i'));\n"
            + "                    size = 1;\n"
            + "                }\n"
            + "            }\n"
            + "            new Caught();\n"
            + "        } catch (final Throwable e) {\n"
            + "            b.append(e.getMessage());\n"
            + "        }\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        try {\n"
            + "            return nested();\n"
            + "        } catch (final Throwable e) {\n"
            + "            return \"x\";\n"
            + "        }\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** An inherited overload is one too: the type arguments of a creation still have to tell them apart. */
    @Test
    public void keepsCreationTypesWhichSelectAnInheritedOverload() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static class Base {\n"
            + "        static List<String> wrap(ArrayList<String> in) {\n"
            + "            return Arrays.asList(\"strings\");\n"
            + "        }\n"
            + "    }\n"
            + "    static class Sub extends Base {\n"
            + "        static List<String> wrap(List<Object> in) {\n"
            + "            return Arrays.asList(\"objects\" + in.size());\n"
            + "        }\n"
            + "        static Supplier<List<String>> wrapped() {\n"
            + "            return () -> wrap(new ArrayList<Object>());\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return \"\" + Sub.wrapped().get();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A method which is not inherited, or not visible, is no overload of another. */
    @Test
    public void countsOnlyTheMethodsWhichACallCanChoose() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static class Other {\n"
            + "        static class Base {\n"
            + "            private static List<String> wrap(ArrayList<String> in) {\n"
            + "                return Arrays.asList(\"hidden\");\n"
            + "            }\n"
            + "        }\n"
            + "        static class Sub extends Base {\n"
            + "            static <T> List<T> wrap(List<T> in) {\n"
            + "                return in;\n"
            + "            }\n"
            + "            static Supplier<List<String>> wrapped() {\n"
            + "                return () -> wrap(new ArrayList<String>());\n"
            + "            }\n"
            + "        }\n"
            + "    }\n"
            + "    static class Parent {\n"
            + "        static List<String> pick(List<Object> in) {\n"
            + "            return Arrays.asList(\"objects\" + in.size());\n"
            + "        }\n"
            + "    }\n"
            + "    static class Child extends Parent {\n"
            + "        static List<String> pick(ArrayList<String> in) {\n"
            + "            return Arrays.asList(\"strings\");\n"
            + "        }\n"
            + "    }\n"
            + "    static Supplier<List<String>> picked() {\n"
            + "        return () -> Child.pick(new ArrayList<Object>());\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return \"\" + Other.Sub.wrapped().get() + picked().get();\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** A class cannot be declared among the initializers of a loop, so it goes before the loop. */
    @Test
    public void declaresALocalClassBeforeTheLoopWhichStartsWithIt() throws Exception {
        final File compiled = folder.newFolder("varloop");

        for (final String name : new String[] { "Sample", "Sample$1", "Sample$2" }) {
            Files.copy(getClass().getResourceAsStream("/class/varloop/" + name + ".class"),
                       new File(compiled, name + ".class").toPath());
        }

        final File sources = folder.newFolder("varloop-sources");

        decompile("--compiler-target", "1.8", "-o", sources.getAbsolutePath(), new File(compiled, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), "UTF-8");

        assertTrue(code, code.contains("class ObjectType") && !code.contains("for (class"));
    }
}
