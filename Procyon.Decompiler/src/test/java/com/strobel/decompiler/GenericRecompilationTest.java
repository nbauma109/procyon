package com.strobel.decompiler;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

public class GenericRecompilationTest extends RoundTripSupport {
    /** javac reaches the private members of a nested class through accessors, which name raw types. */
    @Test
    public void addsNoCastForTheAccessorsOfPrivateMembers() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Node<K extends Comparable<K>> {\n" +
            "        private final K key; private Node<K> next;\n" +
            "        Node(K key) { this.key = key; }\n" +
            "        private Node<K> getNext() { return next; }\n" +
            "        private void setNext(Node<K> node) { next = node; }\n" +
            "    }\n" +
            "    static <K extends Comparable<K>> String keys(K first, K second) {\n" +
            "        Node<K> node = new Node<K>(first);\n" +
            "        Node<K> other = new Node<K>(second);\n" +
            "        if (node.getNext() == null) node.setNext(other);\n" +
            "        return \"\" + node.key + node.getNext().key;\n" +
            "    }\n" +
            "    public static String run() { return keys(\"a\", \"b\"); }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("<Comparable>"));
    }

    /** javac rethrows what the body can throw, here a capture, unless the value is cast as in the original. */
    @Test
    public void castsARethrownExceptionToTheDeclaredTypeVariable() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Supplier<E extends Exception> { String get() throws E; }\n" +
            "    static class Caller<E extends Exception> {\n" +
            "        private final Supplier<? extends Exception> supplier;\n" +
            "        Caller(Supplier<? extends Exception> supplier) { this.supplier = supplier; }\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        String call() throws E {\n" +
            "            try { return supplier.get(); }\n" +
            "            catch (Exception e) { throw (E) e; }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        try { return new Caller<Exception>(() -> { throw new java.io.IOException(\"x\"); }).call(); }\n" +
            "        catch (Exception e) { return e.getMessage(); }\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("throw (E)"));
    }

    /** A handler around the throw takes the value as it is: javac would find it unreachable after a cast. */
    @Test
    public void addsNoCastToAThrowWhichALocalHandlerTakes() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.io.IOException;\n" +
            "public class Sample {\n" +
            "    static <E extends Exception> String handle() throws E {\n" +
            "        String result = \"\";\n" +
            "        try { throw new IOException(\"specific\"); }\n" +
            "        catch (IOException e) { result += e.getMessage(); }\n" +
            "        try { throw new IOException(\" general\"); }\n" +
            "        catch (Exception e) { result += e.getMessage(); }\n" +
            "        return result;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        try { return Sample.<RuntimeException>handle(); }\n" +
            "        catch (RuntimeException e) { return \"failed\"; }\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(E)"));
    }

    /** javac only sees the erasure of a member of a raw receiver, whatever the cast of its result suggests. */
    @Test
    public void keepsTheCastsOfWhatRawReceiversReturn() throws Exception {
        for (final String release : new String[] { "1.6", "1.8" }) {
            compilerOptions.clear();
            compilerOptions.addAll(Arrays.asList("-source", release, "-target", release));
            assertRoundTripsOf(
                "import java.util.*;\n" +
                "public class Sample {\n" +
                "    static final Map values = new HashMap();\n" +
                "    static String names(Set set) {\n" +
                "        String result = \"\";\n" +
                "        for (Iterator it = set.iterator(); it.hasNext();) {\n" +
                "            final String name = (String) it.next();\n" +
                "            result += name.length();\n" +
                "        }\n" +
                "        final Class type = (Class) values.get(\"x\");\n" +
                "        return result + type;\n" +
                "    }\n" +
                "    public static String run() {\n" +
                "        values.put(\"x\", String.class);\n" +
                "        return names(Collections.singleton(\"abc\"));\n" +
                "    }\n" +
                "}\n",
                "-g");
        }
    }

    /** Before Java 7, javac does not cast a reference to a primitive type. */
    @Test
    public void unboxesAnObjectForOldClassFiles() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));

        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int number(Object value) { return ((Integer) value).intValue(); }\n" +
            "    static boolean flag(Object value) { return ((Boolean) value).booleanValue(); }\n" +
            "    public static String run() { return \"\" + number(Integer.valueOf(3)) + flag(Boolean.TRUE); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("intValue()") && code.contains("booleanValue()"));
    }

    /** Where the types are known, the casts stay away and the loops are written as such. */
    @Test
    public void addsNoCastWhereTheTypesAreKnown() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static <T> T first(List<T> list) { return list.get(0); }\n" +
            "    public static String run() {\n" +
            "        List<String> list = new ArrayList<String>(Arrays.asList(\"ab\", \"c\"));\n" +
            "        String result = first(list) + list.get(1) + first(list).length();\n" +
            "        for (String name : list) { result += name.length(); }\n" +
            "        Set raw = Collections.singleton(\"d\");\n" +
            "        for (Object item : raw) { result += item.hashCode(); }\n" +
            "        return result;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(String)"));
        assertTrue(code, code.contains("for (final String name : list)") && code.contains("for (final Object item : raw)"));
    }

    /** javac rejects a cast between clashing type arguments, which the source made through the raw type. */
    @Test
    public void castsThroughTheRawTypeWhereTypeArgumentsClash() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface Factory<T> { T create(); }\n" +
            "    static <T> Factory<T> factory(final T value) { return () -> value; }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static <O> List<O> create() {\n" +
            "        final Factory<List<O>> factory = (Factory<List<O>>) (Factory) factory(new ArrayList<Object>());\n" +
            "        return factory.create();\n" +
            "    }\n" +
            "    public static String run() { return \"\" + Sample.<String>create(); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("(Factory<List<O>>)(Factory)"));
    }

    /** The delegating constructor passes the enclosing instance on, which the source does not show. */
    @Test
    public void hidesTheOuterInstanceOfADelegatingConstructor() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    int base = 10;\n" +
            "    private class Field {\n" +
            "        final long total;\n" +
            "        Field(String name, long n) { this(name, n, false); }\n" +
            "        Field(String name, long n, boolean flag) { total = n + base + name.length() + (flag ? 1 : 0); }\n" +
            "    }\n" +
            "    public static String run() { return \"\" + new Sample().new Field(\"ab\", 1L).total; }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("this(name, n, false);"));
    }

    /** A map of objects only gives objects back, and a class with an iterator need not be Iterable. */
    @Test
    public void keepsTheCastsAndLoopsWhichObjectsAndPlainIteratorsNeed() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Words { Iterator<String> iterator() { return Arrays.asList(\"ab\", \"c\").iterator(); } }\n" +
            "    static Integer get(HashMap<Object, Object> map) { return (Integer) map.get(\"x\"); }\n" +
            "    public static String run() {\n" +
            "        HashMap<Object, Object> map = new HashMap<Object, Object>();\n" +
            "        map.put(\"x\", 7);\n" +
            "        String result = \"\" + get(map);\n" +
            "        for (Iterator<String> it = new Words().iterator(); it.hasNext();) {\n" +
            "            String word = it.next();\n" +
            "            result += word;\n" +
            "        }\n" +
            "        return result;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /**
     * The type variable of an enclosing class is not one of the arguments of the inner class, and the inner
     * type must keep the arguments of the enclosing class so it compiles.
     */
    @Test
    public void keepsTheCastOfWhatAnInnerClassReturnsOfItsOuterVariables() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Outer<T, U> {\n" +
            "        U value;\n" +
            "        class Inner<V> { U get() { return value; } }\n" +
            "    }\n" +
            "    static String read(Outer<Integer, Object>.Inner<Integer> inner) {\n" +
            "        return inner == null ? \"null\" : (String) inner.get();\n" +
            "    }\n" +
            "    public static String run() { return read(null); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("(String)inner.get()"));
        assertTrue(code, code.contains("Outer<Integer, Object>.Inner<Integer>"));
    }

    /** When a generic constructor's type argument is unbounded, fall back to the parameter's upper bound. */
    @Test
    public void usesUpperBoundWhenInstantiatingBoundedTypeParameter() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.io.*;\n" +
            "public class Sample {\n" +
            "    static class Sink<T extends Appendable> extends OutputStream {\n" +
            "        final T out;\n" +
            "        Sink(T out) { this.out = out; }\n" +
            "        public void write(int b) {}\n" +
            "    }\n" +
            "    static int count(OutputStream s) { return s == null ? 0 : 1; }\n" +
            "    public static String run() {\n" +
            "        Appendable sb = new StringBuilder();\n" +
            "        return \"\" + count(new Sink<>(sb));\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("new Sink<Appendable>(sb)"));
    }

    /** Distinct branches of a ternary expression keep their inferred type arguments when both satisfy the target type. */
    @Test
    public void preservesDistinctBranchTypesInTernaryMatchingExpectedType() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static Map<String, Integer> create(boolean ordered) {\n" +
            "        return ordered ? new TreeMap<>(String.CASE_INSENSITIVE_ORDER) : new LinkedHashMap<>();\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Map<String, Integer> m = create(true);\n" +
            "        m.put(\"a\", 1);\n" +
            "        return \"\" + m.get(\"A\");\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER)"));
    }

    /** A ternary returning a subtype or null keeps the subtype when lowered to an anonymous class. */
    @Test
    public void keepsMoreSpecificTernaryBranchTypeInLoweredLambda() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface Supplier<T extends CharSequence> { T get(); }\n" +
            "    interface Consumer<T extends CharSequence> { void accept(T value); }\n" +
            "    static <T extends CharSequence> String use(Supplier<T> s, Consumer<T> c) {\n" +
            "        T value = s.get();\n" +
            "        c.accept(value);\n" +
            "        return \"\" + value;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Iterator<String> it = Arrays.asList(\"ok\").iterator();\n" +
            "        return use(() -> it.hasNext() ? it.next() : null, s -> s.length());\n" +
            "    }\n" +
            "}\n",
            "-g",
            "--compiler-target", "1.7");

        assertTrue(code, code.contains("Supplier<String>"));
    }

    /** Try-with-resources inside a lambda wrapped by another try-catch must still decompile cleanly. */
    @Test
    public void decompilesTryWithResourcesInsideLambda() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    public static String run() {\n" +
            "        final List<String> out = new ArrayList<>();\n" +
            "        Arrays.asList(\"a\").forEach(s -> {\n" +
            "            try {\n" +
            "                try (Scanner sc = new Scanner(s)) {\n" +
            "                    if (sc.hasNext()) out.add(sc.next());\n" +
            "                }\n" +
            "            } catch (IllegalStateException e) {\n" +
            "                throw new IllegalStateException(e);\n" +
            "            }\n" +
            "        });\n" +
            "        return \"\" + out;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("try ("));
    }

    /** Generated array/index temporaries inside a lambda must not be stripped by outer Inlining. */
    @Test
    public void preservesGeneratedTemporariesInLambda() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    static int[] arr() { return new int[] { 1, 2 }; }\n" +
            "    static int idx() { return 1; }\n" +
            "    public static String run() {\n" +
            "        final IntSupplier s = () -> arr()[idx()] += 4;\n" +
            "        return \"\" + s.getAsInt();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("arr[idx] += 4"));
    }

    /** Inlining a synthetic accessor for a bounded generic method must not insert a raw-bound cast. */
    @Test
    public void avoidsRawBoundCastWhenInliningGenericAccessor() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface Item<T extends Item<T>> { T duplicate(); }\n" +
            "    static final class ConcreteItem implements Item<ConcreteItem> {\n" +
            "        public ConcreteItem duplicate() { return this; }\n" +
            "        public String toString() { return \"ok\"; }\n" +
            "    }\n" +
            "    private static <T extends Item<T>> List<T> copy(List<T> items) {\n" +
            "        List<T> out = new ArrayList<>();\n" +
            "        for (T item : items) out.add(item.duplicate());\n" +
            "        return out;\n" +
            "    }\n" +
            "    static final class Nested {\n" +
            "        List<ConcreteItem> copyAll(List<ConcreteItem> items) { return copy(items); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return new Nested().copyAll(Arrays.asList(new ConcreteItem())).toString();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, !code.contains("(List<Item>)"));
    }

    /** Generic method inference must extract type arguments from parameterized supertypes of non-generic arguments. */
    @Test
    public void infersGenericMethodArgumentsFromParameterizedSupertypeOfArgument() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Visitor<R, P> { R visit(P p); }\n" +
            "    static class BaseVisitor<R, P> implements Visitor<R, P> { public R visit(P p) { return null; } }\n" +
            "    static final class StringVisitor extends BaseVisitor<String, Integer> {\n" +
            "        public String visit(Integer p) { return \"v:\" + p; }\n" +
            "    }\n" +
            "    static <R, P> R accept(Visitor<R, P> v, P p) { return v.visit(p); }\n" +
            "    public static String run() {\n" +
            "        accept(new StringVisitor(), 1);\n" +
            "        return accept(new BaseVisitor<String, Void>() {\n" +
            "            public String visit(Void p) { return \"ok\"; }\n" +
            "        }, null);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, !code.contains("Visitor<Object,"));
    }

    /** Hoisted loop variables must not be declared before a lambda whose parameter has the same name. */
    @Test
    public void avoidsShadowingLambdaParameterWithHoistedLoopVariable() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    public static String run() {\n" +
            "        final List<String> items = Arrays.asList(\"a\", \"b\");\n" +
            "        final StringBuilder sb = new StringBuilder();\n" +
            "        items.forEach(item -> sb.append(item));\n" +
            "        boolean first = true;\n" +
            "        for (final String item : items) {\n" +
            "            if (!first) sb.append(',');\n" +
            "            sb.append(item);\n" +
            "            first = false;\n" +
            "        }\n" +
            "        return sb.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("forEach("));
    }

    /** Java 9/10 $closeResource try-with-resources patterns must be rewritten to try-with-resources. */
    @Test
    public void decompilesCloseResourceTryWithResources() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.io.*;\n" +
            "public class Sample {\n" +
            "    private static void $closeResource(final Throwable x0, final AutoCloseable x1) {\n" +
            "        try {\n" +
            "            if (x0 != null) {\n" +
            "                try { x1.close(); } catch (Throwable t) { x0.addSuppressed(t); }\n" +
            "            } else {\n" +
            "                x1.close();\n" +
            "            }\n" +
            "        } catch (Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    public static String run() throws Exception {\n" +
            "        final StringBuilder sb = new StringBuilder();\n" +
            "        final StringReader r = new StringReader(\"ok\");\n" +
            "        Throwable x0 = null;\n" +
            "        try {\n" +
            "            sb.append((char) r.read()).append((char) r.read());\n" +
            "        } catch (Throwable t) {\n" +
            "            x0 = t;\n" +
            "            throw t;\n" +
            "        } finally {\n" +
            "            $closeResource(x0, r);\n" +
            "        }\n" +
            "        return sb.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("try ("));
    }

    /** A boolean branch in an arithmetic conditional expression must be converted to numeric (1 : 0). */
    @Test
    public void convertsBooleanBranchInNumericConditionalExpression() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int cmp(final long a, final long b) {\n" +
            "        return a < b ? -1 : (a != b ? 1 : 0);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return cmp(1L, 2L) + \",\" + cmp(2L, 2L) + \",\" + cmp(3L, 2L);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("? -1 :"));
    }

    /** Generic method inference must extract type arguments from wildcard bounds. */
    @Test
    public void infersGenericMethodArgumentFromWildcardBound() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static <T> T first(final List<? extends T> list) {\n" +
            "        return list.get(0);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return String.valueOf(first(Arrays.asList(\"ok\")).length());\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("length()"));
    }
}
