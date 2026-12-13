package com.strobel.decompiler;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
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
     * The type variable of an enclosing class is not one of the arguments of the inner class.  The output does
     * not compile yet, as it names the inner type without the arguments of the outer one.
     */
    @Test
    public void keepsTheCastOfWhatAnInnerClassReturnsOfItsOuterVariables() throws Exception {
        final File classes = compile("outer-variables", "-g",
            "public class Sample {\n" +
            "    static class Outer<T, U> {\n" +
            "        U value;\n" +
            "        class Inner<V> { U get() { return value; } }\n" +
            "    }\n" +
            "    static String read(Outer<Integer, Object>.Inner<Integer> inner) { return (String) inner.get(); }\n" +
            "}\n");

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, code.contains("(String)inner.get()"));
    }
}
