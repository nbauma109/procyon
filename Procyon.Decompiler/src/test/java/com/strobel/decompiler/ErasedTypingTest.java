package com.strobel.decompiler;

import org.junit.Test;

/** The types and casts which generic code needs although the bytecode, erased, records none of them. */
public class ErasedTypingTest extends RoundTripSupport {
    /** An argument which erasure needed no check for still needs a cast in source. */
    @Test
    public void castsTheArgumentsWhichErasureLeftUnmarked() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.Function;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static <T extends Comparable<T>> int compare(final T a, final T b) { return a.compareTo(b); }\n"
            + "    @SuppressWarnings(\"unchecked\")\n"
            + "    static <T extends Comparable<T>> int look(final Object data, final Object other) {\n"
            + "        return compare((T) data, (T) other);\n"
            + "    }\n"
            + "    static class Decorator<E> {\n"
            + "        final Collection<E> all;\n"
            + "        Decorator(final Collection<E> all) { this.all = all; }\n"
            + "    }\n"
            + "    static class Bounded<E> extends Decorator<E> {\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        Bounded(final List<? extends E> list) { super((List<E>) list); }\n"
            + "    }\n"
            + "    static class Defaulted<K, V> {\n"
            + "        final Map<K, V> map = new HashMap<K, V>();\n"
            + "        final Function<? super K, ? extends V> value;\n"
            + "        Defaulted(final Function<? super K, ? extends V> value) { this.value = value; }\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        V get(final Object key) { return map.containsKey(key) ? map.get(key) : value.apply((K) key); }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return \"\" + look(\"a\", \"b\") + new Bounded<Object>(Arrays.asList(\"x\")).all + new Defaulted<String, String>(s -> s + \"!\").get(\"k\");\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** The variables of the classes and methods around an anonymous class are in scope within it. */
    @Test
    public void namesTheVariablesAroundAnAnonymousClass() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.Function;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static final class Mapping<I, O> implements Iterator<O> {\n"
            + "        private final Iterator<? extends I> source;\n"
            + "        private final Function<? super I, ? extends O> function;\n"
            + "        Mapping(final Iterator<? extends I> source, final Function<? super I, ? extends O> function) {\n"
            + "            this.source = source;\n"
            + "            this.function = function;\n"
            + "        }\n"
            + "        public boolean hasNext() { return source.hasNext(); }\n"
            + "        public O next() { return function.apply(source.next()); }\n"
            + "    }\n"
            + "    static class Multi<K, V> {\n"
            + "        final Map<K, List<V>> map = new LinkedHashMap<K, List<V>>();\n"
            + "        Iterable<Iterator<String>> views() {\n"
            + "            return new Iterable<Iterator<String>>() {\n"
            + "                public Iterator<Iterator<String>> iterator() {\n"
            + "                    final Iterator<K> keys = map.keySet().iterator();\n"
            + "                    return new Iterator<Iterator<String>>() {\n"
            + "                        public boolean hasNext() { return keys.hasNext(); }\n"
            + "                        public Iterator<String> next() {\n"
            + "                            final K key = keys.next();\n"
            + "                            final Function<V, String> text = input -> key + \"=\" + input;\n"
            + "                            return new Mapping<V, String>(map.get(key).iterator(), text);\n"
            + "                        }\n"
            + "                    };\n"
            + "                }\n"
            + "            };\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Multi<String, Integer> multi = new Multi<String, Integer>();\n"
            + "        multi.map.put(\"a\", Arrays.asList(1, 2));\n"
            + "        final StringBuilder s = new StringBuilder();\n"
            + "        for (final Iterator<String> i : multi.views()) {\n"
            + "            while (i.hasNext()) {\n"
            + "                s.append(i.next());\n"
            + "            }\n"
            + "        }\n"
            + "        return s.toString();\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** What a raw receiver holds is iterated as objects, and a class literal may need to be raw. */
    @Test
    public void castsWhatARawReceiverAndAClassLiteralHide() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static class Chain<E> {\n"
            + "        final Queue<E> queue = new LinkedList<E>();\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        void add(final Object other) {\n"
            + "            if (other instanceof Chain) {\n"
            + "                for (final E e : ((Chain<? extends E>) other).queue) {\n"
            + "                    queue.add(e);\n"
            + "                }\n"
            + "            }\n"
            + "        }\n"
            + "    }\n"
            + "    static class Decorator<K, V> {\n"
            + "        protected transient Map<K, V> map;\n"
            + "        Decorator(final Map<K, V> map) { this.map = map; }\n"
            + "        protected Map<K, V> decorated() { return map; }\n"
            + "    }\n"
            + "    static class Multi<K, V> extends Decorator<K, Object> {\n"
            + "        Multi() { super(new HashMap<K, Object>()); }\n"
            + "        @Override\n"
            + "        protected Map<K, Object> decorated() { return super.decorated(); }\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        Collection<V> collection(final Object key) { return (Collection<V>) decorated().get(key); }\n"
            + "    }\n"
            + "    static class Keys<K, V> extends Decorator<List<? extends K>, V> {\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        Keys(final Map<K, V> map) {\n"
            + "            super((Map<List<? extends K>, V>) (Map<?, ?>) map);\n"
            + "            this.map = (Map<List<? extends K>, V>) (Map<?, ?>) map;\n"
            + "        }\n"
            + "    }\n"
            + "    interface Factory<T> { T create(); }\n"
            + "    static class Reflect<T> implements Factory<T> {\n"
            + "        final Class<T> type;\n"
            + "        Reflect(final Class<T> type) { this.type = type; }\n"
            + "        public T create() {\n"
            + "            try { return type.newInstance(); } catch (final Exception e) { throw new RuntimeException(e); }\n"
            + "        }\n"
            + "    }\n"
            + "    static <V, C extends Collection<V>> C make(final Map<String, ? super C> map, final Class<C> type) {\n"
            + "        return new Reflect<C>(type).create();\n"
            + "    }\n"
            + "    @SuppressWarnings({\"unchecked\", \"rawtypes\"})\n"
            + "    static <V> Collection<V> list(final Map<String, ? super Collection<V>> map) {\n"
            + "        return make(map, (Class) ArrayList.class);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Chain<String> a = new Chain<String>();\n"
            + "        a.queue.add(\"x\");\n"
            + "        final Chain<String> b = new Chain<String>();\n"
            + "        b.add(a);\n"
            + "        final Multi<String, String> multi = new Multi<String, String>();\n"
            + "        final Keys<String, String> keys = new Keys<String, String>(new HashMap<String, String>());\n"
            + "        return \"\" + b.queue + multi.collection(\"k\") + keys.map.size() + list(new HashMap<String, Object>()).size();\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** Fields inherited by a class hold what its extends clause says, and a callee's variables say nothing here. */
    @Test
    public void typesInheritedMembersAsTheClassExtendsItsParent() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static class Decorator<K, V> {\n"
            + "        transient Map<K, V> map;\n"
            + "        Decorator() { }\n"
            + "        Decorator(final Map<K, V> map) { this.map = map; }\n"
            + "        protected Map<K, V> decorated() { return map; }\n"
            + "    }\n"
            + "    static class Keys<K, V> extends Decorator<List<? extends K>, V> {\n"
            + "        Keys(final HashMap<List<? extends K>, V> map) {\n"
            + "            super(map);\n"
            + "            this.map = map;\n"
            + "        }\n"
            + "    }\n"
            + "    interface Getter<V> { Object get(Object key); }\n"
            + "    static class Multi<K, V> extends Decorator<K, Object> implements Getter<V> {\n"
            + "        Multi() { super(new HashMap<K, Object>()); }\n"
            + "        public Object get(final Object key) { return decorated().get(key); }\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        public Collection<V> collection(final Object key) { return (Collection<V>) decorated().get(key); }\n"
            + "    }\n"
            + "    interface Factory<T> { T create(); }\n"
            + "    static class Reflect<T> implements Factory<T> {\n"
            + "        final Class<T> type;\n"
            + "        Reflect(final Class<T> type) { this.type = type; }\n"
            + "        public T create() {\n"
            + "            try { return type.newInstance(); } catch (final Exception e) { throw new RuntimeException(e); }\n"
            + "        }\n"
            + "    }\n"
            + "    static class Holder<V> {\n"
            + "        final Factory<? extends Collection<V>> factory;\n"
            + "        <C extends Collection<V>> Holder(final Factory<C> factory) { this.factory = factory; }\n"
            + "    }\n"
            + "    static <V, C extends Collection<V>> Holder<V> hold(final Class<C> type) {\n"
            + "        return new Holder<V>(new Reflect<C>(type));\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Keys<String, String> keys = new Keys<String, String>(new HashMap<List<? extends String>, String>());\n"
            + "        final Multi<String, String> multi = new Multi<String, String>();\n"
            + "        return \"\" + keys.map.size() + multi.collection(\"k\") + Sample.<String, ArrayList<String>>hold((Class) ArrayList.class).factory.create();\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** What is used as the result of an inherited method cannot choose what the class extends its parent with. */
    @Test
    public void keepsTheCastOfAValueInheritedAsAnObject() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static class Decorator<K, V> {\n"
            + "        transient Map<K, V> map;\n"
            + "        Decorator() { }\n"
            + "        Decorator(final Map<K, V> map) { this.map = map; }\n"
            + "        protected Map<K, V> decorated() { return map; }\n"
            + "    }\n"
            + "    static class Keys<K, V> extends Decorator<List<? extends K>, V> {\n"
            + "        Keys(final HashMap<List<? extends K>, V> map) {\n"
            + "            super(map);\n"
            + "            this.map = map;\n"
            + "        }\n"
            + "    }\n"
            + "    interface Getter<V> { Object get(Object key); }\n"
            + "    static class Multi<K, V> extends Decorator<K, Object> {\n"
            + "        Multi() { super(new HashMap<K, Object>()); }\n"
            + "        @SuppressWarnings(\"unchecked\")\n"
            + "        public Collection<V> collection(final Object key) { return (Collection<V>) decorated().get(key); }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Keys<String, String> keys = new Keys<String, String>(new HashMap<List<? extends String>, String>());\n"
            + "        final Multi<String, String> multi = new Multi<String, String>();\n"
            + "        return \"\" + keys.map.size() + multi.collection(\"k\");\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** What a generic factory without arguments returns is inferred from the call, and says nothing of its variables. */
    @Test
    public void keepsACallOfOverloadsUnambiguous() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Transformer<I, O> { O transform(I input); }\n"
            + "    static <I> Transformer<I, I> nop() {\n"
            + "        return new Transformer<I, I>() { public I transform(final I input) { return input; } };\n"
            + "    }\n"
            + "    interface MultiMap<K, V> extends Map<K, Object> { }\n"
            + "    static final class Multi<K, V> extends HashMap<K, Object> implements MultiMap<K, V> { }\n"
            + "    static <K, V, E> void populate(final Map<K, V> map, final Iterable<? extends E> elements, final Transformer<E, K> key, final Transformer<E, V> value) {\n"
            + "        for (final E e : elements) map.put(key.transform(e), value.transform(e));\n"
            + "    }\n"
            + "    static <K, V> void populate(final Map<K, V> map, final Iterable<? extends V> elements, final Transformer<V, K> key) {\n"
            + "        populate(map, elements, key, Sample.<V>nop());\n"
            + "    }\n"
            + "    static <K, V, E> void populate(final MultiMap<K, V> map, final Iterable<? extends E> elements, final Transformer<E, K> key, final Transformer<E, V> value) {\n"
            + "        for (final E e : elements) map.put(key.transform(e), value.transform(e));\n"
            + "    }\n"
            + "    static <K, V> void populate(final MultiMap<K, V> map, final Iterable<? extends V> elements, final Transformer<V, K> key) {\n"
            + "        populate(map, elements, key, Sample.<V>nop());\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Multi<Integer, String> map = new Multi<Integer, String>();\n"
            + "        populate(map, Arrays.asList(\"a\", \"bb\"), new Transformer<String, Integer>() {\n"
            + "            public Integer transform(final String s) { return s.length(); }\n"
            + "        });\n"
            + "        return \"\" + map;\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** Without debug information, a value read before a call stays before it, and a parameter does not hide a capture. */
    @Test
    public void keepsTheOrderAndNamesWithoutDebugInformation() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static int read(final List<String> in) { final int n = in.size(); in.clear(); return n; }\n"
            + "    static boolean shortRead(final List<String> in) {\n"
            + "        final int expected = in.size();\n"
            + "        final int read = read(in);\n"
            + "        return read < expected;\n"
            + "    }\n"
            + "    static abstract class Visitor {\n"
            + "        final String root;\n"
            + "        Visitor(final String root) { this.root = root; }\n"
            + "        abstract String visit(String path);\n"
            + "    }\n"
            + "    static String relative(final String directory) {\n"
            + "        return new Visitor(directory) {\n"
            + "            String visit(final String path) { return path.substring(directory.length()); }\n"
            + "        }.visit(\"/a/b\");\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return \"\" + shortRead(new ArrayList<String>(Arrays.asList(\"a\"))) + relative(\"/a\");\n"
            + "    }\n"
            + "}\n",
            "-g:none");
    }

    /** A read of the heap stays before a call, or a constructor, which may change what it reads. */
    @Test
    public void readsTheHeapBeforeWhatMayChangeIt() throws Exception {
        assertRoundTripsOf(
            "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static int[] cells = {1};\n"
            + "    static int counter = 1;\n"
            + "    static final class Clearer {\n"
            + "        Clearer() {\n"
            + "            cells[0] = 9;\n"
            + "            counter = 9;\n"
            + "        }\n"
            + "    }\n"
            + "    static int clear() {\n"
            + "        cells[0] = 7;\n"
            + "        counter = 7;\n"
            + "        return 0;\n"
            + "    }\n"
            + "    static String two(Object first, int second) {\n"
            + "        return \"\" + second;\n"
            + "    }\n"
            + "    static String order() {\n"
            + "        counter = 1;\n"
            + "        cells[0] = 1;\n"
            + "        final int field = counter;\n"
            + "        final String a = two(clear(), field);\n"
            + "        counter = 1;\n"
            + "        final int cell = cells[0];\n"
            + "        final String b = two(new Clearer(), cell);\n"
            + "        return a + b;\n"
            + "    }\n"
            + "    static class Both {\n"
            + "        final String made;\n"
            + "        private Both(Integer number) {\n"
            + "            made = \"n\" + number;\n"
            + "        }\n"
            + "        private Both(Function<String, String> f) {\n"
            + "            made = f.apply(\"f\");\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Runnable r = () -> new Both(x -> x + x).made.length();\n"
            + "        return order() + new Both(x -> x + x).made + new Both(3).made;\n"
            + "    }\n"
            + "}\n",
            "-g:none",
            "--compiler-target", "1.7");
    }
}
