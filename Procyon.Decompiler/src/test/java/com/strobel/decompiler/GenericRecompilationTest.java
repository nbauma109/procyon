package com.strobel.decompiler;

import java.io.InputStream;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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

    /** Only synthetic Java 9/10 $closeResource helpers are rewritten to try-with-resources. */
    @Test
    public void decompilesCloseResourceTryWithResources() throws Exception {
        final String source =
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
            "}\n";

        final String preserved = assertRoundTripsOf(source, "-g");
        assertFalse(preserved, preserved.contains("try ("));

        final String name = String.valueOf(System.nanoTime());
        final File original = compile(name + "-synthetic", "-g", source);
        final File classFile = new File(original, "Sample.class");
        final byte[] bytes = Files.readAllBytes(classFile.toPath());
        markMethodSynthetic(bytes, "$closeResource");
        Files.write(classFile.toPath(), bytes);

        final File sources = folder.newFolder(name + "-synthetic-sources");
        decompile("-o", sources.getAbsolutePath(), classFile.getAbsolutePath());
        final String rewritten = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(rewritten, rewritten.contains("try ("));
        final File recompiled = compile(name + "-synthetic-recompiled", "-g", rewritten);
        assertEquals("ok", run(recompiled));

        final String badHelperSource =
            "import java.io.*;\n" +
            "public class Sample {\n" +
            "    private static void $closeResource(final Throwable x0, final AutoCloseable x1) {\n" +
            "        try { x1.close(); } catch (Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    public static String run() throws Exception {\n" +
            "        final StringReader r = new StringReader(\"ok\");\n" +
            "        Throwable x0 = null;\n" +
            "        try {\n" +
            "            return String.valueOf((char) r.read()) + (char) r.read();\n" +
            "        } catch (Throwable t) {\n" +
            "            x0 = t;\n" +
            "            throw t;\n" +
            "        } finally {\n" +
            "            if (r != null) { $closeResource(x0, r); }\n" +
            "        }\n" +
            "    }\n" +
            "}\n";
        final File badDir = compile(name + "-bad-helper", "-g", badHelperSource);
        final File badClass = new File(badDir, "Sample.class");
        final byte[] badBytes = Files.readAllBytes(badClass.toPath());
        markMethodSynthetic(badBytes, "$closeResource");
        Files.write(badClass.toPath(), badBytes);
        final File badSources = folder.newFolder(name + "-bad-helper-sources");
        decompile("-o", badSources.getAbsolutePath(), badClass.getAbsolutePath());
        final String badDecompiled = new String(Files.readAllBytes(new File(badSources, "Sample.java").toPath()), StandardCharsets.UTF_8);
        assertFalse(badDecompiled, badDecompiled.contains("try ("));
    }

    private static void markMethodSynthetic(final byte[] classBytes, final String methodName) throws Exception {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            in.readInt(); // magic
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            final int cpCount = in.readUnsignedShort();
            int targetCpIndex = -1;
            for (int i = 1; i < cpCount; i++) {
                final int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1: { // Utf8
                        final String s = in.readUTF();
                        if (methodName.equals(s)) {
                            targetCpIndex = i;
                        }
                        break;
                    }
                    case 3: case 4: case 9: case 10: case 11: case 12: case 18:
                        in.skipBytes(4);
                        break;
                    case 5: case 6:
                        in.skipBytes(8);
                        i++;
                        break;
                    case 7: case 8: case 16:
                        in.skipBytes(2);
                        break;
                    case 15:
                        in.skipBytes(3);
                        break;
                    default:
                        throw new IllegalStateException("Unexpected constant pool tag: " + tag);
                }
            }
            in.skipBytes(6); // access_flags, this_class, super_class
            final int interfacesCount = in.readUnsignedShort();
            in.skipBytes(interfacesCount * 2);
            final int fieldsCount = in.readUnsignedShort();
            for (int i = 0; i < fieldsCount; i++) {
                in.skipBytes(6);
                skipAttributes(in);
            }
            final int methodsCount = in.readUnsignedShort();
            for (int i = 0; i < methodsCount; i++) {
                final int flagsOffset = classBytes.length - in.available();
                final int flags = in.readUnsignedShort();
                final int nameIndex = in.readUnsignedShort();
                in.readUnsignedShort(); // descriptor_index
                if (nameIndex == targetCpIndex) {
                    final int updated = flags | 0x1000; // ACC_SYNTHETIC
                    classBytes[flagsOffset] = (byte) (updated >>> 8);
                    classBytes[flagsOffset + 1] = (byte) updated;
                    return;
                }
                skipAttributes(in);
            }
        }
        throw new IllegalStateException("Method not found: " + methodName);
    }

    private static void skipAttributes(final DataInputStream in) throws Exception {
        final int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            in.skipBytes(2);
            final int len = in.readInt();
            in.skipBytes(len);
        }
    }

    /** A boolean branch in an arithmetic conditional expression must be converted to numeric (1 : 0). */
    @Test
    public void convertsBooleanBranchInNumericConditionalExpression() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int cmp(final long a, final long b) {\n" +
            "        return a < b ? -1 : (a != b ? 1 : 0);\n" +
            "    }\n" +
            "    static int cmpTrue(final long a, final long b) {\n" +
            "        return a < 0L ? (b > 0L ? 1 : 0) : -1;\n" +
            "    }\n" +
            "    static int pick(final boolean cond, final boolean flag) {\n" +
            "        return cond ? (flag ? 1 : 0) : -1;\n" +
            "    }\n" +
            "    static Object boxedPick(final boolean cond, final Boolean b, final Integer n) {\n" +
            "        return cond ? b : n;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return cmp(1L, 2L) + \",\" + cmp(2L, 2L) + \",\" + cmpTrue(-1L, 1L) + \",\" + pick(true, true) + \",\" + pick(false, false)\n" +
            "            + \",\" + boxedPick(true, Boolean.TRUE, 42) + \",\" + boxedPick(true, null, 42);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("? -1 :"));
        assertFalse(code, code.contains("b ? 1 : 0"));
    }

    /** A switch section ending in an if/else whose branches both leave must not retain a trailing break. */
    @Test
    public void removesUnreachableBreakAfterAbruptIfElseInSwitch() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int handle(final String tag, final boolean flag, final boolean ok) {\n" +
            "        int res = 0;\n" +
            "        switch (tag) {\n" +
            "            case \"form\":\n" +
            "                if (flag) {\n" +
            "                    if (!ok) return -1;\n" +
            "                    res = 1;\n" +
            "                } else {\n" +
            "                    if (!ok) return -2;\n" +
            "                    res = 2;\n" +
            "                }\n" +
            "                break;\n" +
            "            case \"p\":\n" +
            "                res = 3;\n" +
            "                break;\n" +
            "        }\n" +
            "        return res;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return handle(\"form\", true, true) + \",\" + handle(\"form\", false, true) + \",\" + handle(\"p\", false, true);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("case \"form\":"));
    }

    /** A backward goto to a label nested inside an earlier loop must not be rewritten into an infinite outer loop. */
    @Test
    public void inlinesAbruptTailForBackwardGotoToNestedLoopLabel() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String parse(final String s, final boolean trim) {\n" +
            "        int i = 0;\n" +
            "        StringBuilder sb = new StringBuilder();\n" +
            "        String kind;\n" +
            "        while (true) {\n" +
            "            if (i >= s.length()) { kind = \"EOF\"; break; }\n" +
            "            char ch = s.charAt(i);\n" +
            "            if (ch == '\\n') { kind = \"EOR\"; break; }\n" +
            "            if (ch == ',') { kind = \"TOK\"; break; }\n" +
            "            sb.append(ch);\n" +
            "            i++;\n" +
            "        }\n" +
            "        if (trim) sb.append('!');\n" +
            "        return kind + \":\" + sb;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return parse(\"ab\\nc\", true) + \"|\" + parse(\"xy,z\", false) + \"|\" + parse(\"end\", true);\n" +
            "    }\n" +
            "}\n",
            "-g",
            "--merge-variables",
            "--simplify-member-references",
            "--stretch-lines",
            "--compiler-target", "1.7");

        assertTrue(code, code.contains("return kind"));
    }

    /** A cast from {@code List<A>} to {@code List<? extends B>} where A is not a subtype of B must go through raw {@code List}. */
    @Test
    public void castsThroughRawTypeWhenWildcardUpperBoundClashes() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings({\"unchecked\", \"rawtypes\"})\n" +
            "    static int find(final List<String> items, final StringBuilder key) {\n" +
            "        final Comparator<Object> cmp = new Comparator<Object>() {\n" +
            "            @Override public int compare(final Object a, final Object b) {\n" +
            "                return a.toString().compareTo(b.toString());\n" +
            "            }\n" +
            "        };\n" +
            "        return Collections.binarySearch((List) items, key, cmp);\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        return find(Arrays.asList(\"a\", \"b\", \"c\"), new StringBuilder(\"b\"));\n" +
            "    }\n" +
            "}\n",
            "-g",
            "--compiler-target", "1.7");

        assertTrue(code, code.contains("binarySearch"));
    }

    /** An unreachable statement after an abrupt try-catch must be removed so javac accepts the output. */
    @Test
    public void removesUnreachableReturnAfterAbruptTryCatch() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.net.*;\n" +
            "public class Sample {\n" +
            "    static String locate(final String s) {\n" +
            "        if (!s.startsWith(\"http://\") && !s.startsWith(\"https://\") && !s.startsWith(\"ftp://\")) {\n" +
            "            return \"file:\" + s;\n" +
            "        }\n" +
            "        try {\n" +
            "            return new URI(s).toString();\n" +
            "        } catch (final URISyntaxException e) {\n" +
            "            throw new IllegalArgumentException(e);\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return locate(\"a.txt\") + \"|\" + locate(\"http://example.com\");\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("URISyntaxException"));
    }

    /** An assert inside a {@code while (true)} loop nested in an {@code if/else} must not leave a dangling label or {@code $assertionsDisabled}. */
    @Test
    public void decompilesAssertInsideWhileTrueLoop() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int walk(int n, final boolean descend) {\n" +
            "        int sum = 0;\n" +
            "        while (n > 0) {\n" +
            "            if (descend && n > 2) {\n" +
            "                n -= 2;\n" +
            "                sum += 10;\n" +
            "            } else {\n" +
            "                while (true) {\n" +
            "                    assert n > 0;\n" +
            "                    if (n % 2 == 0) {\n" +
            "                        n /= 2;\n" +
            "                    } else {\n" +
            "                        sum += n;\n" +
            "                        if (n == 1) break;\n" +
            "                        n--;\n" +
            "                    }\n" +
            "                }\n" +
            "                break;\n" +
            "            }\n" +
            "        }\n" +
            "        return sum;\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        return walk(7, true) + walk(6, false);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("$assertionsDisabled"));
    }

    /** A descriptor erases the parameter of a generic interface, and a type variable still goes there as it is. */
    @Test
    public void passesTypeVariablesToGenericInterfacesInLambdasWithoutCasts() throws Exception {
        assertRoundTripsOf(
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    interface Failable<I, T extends Throwable> { void accept(I input) throws T; }\n" +
            "    interface Action<T extends Throwable> { void run() throws T; }\n" +
            "    static <T extends Throwable> void run(Action<T> action) { try { action.run(); } catch (Throwable t) { throw new RuntimeException(t); } }\n" +
            "    static <O, T extends Throwable> void accept(Failable<O, T> consumer, O object) {\n" +
            "        run(() -> consumer.accept(object));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        accept((String s) -> out.append(s), \"x\");\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A parameter declared as Object keeps the cast which selects it over another overload. */
    @Test
    public void keepsTheCastOfAnObjectOverloadForATypeVariable() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Box<X> {\n" +
            "        String take(Object o) { return \"Object\"; }\n" +
            "        String take(CharSequence c) { return \"CharSequence\"; }\n" +
            "    }\n" +
            "    static <T extends CharSequence> String test(Box<String> box, T value) { return box.take((Object) value); }\n" +
            "    public static String run() { return test(new Box<String>(), \"x\"); }\n" +
            "}\n",
            "-g");
    }

    /** Where the class of the receiver is missing, the declaration is unknown and the cast stays. */
    @Test
    public void keepsTheCastWhereTheReceiverClassIsMissing() throws Exception {
        final File classes = compile("missing-receiver", "-g",
            "public class Sample {\n" +
            "    public static class Box<X> { public void take(X x) { } }\n" +
            "    static <T> void test(Box<T> box, T value) { box.take(value); }\n" +
            "}\n");

        assertTrue(new File(classes, "Sample$Box.class").delete());

        assertTrue(decompile(new File(classes, "Sample.class").getAbsolutePath()).contains("take("));
    }

    /** A cast to Object selects the overload of a type variable, which the variable alone would not. */
    @Test
    public void keepsTheCastWhichSelectsAnOverloadOfATypeVariable() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Box<X> {\n" +
            "        String take(X x) { return \"X\"; }\n" +
            "        String take(CharSequence c) { return \"CharSequence\"; }\n" +
            "    }\n" +
            "    static <T extends CharSequence> String test(Box<Object> box, T value) { return box.take((Object) value); }\n" +
            "    public static String run() { return test(new Box<Object>(), \"x\"); }\n" +
            "}\n",
            "-g");
    }

    /** An overload which cannot take the argument does not stand in the way of dropping the cast. */
    @Test
    public void passesTypeVariablesWithoutCastsPastOverloadsWhichDoNotApply() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Failable<I, T extends Throwable> {\n" +
            "        void accept(I input) throws T;\n" +
            "        default void accept(int input) { }\n" +
            "    }\n" +
            "    interface Action<T extends Throwable> { void run() throws T; }\n" +
            "    static <T extends Throwable> void run(Action<T> action) { try { action.run(); } catch (Throwable t) { throw new RuntimeException(t); } }\n" +
            "    static <O, T extends Throwable> void accept(Failable<O, T> consumer, O object) {\n" +
            "        run(() -> consumer.accept(object));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        accept((String s) -> out.append(s), \"x\");\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** An overload with a type variable of its own competes for what the variable's bound takes. */
    @Test
    public void keepsTheCastWhichSelectsOverAnOverloadWithItsOwnTypeVariable() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Box<X> {\n" +
            "        String take(X x) { return \"X\"; }\n" +
            "        <Y extends CharSequence> String take(Y y) { return \"Y\"; }\n" +
            "    }\n" +
            "    static <T extends CharSequence> String test(Box<Object> box, T value) { return box.take((Object) value); }\n" +
            "    public static String run() { return test(new Box<Object>(), \"x\"); }\n" +
            "}\n",
            "-g");
    }

    /** An overload which takes one argument but not the other does not compete. */
    @Test
    public void passesTypeVariablesWithoutCastsPastOverloadsWhichTakeOnlyOneArgument() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Failable<I, T extends Throwable> {\n" +
            "        void accept(I input, String text) throws T;\n" +
            "        default <Y extends CharSequence> void accept(Y input, int number) { }\n" +
            "    }\n" +
            "    interface Action<T extends Throwable> { void run() throws T; }\n" +
            "    static <T extends Throwable> void run(Action<T> action) { try { action.run(); } catch (Throwable t) { throw new RuntimeException(t); } }\n" +
            "    static <O extends CharSequence, T extends Throwable> void accept(Failable<O, T> consumer, O object) {\n" +
            "        run(() -> consumer.accept(object, \"s\"));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        accept((String s, String t) -> out.append(s).append(t), \"x\");\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** What inference makes of the type arguments of another argument does not rule an overload out. */
    @Test
    public void keepsTheCastWhichSelectsOverAnOverloadNeedingInference() throws Exception {
        assertRoundTripsOf(
            "import java.util.List;\n" +
            "public class Sample {\n" +
            "    static class Box<X> {\n" +
            "        String take(X x, List<?> v) { return \"X\"; }\n" +
            "        <Y extends CharSequence, Z> String take(Y y, List<Z> v) { return \"Y\"; }\n" +
            "    }\n" +
            "    static <T extends CharSequence> String test(Box<Object> box, T value, List<String> list) { return box.take((Object) value, list); }\n" +
            "    public static String run() { return test(new Box<Object>(), \"x\", new java.util.ArrayList<String>()); }\n" +
            "}\n",
            "-g");
    }

    /** A concrete type argument which clashes rules an overload out, whatever inference does. */
    @Test
    public void passesTypeVariablesWithoutCastsPastOverloadsWithClashingTypeArguments() throws Exception {
        assertRoundTripsOf(
            "import java.util.List;\n" +
            "public class Sample {\n" +
            "    interface Failable<I, T extends Throwable> {\n" +
            "        void accept(I input, List<String> list) throws T;\n" +
            "        default void accept(CharSequence input, List<Integer> list) { }\n" +
            "    }\n" +
            "    interface Action<T extends Throwable> { void run() throws T; }\n" +
            "    static <T extends Throwable> void run(Action<T> action) { try { action.run(); } catch (Throwable t) { throw new RuntimeException(t); } }\n" +
            "    static <O extends CharSequence, T extends Throwable> void accept(Failable<O, T> consumer, O object, List<String> list) {\n" +
            "        run(() -> consumer.accept(object, list));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        accept((String s, List<String> l) -> out.append(s).append(l.size()), \"x\", new java.util.ArrayList<String>());\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** An argument whose variable has several bounds may take an overload which only the second bound allows. */
    @Test
    public void keepsTheCastWhichSelectsWhereASecondBoundTakesTheOverload() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Box<X> {\n" +
            "        String take(X x) { return \"X\"; }\n" +
            "        String take(CharSequence c) { return \"CharSequence\"; }\n" +
            "    }\n" +
            "    static <T extends Number & CharSequence> String test(Box<Object> box, T value) { return box.take((Object) value); }\n" +
            "    static class Both extends Number implements CharSequence {\n" +
            "        public int intValue() { return 1; } public long longValue() { return 1; }\n" +
            "        public float floatValue() { return 1; } public double doubleValue() { return 1; }\n" +
            "        public int length() { return 0; } public char charAt(int i) { return 'x'; }\n" +
            "        public CharSequence subSequence(int a, int b) { return this; }\n" +
            "    }\n" +
            "    public static String run() { return test(new Box<Object>(), new Both()); }\n" +
            "}\n",
            "-g");
    }

    /** An anonymous class in the body of a lambda captures the variables of the lambda as its own do. */
    @Test
    public void rewritesTheCapturesOfAnAnonymousClassInALambda() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    static Iterable<String> make(String start) {\n" +
            "        return () -> {\n" +
            "            final StringBuilder next = new StringBuilder(start);\n" +
            "            return new Iterator<String>() {\n" +
            "                public boolean hasNext() { return next.length() < 3; }\n" +
            "                public String next() { next.append('x'); return next.toString(); }\n" +
            "            };\n" +
            "        };\n" +
            "    }\n" +
            "    static Supplier<Runnable> plain(String s, StringBuilder out) {\n" +
            "        return () -> new Runnable() { public void run() { out.append(s); } };\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        for (String item : make(\"a\")) { out.append(item); break; }\n" +
            "        plain(\"b\", out).get().run();\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** An inner class which extends an inner class of its grand-outer class reaches the outer instance implicitly. */
    @Test
    public void callsTheConstructorOfAnInnerSuperclassOfTheGrandOuterClass() throws Exception {
        assertRoundTripsOf(
            "public class Sample<K> {\n" +
            "    int base = 40;\n" +
            "    class Base {\n" +
            "        final int seed;\n" +
            "        Base() { this(1); }\n" +
            "        Base(int seed) { this.seed = seed; }\n" +
            "        int value() { return seed + base; }\n" +
            "    }\n" +
            "    class Middle {\n" +
            "        class Plain extends Base { int doubled() { return value() * 2; } }\n" +
            "        class Seeded extends Base { Seeded(int seed) { super(seed); } }\n" +
            "        int plain() { return new Plain().doubled(); }\n" +
            "        int seeded() { return new Seeded(2).value(); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Sample<String> sample = new Sample<String>();\n" +
            "        return sample.new Middle().plain() + \" \" + sample.new Middle().seeded();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Two exits of a loop lead to the same loop, entered from its start: the second exit must not go back up. */
    @Test(timeout = 60000)
    public void entersALoopFromTwoExitsOfAnotherOne() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static boolean marker(Object o) { return o == null; }\n" +
            "    static void rebuild(List<Object> list, int ceil, StringBuilder out) {\n" +
            "        int size = list.size();\n" +
            "        Object entry = list.get(size - 1);\n" +
            "        int pos = size - 1;\n" +
            "        boolean skip = false;\n" +
            "        while (true) {\n" +
            "            if (pos == ceil) {\n" +
            "                skip = true;\n" +
            "                break;\n" +
            "            }\n" +
            "            entry = list.get(--pos);\n" +
            "            if (entry == null || marker(entry))\n" +
            "                break;\n" +
            "        }\n" +
            "        while (true) {\n" +
            "            if (!skip)\n" +
            "                entry = list.get(++pos);\n" +
            "            skip = false;\n" +
            "            out.append(entry).append(pos).append(';');\n" +
            "            list.set(pos, \"done\");\n" +
            "            if (pos == size - 1)\n" +
            "                break;\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        rebuild(new ArrayList<Object>(Arrays.<Object>asList(\"a\", null, \"c\")), 2, out);\n" +
            "        rebuild(new ArrayList<Object>(Arrays.<Object>asList(\"a\", \"b\", \"c\", \"d\")), 0, out);\n" +
            "        rebuild(new ArrayList<Object>(Arrays.<Object>asList(\"a\", \"b\", \"c\", \"d\")), 3, out);\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The descriptor of a recursive call names the bound of the type variables: a cast to it would not compile. */
    @Test(timeout = 60000)
    public void passesTheTypeVariablesOfAGenericMethodToItselfWithoutCasts() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    private <T extends Comparable<T>> int search(T[] array, T key, int left, int right) {\n" +
            "        if (right < left) { return -1; }\n" +
            "        int median = (left + right) >>> 1;\n" +
            "        int comp = key.compareTo(array[median]);\n" +
            "        if (comp == 0) { return median; }\n" +
            "        if (comp < 0) { return search(array, key, left, median - 1); }\n" +
            "        return search(array, key, median + 1, right);\n" +
            "    }\n" +
            "    public <T extends Comparable<T>> int find(T[] array, T key) { return search(array, key, 0, array.length - 1); }\n" +
            "    public static String run() {\n" +
            "        Sample sample = new Sample();\n" +
            "        return sample.find(new Integer[] { 1, 3, 5, 7 }, 5) + \" \" + sample.find(new String[] { \"a\", \"c\" }, \"b\");\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(Comparable"));
    }

    /** The type variable of a method which is called cannot be written in the cast of an argument, whatever surrounds it. */
    @Test(timeout = 60000)
    public void keepsTheVariablesOfTheCalleeOutOfTheCastsOfArguments() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    static <T> T first(Supplier<T> supplier) { return supplier.get(); }\n" +
            "    static <T> int size(List<? extends T> list) { return list.size(); }\n" +
            "    static <T> int length(Supplier<T>[] suppliers) { return suppliers.length; }\n" +
            "    static <T> int bound(List<? super T> list, T value) { list.add(value); return list.size(); }\n" +
            "    static String use(Supplier<String> supplier, List<String> list, Supplier<String>[] suppliers) {\n" +
            "        String text = Objects.requireNonNull(first(supplier), \"text\");\n" +
            "        return text + size(list) + length(suppliers) + bound(new ArrayList<Object>(), text);\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    public static String run() {\n" +
            "        Supplier<String>[] suppliers = (Supplier<String>[]) java.lang.reflect.Array.newInstance(Supplier.class, 2);\n" +
            "        return use(() -> \"x\", Arrays.asList(\"a\", \"b\"), suppliers);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(Supplier<T>"));
        assertFalse(code, code.contains("(List<? extends T>"));
    }

    /** The variable of an argument which another call infers is not one the method can name: the cast of the argument stays. */
    @Test(timeout = 60000)
    public void keepsTheCastOfAnArgumentTypedByAnotherGenericCall() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface SortAlgorithm {\n" +
            "        <T extends Comparable<T>> T[] sort(T[] unsorted);\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        default <T extends Comparable<T>> List<T> sort(List<T> unsorted) {\n" +
            "            return Arrays.asList(sort(unsorted.toArray((T[]) new Comparable[unsorted.size()])));\n" +
            "        }\n" +
            "    }\n" +
            "    static class Reverse implements SortAlgorithm {\n" +
            "        public <T extends Comparable<T>> T[] sort(T[] unsorted) { Arrays.sort(unsorted, Collections.reverseOrder()); return unsorted; }\n" +
            "    }\n" +
            "    public static String run() { return new Reverse().sort(Arrays.asList(3, 1, 2)).toString(); }\n" +
            "}\n",
            "-g");

        // javac 8 takes the call without the cast, which later compilers reject.
        assertTrue(code, code.contains("(T[])this.sort(unsorted.toArray("));
    }

    /** The member types of a class are not in scope in its header, nor are the ones an enclosing class inherits. */
    @Test(timeout = 60000)
    public void qualifiesTheMemberTypesWhichTheHeaderOfAClassNames() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static abstract class Connector<E extends Connector.Element<E>> {\n" +
            "        abstract static class Element<E extends Element<E>> implements Comparable<E> {\n" +
            "            public int compareTo(E other) { return 0; }\n" +
            "        }\n" +
            "    }\n" +
            "    interface Mesh<F extends Mesh.Face> {\n" +
            "        interface Face { int id(); }\n" +
            "        F first();\n" +
            "    }\n" +
            "    static abstract class Tree<N extends Tree.Node<N>> {\n" +
            "        abstract static class Node<N extends Node<N>> { String name() { return \"node\"; } }\n" +
            "    }\n" +
            "    static final class Region extends Tree<Region.RNode> {\n" +
            "        static final class RNode extends Tree.Node<RNode> { }\n" +
            "    }\n" +
            "    static abstract class Multi<K, V> {\n" +
            "        class Wrapped { V last; }\n" +
            "    }\n" +
            "    static abstract class SetMulti<K, V> extends Multi<K, V> {\n" +
            "        class WrappedSet extends Wrapped implements Iterable<V> {\n" +
            "            public java.util.Iterator<V> iterator() { return null; }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() { return new Region.RNode().name(); }\n" +
            "}\n",
            "-g");

        // An inner class of a generic owner is inherited with the type arguments of the owner.
        assertTrue(code, code.contains("WrappedSet extends Wrapped"));
        assertTrue(code, code.contains("Connector<E extends Connector.Element<E>>"));
        assertTrue(code, code.contains("Mesh<F extends Mesh.Face>"));
        assertTrue(code, code.contains("Tree<N extends Tree.Node<N>>"));
        assertTrue(code, code.contains("RNode extends Tree.Node<RNode>"));
    }

    /** A lambda parameter may not hide a local variable, which the decompiled method may declare ahead of its loop. */
    @Test(timeout = 60000)
    public void renamesALambdaParameterWhichHidesALocalVariable() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    public static int run() {\n" +
            "        final int nodes = 4;\n" +
            "        final int[] captain = new int[nodes];\n" +
            "        final List<Integer> group = new ArrayList<Integer>();\n" +
            "        for (int i = 0; i < nodes; ++i) {\n" +
            "            captain[i] = i;\n" +
            "            group.add(i);\n" +
            "        }\n" +
            "        int rounds = 0;\n" +
            "        while (rounds < nodes) {\n" +
            "            group.forEach(i -> captain[i] = captain[0] + 1 + new java.util.function.IntUnaryOperator() {\n" +
            "                public int applyAsInt(final int i) { return i * 2; }\n" +
            "            }.applyAsInt(3) + new java.util.function.IntSupplier() {\n" +
            "                public int getAsInt() { int r = i; { int i = 3; r += i; } return r; }\n" +
            "            }.getAsInt());\n" +
            "            rounds++;\n" +
            "        }\n" +
            "        return captain[nodes - 1];\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("forEach("));
    }

    /** The pattern variable of a nested method is another variable than the lambda parameter of the same name. */
    @Test(timeout = 60000)
    public void keepsThePatternVariableOfANestedMethodWhichHasTheNameOfARenamedLambdaParameter() throws Exception {
        final File copy = new File(folder.newFolder("pattern"), "Sample.class");

        Files.copy(getClass().getResourceAsStream("/class/lambdashadow/Sample.class"), copy.toPath());
        Files.copy(getClass().getResourceAsStream("/class/lambdashadow/Sample$1.class"), new File(copy.getParentFile(), "Sample$1.class").toPath());

        final String code = decompile(copy.getAbsolutePath());

        assertTrue(code, code.contains("instanceof final Integer i)"));
        // The capture ahead of the pattern variable is the lambda parameter, which was renamed.
        assertTrue(code, code.contains("int r = i2;"));
        assertTrue(code, code.contains("r += i;"));
        // After the statement which binds the pattern variable, the name is the lambda parameter again, until a negated test binds it for the rest of the block.
        assertTrue(code, code.contains("r += i2 + 10;"));
        assertTrue(code, code.contains("r += i2;"));
        assertTrue(code, code.contains("return r + i;"));
    }

    /** A raw creation of a class whose type variable is bounded by itself must stay free of type arguments which are out of bounds. */
    @Test(timeout = 60000)
    public void doesNotInventTypeArgumentsOutOfTheBoundsOfARawCreation() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Nat<T extends Comparable<T>> implements Comparator<Comparable<T>> {\n" +
            "        @SuppressWarnings(\"unchecked\") public int compare(Comparable<T> a, Comparable<T> b) { return a.compareTo((T) b); }\n" +
            "    }\n" +
            "    @SuppressWarnings({\"unchecked\", \"rawtypes\"})\n" +
            "    static int order(final Comparator<Comparable<?>> given, final Comparable<?> first, final Comparable<?> second) {\n" +
            "        Comparator<Comparable<?>> c = given;\n" +
            "        if (c == null) {\n" +
            "            c = (Comparator<Comparable<?>>) new Nat();\n" +
            "        }\n" +
            "        return c.compare(first, second);\n" +
            "    }\n" +
            "    public static int run() { return order(null, \"a\", \"b\"); }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("Nat<Comparable>"));
    }

    /** The erasure of a bound which names another variable, as in {@code L extends List<E>}, is not within the bound either. */
    @Test(timeout = 60000)
    public void writesARawCreationWhenTheBoundNamesAnotherTypeVariable() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.Supplier;\n" +
            "public class Sample {\n" +
            "    static class Wrap<E, L extends List<E>> implements Supplier<List<?>> {\n" +
            "        public List<?> get() { return new ArrayList<Object>(); }\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        final Supplier<List<?>> supplier = new Wrap<String, ArrayList<String>>();\n" +
            "        return supplier.get().size();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("Wrap<String, List>"));
    }

    /** The erasure of the bound of a variable which names another variable may be within the bound, and then it stays a type argument. */
    @Test(timeout = 60000)
    public void keepsTheTypeArgumentsWhenTheErasedBoundIsWithinTheBound() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    static class Wrap<E extends Number, L extends E> implements Supplier<E> {\n" +
            "        private final Function<E, Integer> function;\n" +
            "        Wrap(final Function<E, Integer> function) { this.function = function; }\n" +
            "        public E get() { return null; }\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        final Supplier<Number> supplier = new Wrap<Number, Integer>(n -> n.intValue() + 1);\n" +
            "        return supplier == null ? 1 : 2;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("new Wrap<Number, Number>("));
    }

    /** The raw erasure is not within an intersection bound either when one of its components is parameterized. */
    @Test(timeout = 60000)
    public void writesARawCreationWhenAComponentOfAnIntersectionBoundIsParameterized() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.Supplier;\n" +
            "public class Sample {\n" +
            "    static class Wrap<E, L extends ArrayList<E> & RandomAccess> implements Supplier<E> {\n" +
            "        public E get() { return null; }\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        final Supplier<String> supplier = new Wrap<String, ArrayList<String>>();\n" +
            "        return supplier.get() == null ? 1 : 2;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("Wrap<String, ArrayList>"));
    }

    /** An intersection of interfaces has no class to check, and the parameterized interface is the one which rules out the raw erasure. */
    @Test(timeout = 60000)
    public void writesARawCreationWhenAnInterfaceOfAnIntersectionBoundIsParameterized() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.function.Supplier;\n" +
            "public class Sample {\n" +
            "    static class Task implements Runnable, Comparable<String> {\n" +
            "        public void run() { }\n" +
            "        public int compareTo(String other) { return 0; }\n" +
            "    }\n" +
            "    static class Wrap<E, L extends Runnable & Comparable<E>> implements Supplier<E> {\n" +
            "        public E get() { return null; }\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        final Supplier<String> supplier = new Wrap<String, Task>();\n" +
            "        return supplier.get() == null ? 1 : 2;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("Wrap<String, Runnable>"));
    }

    /** A variable of the body of a loop is not in scope in the update of a for loop, and a lambda may capture only an effectively final one. */
    @Test(timeout = 60000)
    public void keepsAWhileLoopWhoseLastStatementUsesAVariableOfItsBody() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    public static int run() {\n" +
            "        final PriorityQueue<int[]> edges = new PriorityQueue<int[]>((a, b) -> a[0] - b[0]);\n" +
            "        edges.add(new int[] {3, 1});\n" +
            "        edges.add(new int[] {1, 2});\n" +
            "        edges.add(new int[] {2, 3});\n" +
            "        final int[] total = new int[1];\n" +
            "        {\n" +
            "            final int[] edge = { 9 };\n" +
            "            total[0] += edge[0];\n" +
            "        }\n" +
            "        int connected = 0;\n" +
            "        while (connected != 3 && !edges.isEmpty()) {\n" +
            "            final int[] edge = edges.poll();\n" +
            "            Arrays.asList(1, 2).forEach(i -> total[0] += edge[0] + i);\n" +
            "            connected = connected + edge[1];\n" +
            "        }\n" +
            "        return total[0] + connected;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("for ("));
    }

    /** An implicitly typed lambda passed to an overloaded method of two functional interfaces needs the type of the one chosen. */
    @Test(timeout = 60000)
    public void castsALambdaWhichTwoOverloadsAccept() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.security.*;\n" +
            "public class Sample {\n" +
            "    public static String run() {\n" +
            "        final String viaAction = AccessController.doPrivileged((PrivilegedAction<String>) () -> \"a\");\n" +
            "        final String viaBlock = AccessController.doPrivileged((PrivilegedAction<String>) () -> {\n" +
            "            return viaAction + \"b\";\n" +
            "        });\n" +
            "        final java.util.SortedMap<String, String> map = AccessController.doPrivileged((PrivilegedAction<java.util.SortedMap<String, String>>) () -> {\n" +
            "            final java.util.TreeMap<String, String> tree = new java.util.TreeMap<String, String>();\n" +
            "            tree.put(viaBlock, viaAction);\n" +
            "            return tree;\n" +
            "        });\n" +
            "        final Object instance = AccessController.doPrivileged((PrivilegedAction<Object>) () -> {\n" +
            "            final String name = System.getProperty(\"no.such.property\", \"java.lang.StringBuilder\");\n" +
            "            try {\n" +
            "                return Class.forName(name).getConstructor(new Class[0]).newInstance(new Object[0]);\n" +
            "            } catch (final Exception e) {\n" +
            "                throw new Error(name, e);\n" +
            "            }\n" +
            "        });\n" +
            "        return viaBlock + map.size() + (instance != null);\n" +
            "    }\n" +
            "}\n",
            "-g");

        // Every one of the four calls states the interface which the source chose.
        assertEquals(code, 4, code.split("doPrivileged\\(\\(PrivilegedAction<", -1).length - 1);
        assertFalse(code, code.contains("PrivilegedExceptionAction"));
    }

    /** Boxing an int into a Long goes through a widening to long, which a cast to the wrapper alone does not do. */
    @Test(timeout = 60000)
    public void keepsTheWideningOfAnIntBoxedIntoALong() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    public static long run() {\n" +
            "        final List<Long> flags = new ArrayList<Long>();\n" +
            "        flags.add(5L);\n" +
            "        final Long latest = flags.remove(flags.size() - 1);\n" +
            "        final Long newFlag = Long.valueOf(latest.intValue() | 0x20000);\n" +
            "        flags.add(newFlag);\n" +
            "        return flags.get(0);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(Long)(latest.intValue()"));
    }

    /** An array of a parameterized type cannot be created, whether by new or by an initializer; the raw array is what the source has. */
    @Test(timeout = 60000)
    public void createsTheArrayOfAParameterizedTypeRaw() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    private final Map<Integer, String> first = new HashMap<Integer, String>();\n" +
            "    private final Map<Integer, String> second = new HashMap<Integer, String>();\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    private final Map<Integer, String>[] layouts = new Map[] { first, second };\n" +
            "    public static int run() {\n" +
            "        final Sample sample = new Sample();\n" +
            "        sample.first.put(1, \"a\");\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        final Map<Integer, String>[] local = new Map[] { sample.second, sample.first };\n" +
            "        return sample.layouts.length + sample.layouts[0].size() + local[1].size();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("layouts"));
    }

    /**
     * IcBands of commons-compress reads {@code (ConstantPoolEntry) entries.get(eIndex)} from a variable which was declared as a raw list
     * and is given the type arguments of the {@code List<ClassFileEntry>} assigned to it: the cast is not redundant.
     */
    @Test(timeout = 60000)
    public void keepsTheCastOfAnElementReadFromAListOfASuperType() throws Exception {
        final File jar = new File(folder.newFolder("entries"), "entries.jar");

        Files.copy(getClass().getResourceAsStream("/class/rawentries/entries.jar"), jar.toPath());

        final String code = decompile("-jar", jar.getAbsolutePath());

        assertTrue(code, code.contains("(ConstantPoolEntry)entries.get(eIndex)"));
    }

    /** A constructor reference which is mapped over a stream keeps the type its elements are collected as. */
    @Test(timeout = 60000)
    public void doesNotCastAConstructorReferenceToAFunctionOfAnUnknownResult() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    private final List<String>[] attributes = new List[] { Arrays.asList(\"a\", \"b\"), Arrays.asList(\"c\") };\n" +
            "    ArrayList<List<String>> ordered() {\n" +
            "        return Stream.of(attributes).map(ArrayList::new).collect(Collectors.toCollection(ArrayList::new));\n" +
            "    }\n" +
            "    public static int run() { return new Sample().ordered().size(); }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("Function<? super List<String>, ?>"));
    }

    /** A method is not its own overload: the lambda passed to a generic method whose type variable is only a thrown type is not cast. */
    @Test(timeout = 60000)
    public void doesNotTakeAMethodForItsOwnCompetitor() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Failable<E extends Throwable> { void run() throws E; }\n" +
            "    static <E extends Throwable> int call(final Failable<E> failable) throws E { failable.run(); return 1; }\n" +
            "    static int call(final String name) { return name.length(); }\n" +
            "    static <E extends Throwable> int wrap(final Failable<E> inner) throws E { return call(() -> inner.run()); }\n" +
            "    public static int run() throws Throwable {\n" +
            "        return wrap(() -> { }) + call(\"ab\");\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(Failable<Throwable>)"));
    }

    /** Where lambdas become anonymous classes, a constructor reference of a generic class is a function to the class with the type arguments its parameter gives. */
    @Test(timeout = 60000)
    public void givesAnAnonymousClassTheTypeArgumentsOfAConstructedClass() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    private final List<String>[] attributes = new List[] { Arrays.asList(\"a\", \"b\"), Arrays.asList(\"c\") };\n" +
            "    ArrayList<List<String>> ordered() {\n" +
            "        return Stream.of(attributes).map(ArrayList::new).collect(Collectors.toCollection(ArrayList::new));\n" +
            "    }\n" +
            "    public static int run() { return new Sample().ordered().size(); }\n" +
            "}\n",
            "-g", "--compiler-target", "1.7");

        assertFalse(code, code.contains("->"));
        assertTrue(code, code.contains("new Function<List<String>, ArrayList<String>>()"));
    }

    /** The type arguments of the class which a constructor reference creates come from as many parameters as it has, and may not follow from them. */
    @Test(timeout = 60000)
    public void infersTheTypeArgumentsOfSeveralVariablesAndGivesUpWhereTheyAreNotGiven() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    private final Map<String, Integer>[] maps = new Map[] { new HashMap<String, Integer>() };\n" +
            "    long copies() {\n" +
            "        return Stream.of(maps).map(HashMap::new).count();\n" +
            "    }\n" +
            "    long sized() {\n" +
            "        return Stream.of(1, 2).map(ArrayList::new).count();\n" +
            "    }\n" +
            "    public static long run() { return new Sample().copies() + new Sample().sized(); }\n" +
            "}\n",
            "-g", "--compiler-target", "1.7");

        assertTrue(code, code.contains("new Function<Map<String, Integer>, HashMap<String, Integer>>()"));
    }

    /** A lambda whose body is a call fits an interface which returns nothing as well as one which returns a value. */
    @Test(timeout = 60000)
    public void castsALambdaWhichFitsTwoInterfacesWithoutTypeArguments() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Task { void perform(); }\n" +
            "    interface Job { int perform(); }\n" +
            "    static int count;\n" +
            "    static int work() { return ++count; }\n" +
            "    static String exec(final Task task) { task.perform(); return \"task\"; }\n" +
            "    static String exec(final Job job) { return \"job\" + job.perform(); }\n" +
            "    public static String run() { return exec((Task) () -> work()) + exec((Job) () -> work()) + exec((Task) () -> count++) + exec((Job) () -> count++); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("(Task)") && code.contains("(Job)"));
        assertEquals(code, 4, code.split("exec\\(\\(", -1).length - 1);
    }

    /** A variable which two parameters of the constructor give different types has no type argument to write. */
    @Test(timeout = 60000)
    public void givesUpWhereTwoParametersGiveOneVariableDifferentTypes() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.concurrent.CompletableFuture;\n" +
            "public class Sample {\n" +
            "    static final class Two<E> { Two(final Collection<? extends E> first, final Collection<? extends E> second) { } }\n" +
            "    static int both() {\n" +
            "        final CompletableFuture<List<String>> strings = CompletableFuture.completedFuture(Arrays.asList(\"a\"));\n" +
            "        final CompletableFuture<List<Integer>> numbers = CompletableFuture.completedFuture(Arrays.asList(1));\n" +
            "        return strings.thenCombine(numbers, Two::new).join() != null ? 1 : 0;\n" +
            "    }\n" +
            "    public static int run() { return both(); }\n" +
            "}\n",
            "-g", "--compiler-target", "1.7");

        assertTrue(code, code.contains("Two"));
    }

    /** A cast to a type which the type argument of the receiver has no relation to is not a narrowing, and stays out. */
    @Test(timeout = 60000)
    public void doesNotKeepACastBetweenUnrelatedTypeArguments() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.io.IOException;\n" +
            "import java.util.*;\n" +
            "import java.util.concurrent.atomic.AtomicReference;\n" +
            "import java.util.function.BiFunction;\n" +
            "import java.util.stream.Stream;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings({\"unchecked\", \"rawtypes\"})\n" +
            "    public static int run() {\n" +
            "        final AtomicReference<List<IOException>> causeList = new AtomicReference<List<IOException>>();\n" +
            "        final BiFunction<Integer, IOException, IOException> exSupplier = (i, e) -> e;\n" +
            "        Stream.of(\"a\", \"b\").forEach(e -> {\n" +
            "            if (causeList.get() == null) {\n" +
            "                causeList.set(new ArrayList());\n" +
            "            }\n" +
            "            causeList.get().add(exSupplier.apply(1, new IOException(e)));\n" +
            "        });\n" +
            "        return causeList.get().size();\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("(List<Object>)"));
    }

    /** A wildcard collection is passed on as a collection of the type variable, which is an unchecked cast of the source. */
    @Test(timeout = 60000)
    public void keepsTheUncheckedCastOfAWildcardCollectionPassedToASuperConstructor() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Base<E> {\n" +
            "        final List<E> list;\n" +
            "        Base(final List<E> list) { this.list = list; }\n" +
            "    }\n" +
            "    static final class Sub<E> extends Base<E> {\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        private Sub(final List<? extends E> list) { super((List<E>) list); }\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        static <E> List<E> of(final List<? extends E> list) {\n" +
            "            if (list instanceof RandomAccess) {\n" +
            "                final List<E> same = (List<E>) list;\n" +
            "                return same;\n" +
            "            }\n" +
            "            return new Sub<E>(list).list;\n" +
            "        }\n" +
            "    }\n" +
            "    public static int run() { return Sub.<String>of(new LinkedList<String>(Arrays.asList(\"a\"))).size(); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("super((List<E>)list)"));
    }

    /** A constructor which delegates to the generic overload of its own class names the type argument, or the call would be its own. */
    @Test(timeout = 60000)
    public void keepsTheCastOfAConstructorWhichDelegatesToAGenericOverload() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample<E> {\n" +
            "    int size;\n" +
            "    <T> Sample(final List<T> values) { this.size = values.size(); }\n" +
            "    Sample(final ArrayList<String> values) { this((List<String>) values); }\n" +
            "    public static int run() { return new Sample<Object>(new ArrayList<String>(Arrays.asList(\"a\", \"b\"))).size; }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("this((List<String>)values)"));
    }

    /** A super call needs its cast to select the generic overload instead of a more specific one. */
    @Test(timeout = 60000)
    public void keepsTheCastOfASuperConstructorWhichSelectsAGenericOverload() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Base<E> {\n" +
            "        final int selected;\n" +
            "        <T> Base(final List<T> values) { this.selected = values.size(); }\n" +
            "        Base(final ArrayList<String> values) { this.selected = values.size() + 1; }\n" +
            "    }\n" +
            "    static final class Sub<E> extends Base<E> {\n" +
            "        Sub(final ArrayList<String> values) { super((List<String>) values); }\n" +
            "    }\n" +
            "    public static int run() { return new Sub<Integer>(new ArrayList<String>()).selected; }\n" +
            "}\n",
            "-g");
    }

    /**
     * ECJ lets a class of the nest call a private constructor through an accessor which takes one more parameter, of the class
     * itself, and is passed null.  javac marks such an accessor with an anonymous class instead.
     */
    @Test(timeout = 60000)
    public void dropsTheNullWhichEcjPassesToTheAccessorOfAPrivateConstructor() throws Exception {
        final File classes = folder.newFolder("ecj");

        for (final String name : new String[] { "Sample", "Sample$Node", "Sample$Inner" }) {
            Files.copy(getClass().getResourceAsStream("/class/ecjaccessor/" + name + ".class"), new File(classes, name + ".class").toPath());
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertEquals(code, run(classes), run(compile("ecj-recompiled", "-g", code)));
        assertFalse(code, code.contains("null"));

        // Shown, the accessor is declared with its marker, so its calls keep passing it.
        final String shown = decompile("--show-synthetic", new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(shown, shown.contains("new Node(1, null)"));
    }

    /** The instance which qualifies the creation of a member class stays when the call goes through the accessor of its private constructor. */
    @Test(timeout = 60000)
    public void keepsTheInstanceWhichQualifiesTheCreationThroughAnAccessor() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    int base = 3;\n" +
            "    private final class Inner {\n" +
            "        private Inner() { }\n" +
            "        int value() { return base + 1; }\n" +
            "    }\n" +
            "    public static int run() {\n" +
            "        final Sample other = new Sample();\n" +
            "        other.base = 10;\n" +
            "        return other.new Inner().value();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** In the arguments of super(...), the enclosing instance is a parameter of the constructor, which qualifies nothing. */
    @Test(timeout = 60000)
    public void dropsTheEnclosingInstanceParameterFromACreationInASuperCall() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    int base = 3;\n" +
            "    class Base { final Object held; Base(Object held) { this.held = held; } }\n" +
            "    private class Target { private Target() { } public String toString() { return \"t\" + base; } }\n" +
            "    class Inner extends Base { Inner() { super(new Target()); } }\n" +
            "    public static String run() { return new Sample().new Inner().held.toString(); }\n" +
            "}\n",
            "-g");
    }

    /** From a member class, the enclosing instance passed to the accessor of a sibling is read from a field of the class. */
    @Test(timeout = 60000)
    public void dropsTheEnclosingInstanceFieldFromACreationInAMemberClass() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    int base = 3;\n" +
            "    private class Target { private Target() { } int value() { return base + 1; } }\n" +
            "    private static class Nested { private Nested(final Sample sample) { } int value() { return 5; } }\n" +
            "    class Inner { int make() { return new Target().value() + new Nested(Sample.this).value(); } }\n" +
            "    public static int run() { return new Sample().new Inner().make(); }\n" +
            "}\n",
            "-g");
    }

    /** A member class keeps its type arguments when its creation is qualified by another instance. */
    @Test(timeout = 60000)
    public void keepsTheTypeArgumentsOfAQualifiedCreation() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    private final class Inner<T> {\n" +
            "        T held;\n" +
            "        private Inner() { }\n" +
            "        T get() { return held; }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Sample other = new Sample();\n" +
            "        final String got = other.new Inner<String>().get();\n" +
            "        return String.valueOf(got);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("new Inner<String>()"));
    }

    /** A protected method inherited from another package is called through an accessor of the class which inherits it. */
    @Test(timeout = 60000)
    public void qualifiesAnInheritedProtectedMethodByTheEnclosingClass() throws Exception {
        assertRoundTripsOf(
            "import java.util.ArrayList;\n" +
            "public class Sample {\n" +
            "    static class Trimmed extends ArrayList<String> {\n" +
            "        class Trimmer {\n" +
            "            void trim() { Trimmed.this.removeRange(0, 1); }\n" +
            "            String plain() { return Trimmed.super.toString(); }\n" +
            "        }\n" +
            "        public String toString() { return \"trimmed\"; }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Trimmed list = new Trimmed();\n" +
            "        list.add(\"a\");\n" +
            "        list.add(\"b\");\n" +
            "        list.new Trimmer().trim();\n" +
            "        return list.new Trimmer().plain();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A raw creation has no name for the type variables of its class, so its arguments are cast to raw types. */
    @Test(timeout = 60000)
    public void castsTheArgumentsOfARawCreationToRawTypes() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings({\"rawtypes\",\"unchecked\"})\n" +
            "    static int raw(Collection fields, Object[] items) {\n" +
            "        final ArrayList list = new ArrayList(Arrays.asList(items));\n" +
            "        final TreeSet sorted = new TreeSet(String.CASE_INSENSITIVE_ORDER);\n" +
            "        final HashMap map = new HashMap((Map) new HashMap());\n" +
            "        return new HashSet(fields).size() + list.size() + sorted.size() + map.size();\n" +
            "    }\n" +
            "    public static int run() { return raw(Arrays.asList(\"x\"), new Object[] { 1 }); }\n" +
            "}\n",
            "-g");
    }

    /** javac casts the result of a generic method to Object[] for a variable arity parameter, which the source does not say. */
    @Test(timeout = 60000)
    public void doesNotCastAnInferredArrayToTheArrayOfTheVariableArityParameter() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    static String[] dotted(String[] extensions) {\n" +
            "        return Stream.of(Objects.requireNonNull(extensions, \"e\"))\n" +
            "            .map(s -> s.charAt(0) == '.' ? s : \".\" + s).toArray(String[]::new);\n" +
            "    }\n" +
            "    public static String run() { return String.join(\",\", dotted(new String[] { \"a\", \".b\" })); }\n" +
            "}\n",
            "-g");
    }

    /** An annotation declared by the superclass is not in scope for the annotations of the class which extends it. */
    @Test(timeout = 60000)
    public void qualifiesAnAnnotationWhichTheSuperclassDeclares() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Base { @interface Marker { } }\n" +
            "    @Base.Marker static class Sub extends Base { }\n" +
            "    public static String run() { return new Sub().getClass().getSimpleName(); }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("@Base.Marker"));
    }

    /**
     * ECJ compiles a loop over an array with a local which is declared apart from it.  Cutting a static initializer by line
     * numbers must not separate that declaration from the loop.
     */
    @Test(timeout = 60000)
    public void keepsAVariableWithItsUsesWhenAStaticInitializerIsCutByLines() throws Exception {
        final File classes = folder.newFolder("ecjinit");

        for (final String name : new String[] { "Sample", "Sample$Kind", "Sample$Base", "Sample$Base$Marker", "Sample$Sub" }) {
            Files.copy(getClass().getResourceAsStream("/class/ecjinit/" + name + ".class"), new File(classes, name + ".class").toPath());
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertEquals(code, run(classes), run(compile("ecjinit-recompiled", "-g", code)));
    }

    /** The constructor of an inherited inner class names the variables of the superclass, which are not to be erased. */
    @Test(timeout = 60000)
    public void doesNotEraseTheArgumentsOfAnInheritedInnerClassConstructor() throws Exception {
        final File classes = compile(
            "inherited",
            "-g",
            "public class Sample { }\n" +
            "class Base<K, V> {\n" +
            "    class Values {\n" +
            "        Values(K key) { }\n" +
            "    }\n" +
            "}\n" +
            "class Lists<K, V> extends Base<K, V> {\n" +
            "    private final class ListValues extends Values {\n" +
            "        ListValues(K key) { super(key); }\n" +
            "    }\n" +
            "}\n");

        final String code = decompile(new File(classes, "Lists.class").getAbsolutePath());

        assertTrue(code, code.contains("super(") && !code.contains("(Object)"));
    }

    /**
     * A class compiled for Java 1.3 has to be recompiled for it: without generics, autoboxing, variable arity or loops over
     * arrays, and with the cast of a cloned array.
     */
    @Test(timeout = 60000)
    public void writesNoLaterSyntaxForAClassCompiledForJava13() throws Exception {
        final File classes = folder.newFolder("legacy13");

        Files.copy(getClass().getResourceAsStream("/class/legacy13/Sample.class"), new File(classes, "Sample.class").toPath());

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, code.contains("new HashMap())"));
        assertTrue(code, code.contains("(char[])a.clone()"));
        assertTrue(code, code.contains("return (Object[])a.clone();"));
        assertTrue(code, code.contains("b.booleanValue()"));
        assertTrue(code, code.contains("c.charValue()"));
        assertTrue(code, code.contains("new Class[] { Throwable.class }"));
        assertTrue(code, !code.contains("<Object"));
        assertTrue(code, !code.contains("for (final String s : "));
    }

    /**
     * An instance of an anonymous class is not cast to other type arguments of its own supertype, and ECJ reads a captured
     * parameter, not the field which holds it, where it initializes a field.
     */
    @Test(timeout = 60000)
    public void writesInitializersOfAnonymousClassesWithoutCastsOfThisOrCapturedFields() throws Exception {
        final File classes = folder.newFolder("ecjanon");

        for (final String name : new String[] { "Sample", "Sample$1", "Sample$2", "Sample$Coder", "Sample$Copy", "Sample$Lzma", "Sample$Pattern" }) {
            Files.copy(getClass().getResourceAsStream("/class/ecjanon/" + name + ".class"), new File(classes, name + ".class").toPath());
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertEquals(code, run(classes), run(compile("ecjanon-recompiled", "-g", code)));
    }

    /**
     * ECJ keeps the exceptions of a try-with-resources statement in variables, copies a finally block after the handlers
     * which follow a try block, and passes what only a field initializer reads to an anonymous class.
     */
    @Test(timeout = 60000)
    public void rebuildsTheStatementsAndAnonymousClassesOfEcj() throws Exception {
        final File classes = folder.newFolder("ecjtwr");

        for (final String name : new String[] { "Sample", "Sample$1", "Sample$2", "Sample$Check", "Sample$Res" }) {
            Files.copy(getClass().getResourceAsStream("/class/ecjtwr/" + name + ".class"), new File(classes, name + ".class").toPath());
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, !code.contains("addSuppressed"));
        assertEquals(code, run(classes), run(compile("ecjtwr-recompiled", "-g", code)));
    }

    /** A comparison of floating-point values which NaN satisfies cannot be written with the opposite operator. */
    @Test(timeout = 60000)
    public void negatesFloatingPointComparisonsWithoutChangingWhatNaNDoes() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String check(double x, float f) {\n" +
            "        StringBuilder b = new StringBuilder();\n" +
            "        if (!(x > 0)) b.append('a');\n" +
            "        if (!(x < 0)) b.append('b');\n" +
            "        if (!(x >= 0 && x < 10)) b.append('c');\n" +
            "        if (x <= 0 || x >= 10) b.append('d');\n" +
            "        if (x > 0 && x < 10) b.append('e');\n" +
            "        if (!(f > 0)) b.append('f'); else b.append('g');\n" +
            "        b.append(x > 0).append(!(x > 0)).append(x <= 0).append(!(f <= 1)).append(f >= 1);\n" +
            "        b.append(x < 1 ? 1 : 2).append(!(x >= 1) ? 3 : 4);\n" +
            "        int i = 0;\n" +
            "        while (!(x > i) && i < 2) i++;\n" +
            "        b.append(i);\n" +
            "        for (i = 0; x < 5 && i < 2; i++) b.append('h');\n" +
            "        boolean n = !(x > 0) || !(x < 100);\n" +
            "        return b.append(n).toString();\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        StringBuilder b = new StringBuilder();\n" +
            "        for (double d : new double[] { Double.NaN, -1, 0, 1, 20 }) b.append(check(d, (float) d)).append(';');\n" +
            "        return b.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A variable which only the last operand of a conditional expression reads is declared before both. */
    @Test(timeout = 60000)
    public void declaresAVariableWhichTheFalseBranchOfAConditionalReads() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String best(int goal, int[] x) {\n" +
            "        int i = 0;\n" +
            "        int cur = 0;\n" +
            "        String current;\n" +
            "        while (true) {\n" +
            "            final int before = cur;\n" +
            "            cur += x[i++];\n" +
            "            final String previous = \"p\" + before;\n" +
            "            current = \"c\" + cur;\n" +
            "            boolean stop = i >= x.length;\n" +
            "            if (!stop) stop = cur > 100;\n" +
            "            if (stop) {\n" +
            "                if (goal == 0) return (cur < before) ? current : previous;\n" +
            "                return (cur > before) ? current : previous;\n" +
            "            }\n" +
            "            if (cur % 2 == 0) continue;\n" +
            "            if (x[i] > 50) continue;\n" +
            "            cur++;\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return best(0, new int[] { 3, 1, 2 }) + best(1, new int[] { 3, 1, 2 });\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The jump which continues a loop from a try block is not what leaving the block would do. */
    @Test(timeout = 60000)
    public void keepsTheContinueWhichFollowsAnEclipseTryWithResources() throws Exception {
        final File classes = folder.newFolder("ecjcontinue");

        Files.copy(getClass().getResourceAsStream("/class/ecjcontinue/Sample.class"), new File(classes, "Sample.class").toPath());

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertEquals(code, run(classes), run(compile("ecjcontinue-recompiled", "-g", code)));
    }

    /** A creation in a class with a type variable of the same name as one of the created class has no tie to it. */
    @Test(timeout = 60000)
    public void castsARawCreationToRawTypesWhereAVariableOfTheSameNameIsDeclared() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    @SuppressWarnings({\"rawtypes\",\"unchecked\"})\n" +
            "    static <E extends Number> int size(Collection fields) { return new ArrayList(fields).size(); }\n" +
            "    public static int run() { return Sample.<Integer>size(Arrays.asList(\"x\")); }\n" +
            "}\n",
            "-g");
    }

    /** A return which ends a loop at the end of a method is not redundant: without it, the loop would go on. */
    @Test(timeout = 60000)
    public void keepsAReturnWhichLeavesALoopAtTheEndOfAMethod() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int n; static String log = \"\";\n" +
            "    static void parse() {\n" +
            "        while (n < 9) {\n" +
            "            boolean success = false;\n" +
            "            switch (n) { case 1: success = step(); break; default: success = step(); }\n" +
            "            if (!success) { log += n; return; }\n" +
            "        }\n" +
            "    }\n" +
            "    static boolean step() { n++; return n % 3 != 0; }\n" +
            "    public static String run() { n = 0; log = \"\"; parse(); return log; }\n" +
            "}\n",
            "-g");
    }

    /** A statement which ends an if at the end of a loop is no update of it: the other branch does not run it. */
    @Test(timeout = 60000)
    public void doesNotMakeTheEndOfAnIfTheUpdateOfAForLoop() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String s; static int p;\n" +
            "    static int ws() { int n = 0; while (p < s.length() && s.charAt(p) == ' ') { p++; n++; } return n; }\n" +
            "    static int name() { int n = 0; while (p < s.length() && Character.isLetter(s.charAt(p))) { p++; n++; } return n; }\n" +
            "    static boolean next(char c) { if (p < s.length() && s.charAt(p) == c) { p++; return true; } return false; }\n" +
            "    static boolean tag() {\n" +
            "        boolean whitespace = ws() >= 1;\n" +
            "        while (whitespace && name() >= 1) {\n" +
            "            whitespace = ws() >= 1;\n" +
            "            if (next('=')) {\n" +
            "                if (name() <= 0) return false;\n" +
            "                whitespace = ws() >= 1;\n" +
            "            }\n" +
            "        }\n" +
            "        return next('>');\n" +
            "    }\n" +
            "    public static String run() { p = 0; s = \" a b c=d e>\"; return \"\" + tag() + p; }\n" +
            "}\n",
            "-g");
    }

    /** A cast to a wildcard of an argument captures it, and the variables of the method can no longer be inferred. */
    @Test(timeout = 60000)
    public void leavesToTheCompilerTheTypesWhichAWildcardCastWouldCapture() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "public class Sample {\n" +
            "    interface Move extends UnaryOperator<String> {}\n" +
            "    static List<String> moved(List<String> in, Move move) { return in.stream().map(move).collect(Collectors.toList()); }\n" +
            "    static Map<String, Long> counts(List<String> words) {\n" +
            "        return words.stream().collect(Collectors.groupingBy(Function.identity(), LinkedHashMap::new, Collectors.counting()));\n" +
            "    }\n" +
            "    static Iterable<Integer> none(int n) { if (n == 0) { return Collections.emptyList(); } return Arrays.asList(n); }\n" +
            "    static Iterable<? extends Number> frozen(List<Integer> in) { LinkedList<Integer> l = new LinkedList<>(); in.forEach(l::addLast); return Collections.unmodifiableList(l); }\n" +
            "    static <T> List<T> joined(Iterable<? extends T> iter, T first) {\n" +
            "        return Stream.concat(Stream.of(first), StreamSupport.stream(iter.spliterator(), false)).collect(Collectors.toList());\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return moved(Arrays.asList(\"a\"), s -> s + \"!\") + \" \" + counts(Arrays.asList(\"a\", \"a\")) + none(0) + frozen(Arrays.asList(1)) + joined(Arrays.asList(\"y\"), \"x\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The bytecode has no cast of a value to a type variable of the receiver, and the source needs it. */
    @Test(timeout = 60000)
    public void castsToTheTypeVariableOfTheReceiverWhatTheBytecodeErased() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static abstract class Safe<T> {\n" +
            "        private final Class<?> type = String.class;\n" +
            "        abstract boolean safely(T item);\n" +
            "        public final boolean matches(Object item) { return item != null && type.isInstance(item) && safely((T) item); }\n" +
            "    }\n" +
            "    static class Node<K> {\n" +
            "        K find(K key, boolean create) { return key; }\n" +
            "        Node<K> byObject(Object key) { K k = key != null ? find((K) key, false) : null; return this; }\n" +
            "    }\n" +
            "    static Object value = 3;\n" +
            "    static Number number() { return value instanceof String ? (Number) Integer.valueOf(1) : (Number) value; }\n" +
            "    static <T extends Comparable<T>> int down(Object[] heap) { T c = (T) heap[0]; return c.compareTo((T) heap[1]); }\n" +
            "    static Integer weight(Map<Integer, Integer> m, int k) { return m.getOrDefault(k, null); }\n" +
            "    static List<List<List<String>>> table() { List<List<List<String>>> t = new ArrayList<>(); t.add(new ArrayList<>()); t.get(0).add(new ArrayList<>()); return t; }\n" +
            "    public static String run() {\n" +
            "        return \"\" + new Safe<String>() { boolean safely(String s) { return s.length() > 0; } }.matches(\"q\") + number()\n" +
            "            + Sample.<String>down(new Object[] { \"a\", \"b\" }) + weight(new HashMap<Integer, Integer>(), 1) + table();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Before Java 8, javac types a generic call which is an argument or a branch from its arguments alone. */
    @Test(timeout = 60000)
    public void writesTheTypeArgumentsWhichAnOldCompilerCannotInfer() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Chain { final List<Runnable> rules; Chain(List<Runnable> r) { rules = r; } }\n" +
            "    static final Chain EMPTY = new Chain(Collections.<Runnable>emptyList());\n" +
            "    static List<Throwable> failures(Exception a, Exception b) { return new ArrayList<Throwable>(Arrays.<Throwable>asList(a, b)); }\n" +
            "    static class Base {} static class Derived extends Base {}\n" +
            "    static final List<Base> BASES = Collections.<Base>singletonList(new Derived());\n" +
            "    static <T> List<T> members(Map<Class<?>, List<T>> map, Class<?> k) { List<T> m = map.get(k); return m == null ? Collections.<T>emptyList() : m; }\n" +
            "    static Set<Class<?>> one(Class<?>... c) { return c.length == 1 ? Collections.<Class<?>>singleton(c[0]) : new LinkedHashSet<Class<?>>(Arrays.asList(c)); }\n" +
            "    public static String run() {\n" +
            "        return \"\" + EMPTY.rules + failures(null, null) + BASES.size() + members(new HashMap<Class<?>, List<String>>(), String.class) + one(String.class);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Booleans combined bit by bit are integers to the bytecode, which && does not take. */
    @Test(timeout = 60000)
    public void comparesWithZeroTheIntegerOperandsOfALogicalOperator() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Chrono {\n" +
            "        final int flags;\n" +
            "        Chrono(Object base, Object a, Object b) {\n" +
            "            flags = (base != null && ((a == b && b == a ? 1 : 0) | (a == base ? 2 : 0)) != 0) ? 4 : 0;\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() { return \"\" + new Chrono(\"x\", \"a\", \"a\").flags + new Chrono(\"x\", \"a\", \"b\").flags; }\n" +
            "}\n",
            "-g");
    }

    /** javac rejects a cast to other type arguments of a supertype, although the bytecode only checks the class. */
    @Test(timeout = 60000)
    public void castsThroughTheRawTypeOfASubclassWhoseTypeArgumentsClash() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Adapter<T> { String name() { return \"a\"; } }\n" +
            "    static class DateAdapter extends Adapter<java.util.Date> {}\n" +
            "    static Properties prefs;\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    public static String run() {\n" +
            "        ((Hashtable<String, String>) (Hashtable) (prefs = new Properties())).put(\"a\", \"b\");\n" +
            "        Adapter<java.sql.Date> a = (Adapter<java.sql.Date>) (Adapter) new DateAdapter();\n" +
            "        Adapter<java.sql.Time> t = (Adapter<java.sql.Time>) (Adapter) new DateAdapter();\n" +
            "        return prefs.getProperty(\"a\") + a.name() + t.name();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The synthetic method of a lambda names erased types, while the source still has the type arguments. */
    @Test(timeout = 60000)
    public void castsNothingInALambdaWhichTheErasedTypesOfItsMethodSuggest() throws Exception {
        assertRoundTripsOf(
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    interface F<I, O, X extends Throwable> { O apply(I i) throws X; }\n" +
            "    static <I, O, X extends Throwable> O call(F<I, O, X> f, I i) { try { return f.apply(i); } catch (Throwable t) { throw new RuntimeException(t); } }\n" +
            "    static <I, O> Function<I, O> wrap(F<I, O, ?> f) { return input -> call(f, input); }\n" +
            "    static <T> Supplier<T> later(Supplier<T> s) { return () -> get(s); }\n" +
            "    static <T> T get(Supplier<T> s) { return s.get(); }\n" +
            "    interface G<T, R> extends F<T, R, RuntimeException> {\n" +
            "        default Function<T, R> asFunction() { return t -> call(this, t); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        G<String, String> g = s -> s + \"g\";\n" +
            "        return Sample.<String, String>wrap(s -> s + \"w\").apply(\"a\") + later(() -> \"l\").get() + g.asFunction().apply(\"b\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The arguments of a generic call may give a variable a narrower type than the one which the call has to have. */
    @Test(timeout = 60000)
    public void writesTheTypeArgumentsWhichTheArgumentsOfAnOldCallWouldNarrow() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Base { public String toString() { return \"b\"; } }\n" +
            "    static class Derived extends Base {}\n" +
            "    static class Holder<T> { final List<T> items; Holder(List<T> items) { this.items = items; } void add(List<T> more) { items.addAll(more); } }\n" +
            "    static List<Base> field;\n" +
            "    static <T> List<T> pair(T a, T b) { List<T> l = new ArrayList<T>(); l.add(a); l.add(b); return l; }\n" +
            "    static <T> List<T> many(T... values) { return new ArrayList<T>(Arrays.asList(values)); }\n" +
            "    static <K, V> Map<K, V> map() { return new HashMap<K, V>(); }\n" +
            "    static <T> List<T> copy(List<T> in) { return new ArrayList<T>(in); }\n" +
            "    static <T> List<T> size(int n) { return new ArrayList<T>(n); }\n" +
            "    static String take(List<Base> l) { return l.toString(); }\n" +
            "    static String takeObjects(List<Object> l) { return l.toString(); }\n" +
            "    static String takeMap(Map<String, Base> m) { return m.toString(); }\n" +
            "    static String takeArrays(List<int[]> l) { return \"\" + l.size(); }\n" +
            "    static List<Base> returned(boolean f) { return f ? Sample.<Base>pair(new Derived(), null) : Sample.<Base>size(1); }\n" +
            "    public static String run() {\n" +
            "        Holder<Base> h = new Holder<Base>(Sample.<Base>many(new Derived(), new Base()));\n" +
            "        h.add(Sample.<Base>pair(new Derived(), new Derived()));\n" +
            "        field = Sample.<Base>many(new Derived());\n" +
            "        List<Base> local = Sample.<Base>pair(null, null);\n" +
            "        return h.items + take(local) + take(field) + take(returned(true)) + returned(false)\n" +
            "            + takeObjects(Sample.<Object>pair(\"a\", 1)) + takeMap(Sample.<String, Base>map())\n" +
            "            + take(Sample.copy(local)) + takeArrays(Sample.<int[]>pair(new int[0], null));\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Before Java 8 the type arguments of a call come from where it stands, however it stands there. */
    @Test(timeout = 60000)
    public void writesTheTypeArgumentsOfOldCallsWhereverTheyStand() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Box<T> {\n" +
            "        T value; List<T> all = new ArrayList<T>();\n" +
            "        Box() {} Box(List<T> start) { all.addAll(start); }\n" +
            "        void set(T v) { value = v; } void addAll(List<? extends T> more) { all.addAll(more); }\n" +
            "        void fill(Object o) { set((T) o); }\n" +
            "        void copy(Box<T> other, Object o) { other.set((T) o); this.<Object>nothing(o); }\n" +
            "        <U> void nothing(U u) {}\n" +
            "    }\n" +
            "    static class Names extends Box<String> {\n" +
            "        void put(Object o) { set((String) o); }\n" +
            "    }\n" +
            "    static List<String> stored;\n" +
            "    static <T> List<T> empty() { return new ArrayList<T>(); }\n" +
            "    static <T extends Number> List<T> numbers() { return new ArrayList<T>(); }\n" +
            "    static <T> List<T> of(T[] values) { return new ArrayList<T>(Arrays.asList(values)); }\n" +
            "    static <T> List<T> many(T... values) { return new ArrayList<T>(Arrays.asList(values)); }\n" +
            "    static <T> List<T> wrap(List<T> in) { return in; }\n" +
            "    static <K, V> Map<K, V> keyed(K key) { Map<K, V> m = new HashMap<K, V>(); m.put(key, null); return m; }\n" +
            "    static String strings(List<String> l) { return l.toString(); }\n" +
            "    static String integers(List<Integer> l) { return l.toString(); }\n" +
            "    static String wild(List<? extends Number> l) { return l.toString(); }\n" +
            "    static String raw(List l) { return l.toString(); }\n" +
            "    static List<String> choose(boolean f) { return f ? Sample.<String>empty() : Sample.<String>many(\"x\"); }\n" +
            "    public static String run() {\n" +
            "        Box<String> box = new Box<String>(Sample.<String>empty());\n" +
            "        box.addAll(Sample.<String>empty());\n" +
            "        box.addAll(Sample.of(new String[] { \"a\" }));\n" +
            "        box.fill(\"f\");\n" +
            "        box.copy(new Box<String>(), \"g\");\n" +
            "        new Names().put(\"n\");\n" +
            "        stored = Sample.<String>empty();\n" +
            "        List<String> local;\n" +
            "        local = Sample.<String>empty();\n" +
            "        return box.all + box.value + stored + local + choose(true) + choose(false)\n" +
            "            + strings(Sample.<String>empty()) + integers(Sample.many(1, 2)) + integers(Sample.<Integer>many((Integer) null))\n" +
            "            + wild(Sample.<Integer>numbers()) + raw(Sample.empty()) + strings(Sample.wrap(local))\n" +
            "            + Sample.<String, Integer>keyed(\"k\") + strings(Sample.of(new String[0]));\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** In a lambda, the casts which the erased types suggest are not written for values which have their types. */
    @Test(timeout = 60000)
    public void readsTheTypesOfWhatALambdaCapturesInItsCalls() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface Action<T> { String apply(T t); }\n" +
            "    static <T> String each(List<T> items, Action<? super T> action) {\n" +
            "        StringBuilder b = new StringBuilder();\n" +
            "        for (T t : items) b.append(action.apply(t));\n" +
            "        return b.toString();\n" +
            "    }\n" +
            "    static <T> String one(Action<? super T> action, T t) { return action.apply(t); }\n" +
            "    static <T extends CharSequence> int lengths(List<T> l) { int n = 0; for (T t : l) n += t.length(); return n; }\n" +
            "    static <T> int count(Collection<T> c, T t) { return c.size(); }\n" +
            "    static int total(List<String> l) { return l.size(); }\n" +
            "    static <T> String last(T[] values, T other) { return \"\" + values.length + other; }\n" +
            "    static class Holder<E> {\n" +
            "        final List<E> items = new ArrayList<E>();\n" +
            "        Action<E> counter() { return e -> \"\" + count(items, e) + count(this.items, e); }\n" +
            "        String run(E e) { return counter().apply(e); }\n" +
            "    }\n" +
            "    static class Strings extends ArrayList<String> {}\n" +
            "    static String through(Action<String> a) { return a.apply(\"s\"); }\n" +
            "    public static String run() {\n" +
            "        final List<String> words = new ArrayList<String>(Arrays.asList(\"ab\", \"c\"));\n" +
            "        final Strings strings = new Strings();\n" +
            "        strings.add(\"z\");\n" +
            "        Action<String> lengths = s -> \"\" + lengths(words) + lengths(strings) + count(words, s) + total(words);\n" +
            "        Action<String> typed = s -> Sample.<String>one(x -> x + s, s);\n" +
            "        Action<String> arrays = s -> last(new String[] { s }, s);\n" +
            "        return lengths.apply(\"q\") + typed.apply(\"r\") + arrays.apply(\"a\") + through(s -> one(x -> x, s))\n" +
            "            + each(words, w -> w) + new Holder<String>().run(\"h\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A receiver says what the variables of its class stand for, which the erased parameters of its methods do not. */
    @Test(timeout = 60000)
    public void castsOnlyWhatTheReceiverDoesNotSettle() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Box<T extends Comparable<T>> {\n" +
            "        final List<T> all = new ArrayList<T>();\n" +
            "        final Map<String, List<T>> named = new HashMap<String, List<T>>();\n" +
            "        void take(T t) { all.add(t); }\n" +
            "        void takeAll(Collection<? extends T> more) { all.addAll(more); }\n" +
            "        void again(Object o) { take((T) o); this.take((T) o); this.takeAll((Collection<T>) o); }\n" +
            "        <U extends T> void narrow(U u) { take(u); }\n" +
            "    }\n" +
            "    static <E> Set<E> setOf(Collection<E> from) { return new HashSet<E>(from); }\n" +
            "    static <E> int size(Iterable<? extends E> from) { int n = 0; for (E e : from) n++; return n; }\n" +
            "    static <E> void addTo(Collection<? super E> to, E e) { to.add(e); }\n" +
            "    static <E extends Number> double sum(List<E> list) { double d = 0; for (E e : list) d += e.doubleValue(); return d; }\n" +
            "    static <E> E first(List<E> list) { return list.get(0); }\n" +
            "    static Map<String, Object> boxed(Object value) {\n" +
            "        Map<String, Object> m = new HashMap<String, Object>();\n" +
            "        m.put(\"v\", value);\n" +
            "        return m;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Box<String> box = new Box<String>();\n" +
            "        Object o = \"o\";\n" +
            "        box.take((String) o);\n" +
            "        box.take(null);\n" +
            "        box.take(\"x\");\n" +
            "        box.takeAll(new ArrayList<String>());\n" +
            "        box.named.put(\"n\", new ArrayList<String>());\n" +
            "        ((Box<String>) (Box) box).take(\"y\");\n" +
            "        box.narrow(\"z\");\n" +
            "        List raw = new ArrayList();\n" +
            "        raw.add(1);\n" +
            "        Object nothing = null;\n" +
            "        addTo((Collection<Object>) raw, nothing);\n" +
            "        List<Integer> ints = new ArrayList<Integer>((List<Integer>) raw.subList(0, 1));\n" +
            "        return \"\" + box.all.size() + box.named + setOf((Collection<String>) (Collection) box.all).size() + size(raw)\n" +
            "            + sum((List<Integer>) raw.subList(0, 1)) + first((List<String>) (List) box.all)\n" +
            "            + ints + boxed(o);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The type arguments which an old call needs depend on the parameter it is given to and on its own arguments. */
    @Test(timeout = 60000)
    public void writesTypeArgumentsOnlyWhereAnOldCompilerNeedsThem() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Sink<E> {\n" +
            "        String seen = \"\";\n" +
            "        Sink() {}\n" +
            "        Sink(List<E> start) { seen = \"\" + start.size(); }\n" +
            "        void put(List<E> more) { seen += more.size(); }\n" +
            "    }\n" +
            "    static <T extends Number> List<T> list(int n) { return new ArrayList<T>(n); }\n" +
            "    static <T> List<T> fromArray(T[] values) { return new ArrayList<T>(Arrays.asList(values)); }\n" +
            "    static <T> List<T> fromArrays(T[][] values) { return new ArrayList<T>(); }\n" +
            "    static <T> List<T> fromList(List<T> values) { return new ArrayList<T>(); }\n" +
            "    static <T> List<T> withCount(int n, T... values) { return new ArrayList<T>(Arrays.asList(values)); }\n" +
            "    static <A, B> Map<A, B> pairs(A a) { return new HashMap<A, B>(); }\n" +
            "    static <T> T[] same(T... values) { return values; }\n" +
            "    static String numbers(List<Number> l) { return l.toString(); }\n" +
            "    static String upper(List<? extends CharSequence> l) { return l.toString(); }\n" +
            "    static String lower(List<? super Integer> l) { return l.toString(); }\n" +
            "    static String any(List<?> l) { return l.toString(); }\n" +
            "    public static String run() {\n" +
            "        Sink<Number> sink = new Sink<Number>(Sample.<Number>list(1));\n" +
            "        sink.put(Sample.<Number>fromArray(new Integer[] { 1 }));\n" +
            "        sink.put(Sample.<Number>fromArrays(new Integer[0][]));\n" +
            "        sink.put(Sample.<Number>withCount(1, 2, 3));\n" +
            "        sink.put(Sample.<Number>withCount(1, new Integer[] { 4 }));\n" +
            "        sink.put(true ? Sample.<Number>list(1) : null);\n" +
            "        List<Number> local = Sample.<Number>fromList(new ArrayList<Number>());\n" +
            "        Map<String, Integer> m = Sample.<String, Integer>pairs(\"k\");\n" +
            "        return sink.seen + numbers(Sample.<Number>fromArray(new Number[0])) + numbers(local) + m\n" +
            "            + upper(Sample.<String>fromArray(new String[] { \"s\" })) + lower(Sample.<Number>list(2))\n" +
            "            + any(Sample.<String>fromList(null)) + numbers(Sample.<Number>fromList(null));\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The type which a call has to have shows in the declaration, the assignment or the method which takes its result. */
    @Test(timeout = 60000)
    public void findsTheTypeExpectedOfAnOldCall() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static <T> T pick(T a, T b) { return a; }\n" +
            "    static <T> List<T> list() { return new ArrayList<T>(); }\n" +
            "    static <T> Comparator<T> order() { return new Comparator<T>() { public int compare(T a, T b) { return 0; } }; }\n" +
            "    static <T> List<T> of(T a) { List<T> l = new ArrayList<T>(); l.add(a); return l; }\n" +
            "    static void sort(List<String> l, Comparator<? super String> c) { Collections.sort(l, c); }\n" +
            "    interface Source { List<String> get(); }\n" +
            "    static List<String> field;\n" +
            "    static List<Object> objects;\n" +
            "    public static String run() {\n" +
            "        List<String> local = Sample.<String>list();\n" +
            "        int n = local.size();\n" +
            "        local = Sample.<String>list();\n" +
            "        n += local.size();\n" +
            "        local = Sample.<List<String>>pick(local, null);\n" +
            "        Source source = new Source() { public List<String> get() { return Sample.<String>list(); } };\n" +
            "        List<String> words = new ArrayList<String>(Arrays.asList(\"b\", \"a\"));\n" +
            "        sort(words, Sample.<String>order());\n" +
            "        List<String>[] slots = new List[1];\n" +
            "        slots[0] = Sample.<String>list();\n" +
            "        field = n > 0 ? local : Sample.<String>list();\n" +
            "        objects = Sample.<Object>of(\"o\");\n" +
            "        return \"\" + n + local + source.get() + words + slots[0] + field + objects + Sample.<Object>pick(\"p\", 1);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A lambda reads arrays, fields and parameters with their type arguments, so no cast to erased types is written. */
    @Test(timeout = 60000)
    public void writesNoErasedCastForWhatALambdaReads() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    interface Action { String apply(String s); }\n" +
            "    static <T> int arrays(T[] values, List<T> l) { return values.length + l.size(); }\n" +
            "    static <T> int lists(List<T> a, List<T> b) { return a.size() + b.size(); }\n" +
            "    static <T extends Number> int numbers(List<T> a, T b) { return a.size() + b.intValue(); }\n" +
            "    static <T> String all(T... values) { return Arrays.toString(values); }\n" +
            "    static <T> String plain(String s, T t) { return s + t; }\n" +
            "    final List<String> own = new ArrayList<String>();\n" +
            "    Action action(final List<Integer> ints, final String[] names) {\n" +
            "        return s -> \"\" + arrays(names, own) + lists(own, own) + numbers(ints, 2) + all(names) + all(s, \"x\")\n" +
            "            + plain(s, own) + plain((String) null, names.length);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return new Sample().action(new ArrayList<Integer>(), new String[] { \"n\" }).apply(\"s\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A constructor which calls another one passes it the variables of its class, not their bounds. */
    @Test(timeout = 60000)
    public void castsNothingForAnotherConstructorOfTheClass() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Elem<T> { T add(T o); }\n" +
            "    static class Num implements Elem<Num> { public Num add(Num o) { return o; } }\n" +
            "    static class Field<T> {}\n" +
            "    static class Vec<T extends Elem<T>> {\n" +
            "        T[] data; Field<T> field;\n" +
            "        Vec(Field<T> f, T[] d) { field = f; data = d; }\n" +
            "        Vec(Vec<T> v) { this(v.field, v.data); }\n" +
            "        Vec(Vec<T> a, Vec<T> b) { this(a.field, b.data); }\n" +
            "        Vec<T> copy() { return new Vec<T>(this); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + new Vec<Num>(new Vec<Num>(new Field<Num>(), null), new Vec<Num>(null, new Num[2])).copy().data.length;\n" +
            "    }\n" +
            "}\n",
            "-g");
        assertFalse(code, code.contains("(Field"));
    }

    /** The accessor of a private constructor only names erased types, which the source does not. */
    @Test(timeout = 60000)
    public void castsNothingForTheAccessorOfAPrivateConstructor() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Tree<E> {\n" +
            "        private static class Node<E> {\n" +
            "            E value; int pos; Node<E> left;\n" +
            "            private Node(int pos, E obj, Node<E> next) { this.pos = pos; value = obj; left = next; }\n" +
            "            private Node(E e) { this(0, e, null); }\n" +
            "            Node<E> insert(int i, E obj) { return new Node<E>(i, obj, this); }\n" +
            "        }\n" +
            "        Node<E> root;\n" +
            "        void add(int i, E obj) { root = root == null ? new Node<E>(i, obj, null) : root.insert(i, obj); }\n" +
            "    }\n" +
            "    static class Builder<T> {\n" +
            "        private final T left;\n" +
            "        private Builder(T left, T right, String s) { this.left = left; }\n" +
            "        static class Maker<T> {\n" +
            "            T l, r;\n" +
            "            Builder<T> build() { return new Builder<T>(l, r, \"s\"); }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Tree<String> t = new Tree<String>(); t.add(0, \"a\"); t.add(1, \"b\");\n" +
            "        return t.root.value + new Builder.Maker<String>().build().left;\n" +
            "    }\n" +
            "}\n",
            "-g");
        assertFalse(code, code.contains("(Object)"));
    }

    /** javac erases what is read through a cast to a raw type, so the value is cast back to its type. */
    @Test(timeout = 60000)
    public void castsBackWhatIsReadThroughARawCast() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.lang.ref.*;\n" +
            "public class Sample {\n" +
            "    static abstract class Base<K, V> {\n" +
            "        final Map<K, V> map; Iterable<K> keys;\n" +
            "        Base(Map<K, V> m) { map = m; }\n" +
            "        Iterator<K> iterator() { return map.keySet().iterator(); }\n" +
            "    }\n" +
            "    static class Sorted<K, V> extends Base<K, V> {\n" +
            "        Sorted() { super(new TreeMap<K, V>()); }\n" +
            "        K first() { return ((SortedMap<K, V>) map).firstKey(); }\n" +
            "        K at(int i) { return ((List<K>) keys).get(i); }\n" +
            "        K previous() { return ((ListIterator<K>) iterator()).previous(); }\n" +
            "        Object soft;\n" +
            "        K held() { return ((Reference<K>) soft).get(); }\n" +
            "        V typed(Object o) { return ((Map.Entry<K, V>) o).getValue(); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Sorted<String, String> s = new Sorted<String, String>();\n" +
            "        s.map.put(\"a\", \"b\"); s.soft = new SoftReference<String>(\"r\"); s.keys = Arrays.asList(\"k\");\n" +
            "        return s.first() + s.at(0) + s.held() + s.typed(s.map.entrySet().iterator().next());\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A header of a for loop with several expressions cannot also declare a variable. */
    @Test(timeout = 60000)
    public void declaresBeforeTheLoopWhatItsHeaderCannotDeclare() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int parse(byte[] d, int offset, int length) {\n" +
            "        final int len = offset + length;\n" +
            "        offset += 4;\n" +
            "        while (offset + 4 <= len) {\n" +
            "            int tag = d[offset];\n" +
            "            offset += 2;\n" +
            "            if (tag == 1) { return len - offset; }\n" +
            "            offset += 2 + d[offset];\n" +
            "        }\n" +
            "        return -1;\n" +
            "    }\n" +
            "    static int parse2(byte[] d, int offset, int length) {\n" +
            "        for (int len = offset + length, i = (offset += 4); offset + 4 <= len; offset += 2 + d[offset]) {\n" +
            "            if (d[offset] == 1) { return len - offset + i; }\n" +
            "        }\n" +
            "        return -1;\n" +
            "    }\n" +
            "    public static String run() { byte[] d = new byte[20]; return \"\" + parse(d, 0, 20) + parse2(d, 0, 20); }\n" +
            "}\n",
            "-g:none");
    }

    /** A constructor reference written as a class has the result which its call site states. */
    @Test(timeout = 60000)
    public void typesTheClassOfAConstructorReferenceByWhatItsCallSiteStates() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            "    static class Base {}\n" +
            "    static class Derived extends Base {}\n" +
            "    static final Map<String, Supplier<Base>> MAP;\n" +
            "    static List<Supplier<Base>> list = new ArrayList<>();\n" +
            "    static {\n" +
            "        MAP = new HashMap<>();\n" +
            "        MAP.put(\"a\", Derived::new);\n" +
            "        MAP.put(\"b\", Derived::new);\n" +
            "        list.add(Derived::new);\n" +
            "    }\n" +
            "    public static String run() { return \"\" + MAP.size() + list.size(); }\n" +
            "}\n",
            "-g", "--compiler-target", "1.7");
    }

    /** ECJ releases the lock of a synchronized block in a handler which does not store the exception. */
    @Test(timeout = 60000)
    public void leavesNoMonitorExitInWhatAnEclipseSynchronizedBlockReturnsFrom() throws Exception {
        final File original = folder.newFolder("ecj-original");

        try (final InputStream sample = getClass().getResourceAsStream("/ecj/Sample.class")) {
            Files.copy(sample, new File(original, "Sample.class").toPath());
        }

        final String code = decompile(new File(original, "Sample.class").getAbsolutePath());

        assertFalse(code, code.contains("monitorexit"));
        assertEquals(code, run(original), run(compile("ecj-recompiled", "-g", code)));
    }

    /** A value which only its target types leaves the overload open, however many generic calls pass it on. */
    @Test(timeout = 60000)
    public void selectsTheOverloadForAValueWhichOnlyItsTargetTypes() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static abstract class Stream implements java.io.Closeable { public void close() {} }\n" +
            "    static class Zip extends Stream {}\n" +
            "    interface Path {}\n" +
            "    static class Tracker { <C extends java.io.Closeable> C track(C c) { return c; } }\n" +
            "    static <I extends Stream> I open(String name) { return (I) new Zip(); }\n" +
            "    static <T> T same(T[] all, List<T[]> more) { return all[0]; }\n" +
            "    static String expand(Stream s, String to) { return \"stream\" + to; }\n" +
            "    static String expand(Path p, String to) { return \"path\" + to; }\n" +
            "    public static String run() {\n" +
            "        Stream[] all = { new Zip() };\n" +
            "        return expand((Stream) Sample.same(all, null), \"y\") + expand((Stream) new Tracker().track(Sample.<Stream>open(\"a\")), \"x\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Fields and results read through raw casts get back the types which javac erases. */
    @Test(timeout = 60000)
    public void castsBackFieldsAndResultsReadThroughRawCasts() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Holder<T> { T value; List<T> all = new ArrayList<T>(); T get() { return value; } }\n" +
            "    static class Reader<T> {\n" +
            "        Object raw;\n" +
            "        T field() { T t = ((Holder<T>) raw).value; return t; }\n" +
            "        T method() { T t = ((Holder<T>) raw).get(); return t; }\n" +
            "        List<T> list() { return ((Holder<T>) raw).all; }\n" +
            "    }\n" +
            "    static class Grid<T> {\n" +
            "        private Grid(T[][] cells, T one) { this.cells = cells; }\n" +
            "        final T[][] cells;\n" +
            "        static class Maker<T> {\n" +
            "            T[][] cells; T one;\n" +
            "            Grid<T> make() { return new Grid<T>(cells, one); }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Reader<String> r = new Reader<String>();\n" +
            "        Holder<String> h = new Holder<String>();\n" +
            "        h.value = \"v\";\n" +
            "        r.raw = h;\n" +
            "        return r.field() + r.method() + r.list() + new Grid.Maker<String>().make().cells;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A variable which the header of a for loop assigns among others is declared before the loop. */
    @Test(timeout = 60000)
    public void declaresBeforeTheLoopAVariableWhichItsHeaderAssigns() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int sum(int[] d, int from) {\n" +
            "        int last;\n" +
            "        int i;\n" +
            "        int total = 0;\n" +
            "        for (last = d.length - 1, i = from; i <= last; ++i) {\n" +
            "            total += d[i];\n" +
            "        }\n" +
            "        return total;\n" +
            "    }\n" +
            "    public static String run() { return \"\" + sum(new int[] { 1, 2, 3 }, 1); }\n" +
            "}\n",
            "-g:none");
    }

    /** Without debug information, a cast of a variable says nothing of the type it is declared with. */
    @Test(timeout = 60000)
    public void declaresVariablesWiderThanTheirCasts() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Entry { int n; Entry(int n) { this.n = n; } }\n" +
            "    static class Ref extends Entry { Ref() { super(7); } }\n" +
            "    static final List<Object> values = new ArrayList<Object>();\n" +
            "    static final List<Entry> entries = new ArrayList<Entry>();\n" +
            "    static int sum() {\n" +
            "        int total = 0;\n" +
            "        for (Object next : values) {\n" +
            "            if (next instanceof Entry) { total += ((Entry) next).n; }\n" +
            "        }\n" +
            "        for (Entry entry : entries) {\n" +
            "            Ref ref = (Ref) entry;\n" +
            "            total += ref.n + ref.n;\n" +
            "        }\n" +
            "        return total;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        values.add(new Entry(1));\n" +
            "        values.add(\"x\");\n" +
            "        entries.add(new Ref());\n" +
            "        return \"\" + sum();\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** A for-each loop cannot cast its items to a subtype of the elements. */
    @Test(timeout = 60000)
    public void keepsTheIteratorOfALoopWhichCastsItsItems() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Entry { int n; Entry(int n) { this.n = n; } }\n" +
            "    static class Ref extends Entry { Ref() { super(7); } }\n" +
            "    static final List<Entry> entries = new ArrayList<Entry>();\n" +
            "    static int sum() {\n" +
            "        int total = 0;\n" +
            "        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {\n" +
            "            Ref ref = (Ref) it.next();\n" +
            "            total += ref.n + ref.n;\n" +
            "        }\n" +
            "        return total;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        entries.add(new Ref());\n" +
            "        return \"\" + sum();\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** A lambda passed to a raw receiver needs its interface parameterized to use its parameters as it does. */
    @Test(timeout = 60000)
    public void parameterizesTheInterfaceOfALambdaPassedToARawReceiver() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Tuple { int index; int getIndex() { return index; } Tuple(int i) { index = i; } }\n" +
            "    static String sort(int n) {\n" +
            "        List<Tuple> list = new ArrayList<Tuple>();\n" +
            "        for (int i = n; i > 0; --i) { list.add(new Tuple(i)); }\n" +
            "        list.sort((a, b) -> Integer.compare(a.getIndex(), b.getIndex()));\n" +
            "        return \"\" + list.get(0).getIndex();\n" +
            "    }\n" +
            "    static String each(Map<String, Integer> map) {\n" +
            "        List<String> out = new ArrayList<String>();\n" +
            "        map.forEach((k, v) -> { if (v > 2 || map.size() < 256) out.add(k); });\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "    public static String run() { Map<String, Integer> m = new HashMap<String, Integer>(); m.put(\"a\", 3); return sort(3) + each(m); }\n" +
            "}\n",
            "-g:none");
    }

    /** A value added to a list does not change what the parameter which names that list holds. */
    @Test(timeout = 60000)
    public void keepsTheTypeArgumentsOfAParameterWhichAUseContradicts() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Attribute { String type = \"a\"; }\n" +
            "    static class NewAttribute extends Attribute { int n; void add(int i) { n += i; } }\n" +
            "    static void update(List<Attribute> list, Map<String, String> map, int n) {\n" +
            "        if (map != null && map.size() > 0) {\n" +
            "            for (Map.Entry e : map.entrySet()) {\n" +
            "                String name = (String) e.getKey();\n" +
            "                boolean found = false;\n" +
            "                for (Object o : list) {\n" +
            "                    NewAttribute a = (NewAttribute) o;\n" +
            "                    if (a.type.equals(name)) { a.add(n); found = true; break; }\n" +
            "                }\n" +
            "                if (!found) { NewAttribute a = new NewAttribute(); list.add(a); }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        List<Attribute> list = new ArrayList<Attribute>();\n" +
            "        Map<String, String> m = new HashMap<String, String>(); m.put(\"a\", \"b\"); m.put(\"c\", \"d\");\n" +
            "        update(list, m, 2); return \"\" + list.size() + ((NewAttribute) list.get(0)).n;\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** An argument which names a class where its parameter names a variable of this class is passed raw. */
    @Test(timeout = 60000)
    public void passesRawWhatNamesAClassForAVariableOfThisClass() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Entry {}\n" +
            "    static class Zip extends Entry {}\n" +
            "    static class Perf<E extends Entry> {\n" +
            "        private interface It<T extends Entry> { T next(); }\n" +
            "        private static final class ZipIt implements It<Zip> { public Zip next() { return new Zip(); } }\n" +
            "        private String perform(It<E> it) { return it.next() == null ? \"n\" : \"y\"; }\n" +
            "        public String perform(String s) { return s; }\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        public String run(int n) { return perform((It<E>) (It) new ZipIt()); }\n" +
            "    }\n" +
            "    public static String run() { return new Perf<Zip>().run(1); }\n" +
            "}\n",
            "-g:none");
    }

    /** Without debug information, variables of functional interfaces and the lists which take lambdas are raw. */
    @Test(timeout = 60000)
    public void parameterizesTheLambdasOfRawVariablesAndReceivers() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Tuple { int index; Tuple(int i) { index = i; } }\n" +
            "    static String sorted(List<Tuple> a, List<Tuple> b) {\n" +
            "        Comparator<Tuple> order = (x, y) -> x.index - y.index;\n" +
            "        Collections.sort(a, order);\n" +
            "        Collections.sort(b, order);\n" +
            "        return \"\" + a.get(0).index + b.get(0).index;\n" +
            "    }\n" +
            "    static String raw(int n) {\n" +
            "        List<Tuple> list = new ArrayList<Tuple>();\n" +
            "        list.add(new Tuple(n));\n" +
            "        list.add(new Tuple(1));\n" +
            "        list.removeIf(t -> t.index > 1);\n" +
            "        list.forEach(t -> System.getProperty(\"x\"));\n" +
            "        return \"\" + list.get(0).index;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        List<Tuple> a = new ArrayList<Tuple>();\n" +
            "        a.add(new Tuple(2));\n" +
            "        a.add(new Tuple(1));\n" +
            "        return sorted(a, new ArrayList<Tuple>(a)) + raw(3);\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** The method which a lambda implements may be one which its interface inherits. */
    @Test(timeout = 60000)
    public void parameterizesAnInterfaceWhichInheritsItsMethod() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.Consumer;\n" +
            "public class Sample {\n" +
            "    interface Child<T> extends Consumer<T> {}\n" +
            "    static String result = \"\";\n" +
            "    public static String run() {\n" +
            "        Child<String> child = s -> { result += s.trim(); };\n" +
            "        child.accept(\" a \");\n" +
            "        child.accept(\" b \");\n" +
            "        return result;\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** A variable of the invoked method is not the variable of the class which bears its name. */
    @Test(timeout = 60000)
    public void leavesAloneTheVariableWhichAMethodShadows() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.Consumer;\n" +
            "public class Sample<T> {\n" +
            "    static String result = \"\";\n" +
            "    <T> void each(List<T> values, Consumer<T> action) {\n" +
            "        for (T value : values) { action.accept(value); }\n" +
            "    }\n" +
            "    void use(List<String> values) {\n" +
            "        each(values, s -> result += s.trim());\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        new Sample<Integer>().use(Arrays.asList(\" a \", \" b \"));\n" +
            "        return result;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A number whose bits are conditions is not a condition itself. */
    @Test(timeout = 60000)
    public void keepsTheBitsWhichConditionsSet() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int flags(Object base, boolean a, boolean b, boolean c) {\n" +
            "        int flags;\n" +
            "        if (base == null) {\n" +
            "            flags = 0;\n" +
            "        } else {\n" +
            "            flags = (a && b ? 1 : 0) | (c ? 2 : 0) | (a && c ? 4 : 0);\n" +
            "        }\n" +
            "        return flags;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return flags(\"\", true, true, false) + \" \" + flags(\"\", true, true, true) + \" \" + flags(\"\", false, false, true);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Before Java 5, a class literal is read through a helper which javac declares anew. */
    @Test(timeout = 60000)
    public void restoresTheClassLiteralWhichAMonitorKeeps() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.3", "-target", "1.2", "-nowarn"));
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int count;\n" +
            "    public static String run() {\n" +
            "        synchronized (Sample.class) {\n" +
            "            count++;\n" +
            "        }\n" +
            "        return Sample.class.getSimpleName() + \" \" + count;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertFalse(code, code.contains("class$("));
    }

    /** Before Java 8, javac infers Throwable for an exception variable which no argument fixes. */
    @Test(timeout = 60000)
    public void namesTheExceptionWhichNoArgumentFixes() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    private static <T extends Throwable> void rethrow(Throwable e) throws T {\n" +
            "        throw (T) e;\n" +
            "    }\n" +
            "    static Exception asException(Throwable e) throws Exception {\n" +
            "        Sample.<Exception>rethrow(e);\n" +
            "        return null;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        try {\n" +
            "            asException(new IllegalStateException(\"x\"));\n" +
            "        } catch (Exception e) {\n" +
            "            return e.getMessage();\n" +
            "        }\n" +
            "        return \"\";\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A method which returns what an argument binds it to needs a cast where a variable is expected. */
    @Test(timeout = 60000)
    public void castsWhatAnArgumentBindsToTheExpectedVariable() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.io.*;\n" +
            "import java.util.Objects;\n" +
            "public class Sample {\n" +
            "    private InputStream stream = new ByteArrayInputStream(new byte[] { 7 });\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    private <T extends InputStream> T checked() {\n" +
            "        return (T) Objects.requireNonNull(this.stream, \"stream\");\n" +
            "    }\n" +
            "    public static String run() throws IOException {\n" +
            "        ByteArrayInputStream in = new Sample().checked();\n" +
            "        return \"\" + in.read();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A wildcard type agrees with no other: what meets a variable there is passed to the raw type. */
    @Test(timeout = 60000)
    public void passesToTheRawTypeWhatAWildcardCannotTake() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.lang.reflect.Constructor;\n" +
            "public class Sample {\n" +
            "    static class Adapter<T> {\n" +
            "        String write(T value) { return \"w\" + value; }\n" +
            "    }\n" +
            "    static <T> String factory(Class<T> type, Adapter<T> adapter) { return type.getSimpleName(); }\n" +
            "    static class EnumAdapter<E extends Enum<E>> extends Adapter<E> {\n" +
            "        final Class<E> type;\n" +
            "        EnumAdapter(Class<E> type) { this.type = type; }\n" +
            "    }\n" +
            "    static class Tree<T> {\n" +
            "        final List<T> a;\n" +
            "        Tree(List<T> a, Comparator<T> b) { this.a = a; }\n" +
            "    }\n" +
            "    static Adapter<?> get() { return new Adapter<Object>(); }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static String write(Object src) {\n" +
            "        Adapter<?> adapter = get();\n" +
            "        return ((Adapter<Object>) adapter).write(src);\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static <T> T construct(Constructor<? super T> constructor) throws Exception {\n" +
            "        Object[] args = null;\n" +
            "        return (T) constructor.newInstance(args);\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static Object tree(Object instance) {\n" +
            "        List<?> list = instance instanceof List ? (List<?>) instance : null;\n" +
            "        Comparator<?> order = instance instanceof Comparator ? (Comparator<?>) instance : null;\n" +
            "        return new Tree(list, order).a;\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static String register(Class<?> type, Object adapter) {\n" +
            "        return factory(type, (Adapter) adapter);\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static <T> Adapter<T> enums(Class<? super T> raw) {\n" +
            "        Class<? super T> type = raw;\n" +
            "        if (!type.isEnum()) {\n" +
            "            type = type.getSuperclass();\n" +
            "        }\n" +
            "        return new EnumAdapter((Class) type);\n" +
            "    }\n" +
            "    enum Color { RED }\n" +
            "    public static String run() throws Exception {\n" +
            "        String s = write(\"x\") + Sample.<String>construct(String.class.getConstructor()) + tree(new ArrayList<String>());\n" +
            "        return s + register(String.class, new Adapter<String>()) + Sample.<Color>enums(Color.class).getClass().getSimpleName();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** What a receiver bounded from below returns by its variable is a capture, not that variable. */
    @Test(timeout = 60000)
    public void castsTheCaptureWhichASuperBoundReturns() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.lang.reflect.Constructor;\n" +
            "public class Sample {\n" +
            "    interface Maker<T> { T make() throws Exception; }\n" +
            "    interface Reader<T> { String read(); }\n" +
            "    static class Tree<T> {\n" +
            "        final String first;\n" +
            "        Tree(Comparable<T> first, Reader<T> reader) { this.first = first + reader.read(); }\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static <T> Maker<T> maker(Class<? super T> type) throws Exception {\n" +
            "        final Constructor<? super T> constructor = type.getDeclaredConstructor();\n" +
            "        return new Maker<T>() {\n" +
            "            public T make() throws Exception {\n" +
            "                Object[] args = null;\n" +
            "                return (T) constructor.newInstance(args);\n" +
            "            }\n" +
            "        };\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static Object tree(final Object value) {\n" +
            "        Comparable<?> first = null;\n" +
            "        Reader<?> reader = null;\n" +
            "        if (value instanceof String) {\n" +
            "            first = (value instanceof Comparable) ? (Comparable<?>) value : null;\n" +
            "            reader = new Reader<Object>() { public String read() { return \"r\"; } };\n" +
            "        }\n" +
            "        return new Tree(first, reader).first;\n" +
            "    }\n" +
            "    public static String run() throws Exception {\n" +
            "        return \"[\" + Sample.<String>maker(String.class).make() + \"]\" + tree(\"t\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A wildcard value is no instance of what the named type arguments make of a parameter. */
    @Test(timeout = 60000)
    public void passesAWildcardToAConstructorAsRaw() throws Exception {
        compilerOptions.addAll(Arrays.asList("-source", "1.6", "-target", "1.6"));
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static class Token<T> {}\n" +
            "    static class Tree<T> {\n" +
            "        final String text;\n" +
            "        Tree(Comparator<T> order, List<T> list, Token<T> token) { text = (order == null) + \" \" + (list == null); }\n" +
            "    }\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    static Tree<?> tree(Object value, Token<Object> token) {\n" +
            "        final Comparator<?> order = value instanceof Comparator ? (Comparator<?>) value : null;\n" +
            "        final List<?> list = value instanceof List ? (List<?>) value : null;\n" +
            "        Tree<?> result = null;\n" +
            "        if (order != null || list != null) {\n" +
            "            result = new Tree(order, list, token);\n" +
            "        }\n" +
            "        return result;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return tree(new ArrayList<String>(), new Token<Object>()).text;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Every operand of an asserted disjunction stays, however javac branched on them. */
    @Test(timeout = 60000)
    public void keepsEveryOperandOfAnAssertedDisjunction() throws Exception {
        final String code = assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String check(int d, boolean insert) {\n" +
            "        String r = \"\";\n" +
            "        for (int i = 0; i < 2; i++) {\n" +
            "            if (d == 0) {\n" +
            "                r += \"a\";\n" +
            "                if (insert) break;\n" +
            "            } else {\n" +
            "                assert d == -1 || d == 1;\n" +
            "                r += \"b\";\n" +
            "                if (!insert) break;\n" +
            "            }\n" +
            "        }\n" +
            "        return r;\n" +
            "    }\n" +
            "    static void three(int d) {\n" +
            "        assert d == -1 || d == 0 || d == 1 : \"out of range\";\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        three(-1);\n" +
            "        return check(-1, true) + check(1, false) + check(0, true);\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertTrue(code, code.contains("assert d == -1 || d == 1;"));
        assertTrue(code, code.contains("assert d == -1 || d == 0 || d == 1 : \"out of range\";"));
    }

    /** A finally block with a handler of its own is copied to each path, and written once. */
    @Test(timeout = 60000)
    public void writesOnceAFinallyBlockWhichHandlesItsOwnExceptions() throws Exception {
        final String code = assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static int closed;\n" +
            "    static void after() { closed++; }\n" +
            "    static List<String> evaluate(Runnable base) {\n" +
            "        final List<String> errors = new ArrayList<String>();\n" +
            "        try {\n" +
            "            base.run();\n" +
            "        } catch (Throwable t) {\n" +
            "            errors.add(\"body\");\n" +
            "        } finally {\n" +
            "            try {\n" +
            "                after();\n" +
            "            } catch (Throwable t) {\n" +
            "                errors.add(\"after\");\n" +
            "            }\n" +
            "        }\n" +
            "        return errors;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        String s = evaluate(new Runnable() { public void run() { throw new IllegalStateException(); } }).toString();\n" +
            "        s += evaluate(new Runnable() { public void run() { } });\n" +
            "        return s + closed;\n" +
            "    }\n" +
            "}\n",
            "-g");

        assertEquals(code, 2, code.split("after\\(\\);", -1).length);
    }

    /** A loop which counts to less than the length of an array stays a counted loop. */
    @Test(timeout = 60000)
    public void keepsTheBoundWhichStopsShortOfAnArray() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int[][] tables = { { 1 }, { 2 }, { 3 }, { 4 } };\n" +
            "    static int sum(int count) {\n" +
            "        int[][] all = tables;\n" +
            "        int total = 0;\n" +
            "        for (int t = 0; t < count; t++) {\n" +
            "            int[] table = all[t];\n" +
            "            total += table[0];\n" +
            "        }\n" +
            "        return total;\n" +
            "    }\n" +
            "    static int every() {\n" +
            "        int total = 0;\n" +
            "        for (int[] table : tables) {\n" +
            "            total += table[0];\n" +
            "        }\n" +
            "        return total;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return sum(2) + \" \" + every();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A generic class which creates itself as one of its supertypes keeps its own type variable. */
    @Test(timeout = 60000)
    public void keepsTheTypeVariableOfAClassCreatedAsItsSupertype() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Element<T> { T add(T other); }\n" +
            "    static class Real implements Element<Real> {\n" +
            "        final int v;\n" +
            "        Real(int v) { this.v = v; }\n" +
            "        public Real add(Real o) { return new Real(v + o.v); }\n" +
            "    }\n" +
            "    interface Holder<T> { T first(); }\n" +
            "    static class Vec<T extends Element<T>> implements Holder<T> {\n" +
            "        public T first() { return data[0]; }\n" +
            "        Vec(Holder<T> other, boolean deep) { this.data = null; }\n" +
            "        final T[] data;\n" +
            "        Vec(T[] data) { this.data = data; }\n" +
            "        Vec(Vec<T> other, boolean deep) { this.data = deep ? other.data.clone() : other.data; }\n" +
            "        Vec<T> copy() { return new Vec<T>(this, true); }\n" +
            "        T dot(Vec<T> v) {\n" +
            "            T r = data[0];\n" +
            "            for (int i = 0; i < data.length; i++) r = r.add(v.data[i]);\n" +
            "            return r;\n" +
            "        }\n" +
            "        Holder<T> dup() { return new Vec<T>(this, true); }\n" +
            "        T self() { return dot(this); }\n" +
            "        T dot(Holder<T> h) { return h.first(); }\n" +
            "        T[] pick(Vec<T> v) {\n" +
            "            T[] d = (v instanceof Vec) ? ((Vec<T>) v).data : null;\n" +
            "            return d;\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Vec<Real> v = new Vec<Real>(new Real[] { new Real(1), new Real(2) });\n" +
            "        return \"\" + v.copy().self().v + v.pick(v).length;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A cast within a generic class to that class keeps its type variable. */
    @Test(timeout = 60000)
    public void keepsTheTypeVariableOfACastToTheDeclaringClass() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Element<T> { T add(T other); }\n" +
            "    static class Real implements Element<Real> {\n" +
            "        final int v;\n" +
            "        Real(int v) { this.v = v; }\n" +
            "        public Real add(Real o) { return new Real(v + o.v); }\n" +
            "    }\n" +
            "    interface Holder<T extends Element<T>> { T[] toArray(); }\n" +
            "    static class Vec<T extends Element<T>> implements Holder<T> {\n" +
            "        final T[] data;\n" +
            "        Vec(T[] data) { this.data = data; }\n" +
            "        public T[] toArray() { return data.clone(); }\n" +
            "        T first(Holder<T> a, Holder<T> b) {\n" +
            "            final T[] left = (a instanceof Vec) ? ((Vec<T>) a).data : a.toArray();\n" +
            "            final T[] right = (b instanceof Vec) ? ((Vec<T>) b).data : b.toArray();\n" +
            "            return left[0].add(right[0]);\n" +
            "        }\n" +
            "        T dot(Vec<T> v) { return data[0].add(v.data[0]); }\n" +
            "        T of(Holder<T> h) { return dot((Vec<T>) h); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Vec<Real> v = new Vec<Real>(new Real[] { new Real(3) });\n" +
            "        return \"\" + v.first(v, v).v + v.of(v).v;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A cast to another generic class takes the type variable which the value names. */
    @Test(timeout = 60000)
    public void castsToAnotherGenericClassWithTheTypeVariableOfTheValue() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Element<T> { T add(T other); }\n" +
            "    static class Real implements Element<Real> {\n" +
            "        final int v;\n" +
            "        Real(int v) { this.v = v; }\n" +
            "        public Real add(Real o) { return new Real(v + o.v); }\n" +
            "    }\n" +
            "    interface Holder<T extends Element<T>> { T[] toArray(); }\n" +
            "    static class Vec<T extends Element<T>> implements Holder<T> {\n" +
            "        final T[] data;\n" +
            "        Vec(T[] data) { this.data = data; }\n" +
            "        public T[] toArray() { return data.clone(); }\n" +
            "    }\n" +
            "    static class Matrix<T extends Element<T>> {\n" +
            "        T[] row;\n" +
            "        void set(T[] values) { row = values; }\n" +
            "        T copy(Holder<T> h) {\n" +
            "            if (h instanceof Vec) {\n" +
            "                set(((Vec<T>) h).data);\n" +
            "            }\n" +
            "            return row[0];\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + new Matrix<Real>().copy(new Vec<Real>(new Real[] { new Real(4) })).v;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The type expected of a call on this does not rebind the type variable of its own class. */
    @Test(timeout = 60000)
    public void keepsTheTypeVariableOfACallOnThis() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Element<T> { T add(T other); }\n" +
            "    static class Real implements Element<Real> {\n" +
            "        final int v;\n" +
            "        Real(int v) { this.v = v; }\n" +
            "        public Real add(Real o) { return new Real(v + o.v); }\n" +
            "    }\n" +
            "    interface Vector<T extends Element<T>> {\n" +
            "        T dot(Vector<T> v);\n" +
            "        Vector<T> times(T d);\n" +
            "    }\n" +
            "    static class Vec<T extends Element<T>> implements Vector<T> {\n" +
            "        final T x;\n" +
            "        Vec(T x) { this.x = x; }\n" +
            "        public T dot(Vector<T> v) { return x.add(x); }\n" +
            "        public Vector<T> times(T d) { return new Vec<T>(d); }\n" +
            "        public Vector<T> projection(Vector<T> v) { return v.times((T) dot(v).add(v.dot(v))); }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Vec<Real> v = new Vec<Real>(new Real(2));\n" +
            "        return \"\" + v.projection(v).dot(v).v;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Casts which pick an overload or the class of a box are kept. */
    @Test(timeout = 60000)
    public void keepsTheCastsWhichPickAnOverloadOrABox() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static class Base {\n" +
            "        long seen;\n" +
            "        public void setSeed(long seed) { seen = seed; }\n" +
            "    }\n" +
            "    static class Gen extends Base {\n" +
            "        public void setSeed(int seed) { setSeed((long) seed); }\n" +
            "    }\n" +
            "    final int index = 3;\n" +
            "    String show() {\n" +
            "        return String.format(\"%.0f %.0f\", (double) index, (double) length());\n" +
            "    }\n" +
            "    int length() { return 5; }\n" +
            "    static Object add(Object value) {\n" +
            "        if (value instanceof Byte) {\n" +
            "            return new Integer(((Byte) value).byteValue());\n" +
            "        } else if (value instanceof Short) {\n" +
            "            return Integer.valueOf(((Short) value).shortValue());\n" +
            "        } else if (value instanceof Character) {\n" +
            "            return Integer.valueOf(((Character) value).charValue());\n" +
            "        }\n" +
            "        return Integer.valueOf(((Boolean) value).booleanValue() ? 1 : 0);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Gen g = new Gen();\n" +
            "        g.setSeed(7);\n" +
            "        return g.seen + \" \" + new Sample().show() + \" \" + add((byte) 1) + add((short) 2) + add('a') + add(true);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A case which falls through after an if statement keeps falling through. */
    @Test(timeout = 60000)
    public void keepsTheFallThroughAfterAnIfInASwitchSection() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String run(int n, int limit) {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        int state = 20;\n" +
            "        int trits = 0;\n" +
            "        for (;;) {\n" +
            "            switch (state) {\n" +
            "                case 20: {\n" +
            "                    out.append('a');\n" +
            "                }\n" +
            "                case 60: {\n" +
            "                    out.append('b');\n" +
            "                    if (n < limit) {\n" +
            "                        trits = -1;\n" +
            "                        if (n <= 2) {\n" +
            "                            state = 650;\n" +
            "                            continue;\n" +
            "                        }\n" +
            "                        state = 680;\n" +
            "                        continue;\n" +
            "                    }\n" +
            "                    ++trits;\n" +
            "                }\n" +
            "                case 90: {\n" +
            "                    out.append('c').append(trits);\n" +
            "                    if (trits > 0) {\n" +
            "                        state = 700;\n" +
            "                        continue;\n" +
            "                    }\n" +
            "                    n = limit;\n" +
            "                    state = 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 700: {\n" +
            "                    return out.toString();\n" +
            "                }\n" +
            "                case 650: {\n" +
            "                    out.append('d').append(trits);\n" +
            "                    n = limit;\n" +
            "                    state = 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 680: {\n" +
            "                    out.append('e').append(trits);\n" +
            "                    n = limit;\n" +
            "                    state = 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                default: {\n" +
            "                    throw new IllegalStateException();\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return run(1, 5) + \" \" + run(4, 5) + \" \" + run(9, 5);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Finally blocks with loops and branches around their own handlers are written once. */
    @Test(timeout = 60000)
    public void writesOnceAFinallyBlockWithBranchesAroundItsHandlers() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "public class Sample {\n" +
            "    static final StringBuilder log = new StringBuilder();\n" +
            "    static void note(int i) { if (i == 2) throw new IllegalStateException(); log.append(i); }\n" +
            "    static void closeEach(Runnable base, int n) {\n" +
            "        try {\n" +
            "            base.run();\n" +
            "        } finally {\n" +
            "            for (int i = 0; i < n; i++) {\n" +
            "                try {\n" +
            "                    note(i);\n" +
            "                } catch (IllegalStateException e) {\n" +
            "                    log.append('!');\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    static void closeIfOpen(Runnable base, Object resource) {\n" +
            "        try {\n" +
            "            base.run();\n" +
            "        } catch (IllegalStateException e) {\n" +
            "            log.append('c');\n" +
            "        } finally {\n" +
            "            if (resource != null) {\n" +
            "                try {\n" +
            "                    note(resource.hashCode() & 1);\n" +
            "                } catch (RuntimeException e) {\n" +
            "                    log.append('?');\n" +
            "                }\n" +
            "            } else {\n" +
            "                log.append('n');\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    static int guarded(Runnable base, int mode) {\n" +
            "        int result = 0;\n" +
            "        try {\n" +
            "            base.run();\n" +
            "            result = 1;\n" +
            "        } finally {\n" +
            "            try {\n" +
            "                if (mode > 0) {\n" +
            "                    note(mode);\n" +
            "                }\n" +
            "            } catch (IllegalStateException e) {\n" +
            "                log.append('g');\n" +
            "            }\n" +
            "        }\n" +
            "        return result;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        log.setLength(0);\n" +
            "        Runnable ok = new Runnable() { public void run() { log.append('r'); } };\n" +
            "        closeEach(ok, 4);\n" +
            "        closeIfOpen(ok, \"a\");\n" +
            "        closeIfOpen(ok, null);\n" +
            "        return log.toString() + guarded(ok, 2) + guarded(ok, 0) + log;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A section may jump out from several places before it falls through. */
    @Test(timeout = 60000)
    public void keepsTheFallThroughWhichFollowsNestedJumps() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String walk(int limit, int mode) {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        int state = 20;\n" +
            "        int n = 0;\n" +
            "        for (;;) {\n" +
            "            switch (state) {\n" +
            "                case 20: {\n" +
            "                    n++;\n" +
            "                    state = n > 6 ? 0 : 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 60: {\n" +
            "                    out.append('b');\n" +
            "                    if (n < limit) {\n" +
            "                        if (n <= 2) {\n" +
            "                            state = 20;\n" +
            "                            continue;\n" +
            "                        }\n" +
            "                        if (mode == 1) {\n" +
            "                            out.append('m');\n" +
            "                        } else {\n" +
            "                            state = 20;\n" +
            "                            continue;\n" +
            "                        }\n" +
            "                    }\n" +
            "                    out.append('t');\n" +
            "                }\n" +
            "                case 90: {\n" +
            "                    out.append('r');\n" +
            "                    state = 20;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                default: {\n" +
            "                    return out.toString() + n;\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return walk(5, 0) + walk(5, 1) + walk(0, 0);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Both arms of an if statement may jump out before the section falls through. */
    @Test(timeout = 60000)
    public void keepsTheFallThroughWhichFollowsBothArmsOfAnIf() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String walk(int limit, int mode) {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        int state = 20;\n" +
            "        int n = 0;\n" +
            "        for (;;) {\n" +
            "            switch (state) {\n" +
            "                case 20: {\n" +
            "                    n++;\n" +
            "                    state = n > 6 ? 0 : 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 60: {\n" +
            "                    out.append('b');\n" +
            "                    if (n < limit) { if (mode == 1) { out.append((char)109); } else { state = 20; continue; } } else { if (mode == 2) { out.append((char)107); } else { state = 20; continue; } } out.append((char)116);\n" +
            "                }\n" +
            "                case 90: {\n" +
            "                    out.append('r');\n" +
            "                    state = 20;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                default: {\n" +
            "                    return out.toString() + n;\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return walk(5, 0) + walk(5, 1) + walk(5, 2) + walk(0, 0) + walk(0, 2);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Where the section cannot simply be rearranged, a labelled block is left to fall through. */
    @Test(timeout = 60000)
    public void breaksOutOfALabelledSectionToFallThrough() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String walk(int limit, int mode) {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        int state = 20;\n" +
            "        int n = 0;\n" +
            "        for (;;) {\n" +
            "            switch (state) {\n" +
            "                case 20: {\n" +
            "                    n++;\n" +
            "                    state = n > 6 ? 0 : 60;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 60: {\n" +
            "                    out.append('b');\n" +
            "                    if (n < limit) { if (mode == 1) { state = 20; continue; } out.append((char)109); } else { state = 20; if (mode == 2) { continue; } out.append((char)107); continue; }\n" +
            "                }\n" +
            "                case 90: {\n" +
            "                    out.append('r');\n" +
            "                    state = 20;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                default: {\n" +
            "                    return out.toString() + n;\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return walk(5, 0) + walk(5, 1) + walk(5, 2) + walk(0, 0) + walk(0, 2);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Loop bounds taken from the length of an array, and boxes of another type, keep their meaning. */
    @Test(timeout = 60000)
    public void keepsLoopBoundsAndTheClassOfEachBox() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int[] values = { 5, 7, 11, 13 };\n" +
            "    static String describe(Object o) { return \"o:\" + o.getClass().getSimpleName(); }\n" +
            "    static String wide(double v) { return \"d:\" + v; }\n" +
            "    static String loops(boolean on) {\n" +
            "        int[] all = values;\n" +
            "        int total = 0;\n" +
            "        int other = 0;\n" +
            "        int n;\n" +
            "        n = all.length;\n" +
            "        other = 3;\n" +
            "        for (int i = 0; i < n; i++) {\n" +
            "            total = total * 3 + all[i];\n" +
            "        }\n" +
            "        int m = all.length, k = 2;\n" +
            "        if (on) {\n" +
            "            for (int i = 0; i < m; i++) {\n" +
            "                total = total * 3 + all[i] + k + other;\n" +
            "            }\n" +
            "        }\n" +
            "        for (int i = 0; i < all.length - 1; i++) {\n" +
            "            total = total * 3 + all[i];\n" +
            "        }\n" +
            "        return \"\" + total;\n" +
            "    }\n" +
            "    static String boxes(Integer i, Long l, Short s, Character c) {\n" +
            "        return wide((double) i) + wide((double) l) + describe((int) (short) s) + describe((long) (int) i)\n" +
            "            + describe((double) i) + describe((int) (char) c) + describe((long) l);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return loops(true) + loops(false) + boxes(1, 2L, (short) 3, 'x');\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Several jumps may leave a labelled block for the end of its switch section. */
    @Test(timeout = 60000)
    public void keepsTheJumpsOutOfALabelledBlockInASwitchSection() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static String walk(int limit, int mode) {\n" +
            "        StringBuilder out = new StringBuilder();\n" +
            "        int state = 20;\n" +
            "        int n = 0;\n" +
            "        while (n < 12) {\n" +
            "            n++;\n" +
            "            switch (state) {\n" +
            "                case 20: {\n" +
            "                    out.append('a');\n" +
            "                    skip: {\n" +
            "                        if (n < limit) {\n" +
            "                            if (mode == 1) {\n" +
            "                                break skip;\n" +
            "                            }\n" +
            "                            out.append('m');\n" +
            "                            if (mode == 2) {\n" +
            "                                break skip;\n" +
            "                            }\n" +
            "                            state = 60;\n" +
            "                            continue;\n" +
            "                        }\n" +
            "                        out.append('z');\n" +
            "                    }\n" +
            "                }\n" +
            "                case 60: {\n" +
            "                    out.append('b');\n" +
            "                    state = 90;\n" +
            "                    continue;\n" +
            "                }\n" +
            "                case 90: {\n" +
            "                    out.append('c');\n" +
            "                    one: {\n" +
            "                        if (n < limit) {\n" +
            "                            out.append('p');\n" +
            "                            if (mode == 0) {\n" +
            "                                break one;\n" +
            "                            }\n" +
            "                            out.append('q');\n" +
            "                        }\n" +
            "                        out.append('r');\n" +
            "                    }\n" +
            "                    out.append('s');\n" +
            "                }\n" +
            "                default: {\n" +
            "                    out.append('d');\n" +
            "                    state = 20;\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "        return out.toString();\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return walk(20, 0) + walk(20, 1) + walk(20, 2) + walk(20, 3) + walk(0, 0);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Finally blocks with several handlers, loops and switches keep their behaviour. */
    @Test(timeout = 60000)
    public void keepsFinallyBlocksWithSeveralHandlers() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static final StringBuilder log = new StringBuilder();\n" +
            "    static void note(int i) {\n" +
            "        if (i == 2) throw new IllegalStateException();\n" +
            "        if (i == 3) throw new IllegalArgumentException();\n" +
            "        log.append(i);\n" +
            "    }\n" +
            "    static void mixed(Runnable base, int n) {\n" +
            "        try {\n" +
            "            base.run();\n" +
            "        } catch (UnsupportedOperationException e) {\n" +
            "            log.append('u');\n" +
            "        } finally {\n" +
            "            int i = 0;\n" +
            "            while (i < n) {\n" +
            "                try {\n" +
            "                    note(i);\n" +
            "                } catch (IllegalStateException e) {\n" +
            "                    log.append('s');\n" +
            "                } catch (IllegalArgumentException e) {\n" +
            "                    log.append('a');\n" +
            "                } finally {\n" +
            "                    log.append('.');\n" +
            "                }\n" +
            "                i++;\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    static void choose(Runnable base, int n) {\n" +
            "        try {\n" +
            "            base.run();\n" +
            "        } catch (UnsupportedOperationException e) {\n" +
            "            log.append('u');\n" +
            "        } finally {\n" +
            "            switch (n) {\n" +
            "                case 0: log.append('z'); break;\n" +
            "                case 2:\n" +
            "                    try { note(n); } catch (IllegalStateException e) { log.append('s'); }\n" +
            "                    break;\n" +
            "                default: log.append('d');\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        log.setLength(0);\n" +
            "        Runnable ok = new Runnable() { public void run() { log.append('r'); } };\n" +
            "        Runnable bad = new Runnable() { public void run() { throw new UnsupportedOperationException(); } };\n" +
            "        mixed(ok, 5);\n" +
            "        mixed(bad, 2);\n" +
            "        choose(ok, 0);\n" +
            "        choose(bad, 2);\n" +
            "        choose(ok, 7);\n" +
            "        return log.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Bounds which are not the length of the looped array, assertions and unboxing casts. */
    @Test(timeout = 60000)
    public void keepsOtherBoundsAssertionsAndUnboxingCasts() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    int[] own = { 2, 3, 5 };\n" +
            "    static int[] left = { 1, 2, 3, 4 };\n" +
            "    static int[] right = { 7, 8 };\n" +
            "    static String describe(Object o) { return \"o:\" + o.getClass().getSimpleName() + o; }\n" +
            "    String bounds() {\n" +
            "        int[] a = left;\n" +
            "        int[] b = right;\n" +
            "        int total = 0;\n" +
            "        int n = b.length;\n" +
            "        for (int i = 0; i < n; i++) total = total * 3 + a[i];\n" +
            "        n = 3;\n" +
            "        for (int i = 0; i < n; i++) total = total * 3 + a[i];\n" +
            "        n = own.length;\n" +
            "        for (int i = 0; i < n; i++) total = total * 3 + a[i];\n" +
            "        n = a.length;\n" +
            "        {\n" +
            "            for (int i = 0; i < n; i++) total = total * 3 + a[i];\n" +
            "        }\n" +
            "        n = a.length - 1;\n" +
            "        for (int i = 0; i < n; i++) total = total * 3 + a[i];\n" +
            "        return \"\" + total;\n" +
            "    }\n" +
            "    static void check(int d, boolean a, boolean b) {\n" +
            "        assert d > 0;\n" +
            "        assert a || b : \"either\";\n" +
            "        assert !(a && b) : d;\n" +
            "        assert d == 1 || d == 2 || a && b;\n" +
            "    }\n" +
            "    static String casts(Object o, Object p, Integer i) {\n" +
            "        return describe((long) (int) (Integer) o) + describe((char) (int) (Integer) o) + describe((double) (short) (Short) p)\n" +
            "            + describe((int) (short) (Short) p) + describe((float) i) + describe((long) ((int) i + 1)) + describe(Long.valueOf((long) (double) i));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        check(1, true, false);\n" +
            "        return new Sample().bounds() + casts(65, (short) 4, 9);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A cast which erases the result of a method reference, or lacks parentheses as its target, does not compile. */
    @Test
    public void keepsCastsAndParenthesesAroundStreamsAndReferences() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static List<String> toList(final String... filters) {\n" +
            "        return Stream.of(Objects.requireNonNull(filters, \"filters\")).map(Objects::requireNonNull).collect(Collectors.toList());\n" +
            "    }\n" +
            "    static Set<String> keys(final List<Map.Entry<String, Object>> list) {\n" +
            "        return list.stream().map(Map.Entry::getKey).collect(Collectors.toSet());\n" +
            "    }\n" +
            "    static List<String> upper(final List<String> list) {\n" +
            "        return list.stream().map(String::toUpperCase).collect(Collectors.toCollection(ArrayList::new));\n" +
            "    }\n" +
            "    static void addAll(final List<String> out, final String... in) {\n" +
            "        Stream.of(Objects.requireNonNull(in, \"in\")).forEach(out::add);\n" +
            "    }\n" +
            "    static boolean flag(final Object[] holder) {\n" +
            "        if ((boolean) holder[0]) {\n" +
            "            return false;\n" +
            "        }\n" +
            "        holder[0] = true;\n" +
            "        return true;\n" +
            "    }\n" +
            "    static byte[] read(final Object input) throws Exception {\n" +
            "        final IntSupplier s = ((java.io.InputStream) Objects.requireNonNull(input, \"input\"))::hashCode;\n" +
            "        return new byte[0];\n" +
            "    }\n" +
            "    static <T extends Appendable> T id(T t) { return t; }\n" +
            "    static final class W<T extends Appendable> { final T t; W(T t) { this.t = t; } }\n" +
            "    static W<Appendable> writer(final Appendable appendable) {\n" +
            "        if (appendable instanceof StringBuffer) {\n" +
            "            return null;\n" +
            "        }\n" +
            "        return new W<>(appendable);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final List<String> out = new ArrayList<>();\n" +
            "        addAll(out, \"a\", \"b\");\n" +
            "        final List<Map.Entry<String, Object>> l = new ArrayList<>();\n" +
            "        l.add(new AbstractMap.SimpleEntry<String, Object>(\"k\", 1));\n" +
            "        return toList(\"x\", \"y\") + \" \" + keys(l) + upper(out) + out + flag(new Object[] { false }) + (writer(new StringBuilder()).t == null);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Only its cast unboxes an Object tested as a condition. */
    @Test
    public void keepsUnboxingCastsInConditions() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static boolean a(final Object[] h) { return (boolean) h[0]; }\n" +
            "    static int b(final Object[] h) { if ((Boolean) h[0]) { return 1; } return 0; }\n" +
            "    static int c(final Object o) { return (boolean) o ? 1 : 2; }\n" +
            "    static boolean d(final Object[] h) { return !(Boolean) h[0]; }\n" +
            "    static int e(final Object[] h) { if ((Integer) h[0] > 0) { return (char) (Character) h[1]; } return (int) h[0]; }\n" +
            "    static int f(final Object[] h) { int n = 0; while ((boolean) h[0]) { h[0] = false; n++; } return n; }\n" +
            "    public static String run() { return \"\" + a(new Object[] { true }) + b(new Object[] { true }) + c(true) + d(new Object[] { true }) + e(new Object[] { 1, 'a' }) + f(new Object[] { true }); }\n" +
            "}\n",
            "-g");
    }

    /** A conditional choosing a lambda, and a generic method called with this, are typed without casts. */
    @Test
    public void typesLambdasAndVarargsFromTheirTargets() throws Exception {
        assertRoundTripsOf(
            "import java.io.IOException;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    interface IOFn<T, R> {\n" +
            "        R apply(T t) throws IOException;\n" +
            "        default Function<T, R> asFunction() {\n" +
            "            return t -> apply2(this, t);\n" +
            "        }\n" +
            "    }\n" +
            "    static <T, R> R apply2(final IOFn<T, R> f, final T t) {\n" +
            "        try { return f.apply(t); } catch (IOException e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    static final class And {\n" +
            "        final List<String> all = new ArrayList<>();\n" +
            "        void add(final String s) { all.add(s); }\n" +
            "        void add(final String... s) { for (String x : s) add(x); }\n" +
            "        And(final String... f) { Stream.of(Objects.requireNonNull(f, \"f\")).forEach(this::add); }\n" +
            "    }\n" +
            "    static final class W<T extends Appendable> { final T t; W(T t) { this.t = t; } }\n" +
            "    static Object writer(final Appendable appendable) {\n" +
            "        if (appendable instanceof StringBuffer) {\n" +
            "            return null;\n" +
            "        }\n" +
            "        return new W<>(appendable);\n" +
            "    }\n" +
            "    static <T> T first(final Stream<T> s, final T identity) {\n" +
            "        final Object none = \"none\";\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        T t = (T) none;\n" +
            "        return s.findFirst().orElse(t);\n" +
            "    }\n" +
            "    static int w(CharSequence c, String s) { return 1; }\n" +
            "    static int w(StringBuffer c, Integer s) { return 2; }\n" +
            "    static int w(CharSequence c, Integer s) { return 3; }\n" +
            "    static BiFunction<Integer, Integer, Integer> pick(final BiFunction<Integer, Integer, Integer> f) {\n" +
            "        return f != null ? f : (a, b) -> a + b;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final IOFn<String, Integer> len = String::length;\n" +
            "        return \"\" + len.asFunction().apply(\"abc\") + new And(\"a\", \"b\").all + (writer(new StringBuilder()) != null)\n" +
            "                + first(Stream.of(\"z\"), \"i\") + w(\"x\", (String) null) + w(\"x\", (Integer) null) + pick(null).apply(1, 2);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** An array cast to the erasure of a varargs parameter still binds its type variable. */
    @Test
    public void typesArraysSpreadIntoVarargsMethods() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    final List<String> all = new ArrayList<>();\n" +
            "    void add(final String s) { all.add(s); }\n" +
            "    void add(final String... s) { for (String x : s) add(x); }\n" +
            "    void a(final String... f) { Stream.of(f).forEach(this::add); }\n" +
            "    void b(final String[] f) { Stream.of(Objects.requireNonNull(f, \"f\")).forEach(this::add); }\n" +
            "    void c(final List<String> f) { f.stream().forEach(this::add); }\n" +
            "    void d(final String[] f) { Arrays.stream(f).forEach(this::add); }\n" +
            "    void e(final String f) { Stream.of(f).forEach(this::add); }\n" +
            "    public static String run() {\n" +
            "        final Sample s = new Sample();\n" +
            "        s.a(\"a\"); s.b(new String[] { \"b\" }); s.c(Arrays.asList(\"c\")); s.d(new String[] { \"d\" }); s.e(\"e\");\n" +
            "        return s.all.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A field naming its class's variables is seen through the arguments of its receiver. */
    @Test
    public void seesFieldTypesThroughSwappedTypeArguments() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final class Bi<K, V> {\n" +
            "        Bi<V, K> inverse;\n" +
            "        final Map<K, V> map;\n" +
            "        Bi(final Map<K, V> map) { this.map = map; }\n" +
            "        Bi<V, K> inverseOf() {\n" +
            "            if (inverse == null) {\n" +
            "                inverse = new Bi<V, K>(new HashMap<V, K>());\n" +
            "                inverse.inverse = this;\n" +
            "            }\n" +
            "            return inverse;\n" +
            "        }\n" +
            "    }\n" +
            "    interface Trans<I, O> { O transform(I i); }\n" +
            "    static final class It<I, O> {\n" +
            "        final Iterator<? extends I> it; final Trans<? super I, ? extends O> t;\n" +
            "        It(Iterator<? extends I> it, Trans<? super I, ? extends O> t) { this.it = it; this.t = t; }\n" +
            "        O next() { return t.transform(it.next()); }\n" +
            "    }\n" +
            "    static <K, V> String entries(final K key, final List<V> values) {\n" +
            "        final Trans<V, Map.Entry<K, V>> tr = v -> new AbstractMap.SimpleImmutableEntry<K, V>(key, v);\n" +
            "        return new It<V, Map.Entry<K, V>>(values.iterator(), tr).next().toString();\n" +
            "    }\n" +
            "    static Set<Map.Entry<Object, Object>> props(final Map<Object, Object> m) {\n" +
            "        return m.keySet().stream().map(k -> new AbstractMap.SimpleEntry<>(k, m.get(k))).collect(Collectors.toCollection(LinkedHashSet::new));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Map<Object, Object> m = new HashMap<>();\n" +
            "        m.put(\"a\", 1);\n" +
            "        return (new Bi<String, Integer>(null).inverseOf().inverse != null) + entries(\"k\", Arrays.asList(1)) + props(m);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A raw creation as a lambda's value leaves what collects it unknown. */
    @Test
    public void statesTypeArgumentsOfPairsCreatedInLambdas() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static Object a(Object k, Object v) { return new AbstractMap.SimpleEntry<>(k, v); }\n" +
            "    static Function<Object, Object> b(Map<Object, Object> m) { return k -> new AbstractMap.SimpleEntry<>(k, m.get(k)); }\n" +
            "    static Supplier<Object> c(Object k) { return () -> new AbstractMap.SimpleEntry<>(k, k); }\n" +
            "    static Function<String, Object> d() { return k -> { Object o = new ArrayList<>(Arrays.asList(k)); return o; }; }\n" +
            "    public static String run() { return \"\" + a(1, 2) + b(new HashMap<>()).apply(\"z\") + c(3).get() + d().apply(\"q\"); }\n" +
            "}\n",
            "-g");
    }

    /** Nothing carries the type of a chain back to the generic method which starts it. */
    @Test
    public void namesTheTypeArgumentsOfBuilderChains() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final class J<T> {\n" +
            "        String d; BiFunction<StringBuilder, T, StringBuilder> f;\n" +
            "        static <T> B<T> builder() { return new B<>(); }\n" +
            "    }\n" +
            "    static final class B<T> implements Supplier<J<T>> {\n" +
            "        String d; BiFunction<StringBuilder, T, StringBuilder> f;\n" +
            "        B<T> setD(String d) { this.d = d; return this; }\n" +
            "        B<T> setF(BiFunction<StringBuilder, T, StringBuilder> f) { this.f = f; return this; }\n" +
            "        public J<T> get() { J<T> j = new J<>(); j.d = d; j.f = f; return j; }\n" +
            "    }\n" +
            "    static final J<Class<?>> JOINER;\n" +
            "    static final ThreadLocal<Set<Class<?>>> VISITING;\n" +
            "    static {\n" +
            "        JOINER = J.<Class<?>>builder().setD(\" & \").setF((a, e) -> a.append(e.getName())).get();\n" +
            "        VISITING = ThreadLocal.withInitial(() -> Collections.newSetFromMap(new IdentityHashMap<>()));\n" +
            "    }\n" +
            "    static <E extends Enum<E>> long vector(final Iterable<? extends E> values, final Class<E> c) {\n" +
            "        final EnumSet<E> condensed = EnumSet.noneOf(c);\n" +
            "        values.forEach(constant -> condensed.add(Objects.requireNonNull(constant, \"x\")));\n" +
            "        return condensed.size();\n" +
            "    }\n" +
            "    static <E> Collector<E, ?, String> joining(final CharSequence sep) {\n" +
            "        return Collector.of(() -> new StringJoiner(sep), (j, t) -> j.add(String.valueOf(t)), StringJoiner::merge, StringJoiner::toString);\n" +
            "    }\n" +
            "    static Collector<Object, ?, String> concat() {\n" +
            "        return Collector.of(StringBuilder::new, StringBuilder::append, StringBuilder::append, StringBuilder::toString);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        VISITING.get().add(String.class);\n" +
            "        return JOINER.f.apply(new StringBuilder(), String.class).toString() + VISITING.get().size()\n" +
            "            + vector(Arrays.asList(Thread.State.NEW), Thread.State.class) + Stream.of(\"a\", \"b\").collect(joining(\",\")) + Stream.<Object>of(1, 2).collect(concat());\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Functions passed to a constructor type the variables which erasure lost. */
    @Test
    public void leavesTypeArgumentsToInferenceBesideFunctions() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final class C<T, A, R> implements Collector<T, A, R> {\n" +
            "        final Supplier<A> s; final BiConsumer<A, T> a; final BinaryOperator<A> m; final Function<A, R> f;\n" +
            "        C(Supplier<A> s, BiConsumer<A, T> a, BinaryOperator<A> m, Function<A, R> f) { this.s = s; this.a = a; this.m = m; this.f = f; }\n" +
            "        public Supplier<A> supplier() { return s; }\n" +
            "        public BiConsumer<A, T> accumulator() { return a; }\n" +
            "        public BinaryOperator<A> combiner() { return m; }\n" +
            "        public Function<A, R> finisher() { return f; }\n" +
            "        public Set<Characteristics> characteristics() { return Collections.emptySet(); }\n" +
            "    }\n" +
            "    static Collector<Object, ?, String> concat() {\n" +
            "        return new C<>(StringBuilder::new, StringBuilder::append, StringBuilder::append, StringBuilder::toString);\n" +
            "    }\n" +
            "    static Collector<Object, ?, String> join(final String d, final Function<Object, String> fn) {\n" +
            "        return new C<>(() -> new StringJoiner(d), (a, t) -> a.add(fn.apply(t)), StringJoiner::merge, StringJoiner::toString);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return Stream.<Object>of(1, 2).collect(concat()) + Stream.<Object>of(1, 2).collect(join(\"-\", String::valueOf));\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A finally block nested in another one is copied to its catch clauses once. */
    @Test
    public void removesTheFinallyCopyOfACatchInsideAFinallyBlock() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static final StringBuilder log = new StringBuilder();\n" +
            "    static void step(final boolean fail) {\n" +
            "        if (fail) { throw new IllegalStateException(); }\n" +
            "        log.append('r');\n" +
            "    }\n" +
            "    static void nested(final boolean a, final boolean b) {\n" +
            "        try {\n" +
            "            step(a);\n" +
            "        }\n" +
            "        finally {\n" +
            "            try {\n" +
            "                step(b);\n" +
            "            }\n" +
            "            catch (IllegalStateException e) {\n" +
            "                log.append('g');\n" +
            "            }\n" +
            "            finally {\n" +
            "                log.append('f');\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        log.setLength(0);\n" +
            "        nested(false, false);\n" +
            "        nested(false, true);\n" +
            "        try { nested(true, false); } catch (IllegalStateException e) { log.append('x'); }\n" +
            "        return log.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A break leaving a loop from a catch clause inside a finally block is kept. */
    @Test
    public void keepsTheBreakOfACatchInsideALoopOfAFinallyBlock() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static final StringBuilder log = new StringBuilder();\n" +
            "    static void step(final int i) {\n" +
            "        if (i == 1) { throw new IllegalArgumentException(); }\n" +
            "        log.append('r');\n" +
            "    }\n" +
            "    static void mixed(final int n) {\n" +
            "        try {\n" +
            "            step(0);\n" +
            "        }\n" +
            "        finally {\n" +
            "            int i = 0;\n" +
            "            while (i < n) {\n" +
            "                try {\n" +
            "                    step(i++);\n" +
            "                }\n" +
            "                catch (IllegalArgumentException e) {\n" +
            "                    log.append('a');\n" +
            "                    break;\n" +
            "                }\n" +
            "                finally {\n" +
            "                    log.append('f');\n" +
            "                }\n" +
            "            }\n" +
            "            log.append('z');\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        log.setLength(0);\n" +
            "        mixed(3);\n" +
            "        return log.toString();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /**
     * ECJ passes a value from one type variable to another without any check, and casts to the erasure of an array of a
     * variable.  A static method cannot name the variables of its class.
     */
    @Test
    public void writesTheCastsBetweenVariablesWhichEcjLeavesOut() throws Exception {
        final File classes = folder.newFolder("ecjvariables");

        Files.copy(getClass().getResourceAsStream("/class/ecjvariables/Sample.class"), new File(classes, "Sample.class").toPath());

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertEquals(code, run(classes), run(compile("ecjvariables-recompiled", "-g", code)));
    }

    /** Without debug information a map has no type arguments, and a cast to wildcards would bind captures. */
    @Test
    public void passesARawValueToAGenericMethodAsItIs() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final Map<Integer, String> CODES;\n" +
            "    static {\n" +
            "        final Map<Integer, String> map = new HashMap<>();\n" +
            "        for (final String s : new String[] { \"a\", \"bb\" }) {\n" +
            "            map.put(s.length(), s);\n" +
            "        }\n" +
            "        CODES = Collections.unmodifiableMap(map);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return CODES.toString();\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** A field may name a variable of an outer class, and a conditional may choose between functions and others. */
    @Test
    public void keepsFieldsOfInnerClassesAndConditionalsChoosingFunctions() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final class Outer<T> {\n" +
            "        final class Inner<U> {\n" +
            "            List<T> outers;\n" +
            "            Map<U, T> both;\n" +
            "            List<String> fixed;\n" +
            "        }\n" +
            "\n" +
            "        @SuppressWarnings(\"unchecked\")\n" +
            "        String fill(final Object values, final Object map) {\n" +
            "            final Inner<Integer> inner = new Inner<>();\n" +
            "            inner.outers = (List<T>) values;\n" +
            "            inner.both = (Map<Integer, T>) map;\n" +
            "            inner.fixed = (List<String>) values;\n" +
            "            return \"\" + inner.outers + inner.both + inner.fixed;\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    static List<String> shared;\n" +
            "\n" +
            "    static String pick(final boolean first, final boolean second, final Function<String, String> given) {\n" +
            "        final Function<String, String> nested = first ? (second ? x -> x + 1 : x -> x + 2) : x -> x + 3;\n" +
            "        final Function<String, String> mixed = first ? given : second ? String::trim : x -> x + 4;\n" +
            "        final Function<String, String> absent = first ? x -> x + 5 : null;\n" +
            "        final Function<String, String> present = second ? null : x -> x + 6;\n" +
            "        return nested.apply(\"a\") + mixed.apply(\"b\")\n" +
            "            + (absent == null ? \"-\" : absent.apply(\"c\")) + (present == null ? \"-\" : present.apply(\"d\"));\n" +
            "    }\n" +
            "\n" +
            "    @SuppressWarnings(\"unchecked\")\n" +
            "    public static String run() {\n" +
            "        final Object values = new ArrayList<>(Arrays.asList(\"v\"));\n" +
            "        shared = (List<String>) values;\n" +
            "        return new Outer<String>().fill(values, new HashMap<Integer, String>()) + shared\n" +
            "            + pick(true, true, x -> x + \"g\") + pick(false, false, null) + pick(false, true, null);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A method reference passed to a raw receiver needs its interface stated. */
    @Test
    public void typesMethodReferencesPassedToRawReceivers() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static void close(final String s) {\n" +
            "    }\n" +
            "    static long sum(final int n) {\n" +
            "        final List<Integer> list = new LinkedList<>();\n" +
            "        for (int i = 0; i < n; i++) {\n" +
            "            list.add(i);\n" +
            "        }\n" +
            "        final List<String> names = new ArrayList<>();\n" +
            "        names.add(\"q\");\n" +
            "        names.forEach(Sample::close);\n" +
            "        return list.stream().mapToLong(Integer::longValue).sum() + names.size();\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + sum(4);\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** Nothing but the method reference types the call which starts a chain. */
    @Test
    public void typesAMethodReferenceWhichStartsAChain() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static List<String> sorted(final Map<String, Integer> frequency) {\n" +
            "        final List<String> candidates = new ArrayList<>(frequency.keySet());\n" +
            "        candidates.sort(Comparator.<String>comparingInt(frequency::get).reversed().thenComparing(Comparator.<String>naturalOrder()));\n" +
            "        return candidates;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Map<String, Integer> counts = new HashMap<>();\n" +
            "        counts.put(\"a\", 1);\n" +
            "        counts.put(\"b\", 2);\n" +
            "        return \"\" + sorted(counts);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Java cannot jump into a try block, so the label goes in front of it. */
    @Test
    public void keepsATryBlockWhichAJumpEnters() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static int divide(int a, int b, String s) {\n" +
            "        if ((a < 0 && b > 0) || (a > 0 && b < 0)) {\n" +
            "            try {\n" +
            "                return Integer.parseInt(s) * -1;\n" +
            "            } catch (final NumberFormatException e) {\n" +
            "                return 1;\n" +
            "            }\n" +
            "        }\n" +
            "        try {\n" +
            "            return Integer.parseInt(s);\n" +
            "        } catch (final NumberFormatException e) {\n" +
            "            return 2;\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + divide(1, 1, \"7\") + divide(-1, 1, \"7\") + divide(1, -1, \"x\") + divide(1, 1, \"x\") + divide(-1, -1, \"5\");\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A builder passed to this(..) is typed by what the constructor declares. */
    @Test
    public void statesTheTypeArgumentsOfAChainPassedToAnotherConstructor() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    static final class Diff<T> {\n" +
            "        static final class Builder<T> {\n" +
            "            T value;\n" +
            "            Builder<T> setValue(final T value) { this.value = value; return this; }\n" +
            "        }\n" +
            "        static <T> Builder<T> builder() { return new Builder<>(); }\n" +
            "        final T value;\n" +
            "        private Diff(final Builder<T> b) { value = b.value; }\n" +
            "        Diff(final T value) {\n" +
            "            this(Diff.<T>builder().setValue(value));\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + new Diff<String>(\"v\").value;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Two unrelated interfaces declare the same method once their variables are bound. */
    @Test
    public void castsAReceiverToTheInterfaceItsCallWasMadeThrough() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n" +
            "    interface Vec<V extends Vec<V>> { double distance(V v); }\n" +
            "    interface Pt<P extends Pt<P>> { double distance(P p); }\n" +
            "    abstract static class EV<V extends EV<V>> implements Vec<V>, Pt<V> {\n" +
            "    }\n" +
            "    static final class V1 extends EV<V1> {\n" +
            "        public double distance(V1 o) { return 1; }\n" +
            "    }\n" +
            "    abstract static class Sphere<V extends EV<V>> {\n" +
            "        V center;\n" +
            "        double classify(V pt) {\n" +
            "            return ((Pt<V>) center).distance(pt);\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        Sphere<V1> s = new Sphere<V1>() {};\n" +
            "        s.center = new V1();\n" +
            "        return \"\" + s.classify(new V1());\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A generic call or a raw value types a creation which a lambda returns. */
    @Test
    public void leavesTheTypeArgumentsOfACreationInALambdaToInference() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static final class It<T> implements Iterator<T> {\n" +
            "        private final Function<? super String, T> fn;\n" +
            "        private int i;\n" +
            "        It(final Function<? super String, T> fn) { this.fn = fn; }\n" +
            "        public boolean hasNext() { return i < 2; }\n" +
            "        public T next() { return fn.apply(\"s\" + i++); }\n" +
            "    }\n" +
            "    static Iterable<String> names() {\n" +
            "        return () -> new It<>(Function.identity());\n" +
            "    }\n" +
            "    static <T> Iterable<T> mapped(final Function<String, T> fn) {\n" +
            "        final Iterable<T> iterable = () -> new It<>(fn);\n" +
            "        return iterable;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        String r = \"\";\n" +
            "        for (String s : names()) r += s;\n" +
            "        for (Integer n : mapped(String::length)) r += n;\n" +
            "        return r;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A class literal binds one variable, and its bound the other. */
    @Test
    public void bindsTheVariablesOfAClassThroughItsClassLiteralArgument() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    interface Pt<P extends Pt<P>> { }\n" +
            "    static final class V3 implements Pt<V3> { }\n" +
            "    interface Plane<P extends Pt<P>> { }\n" +
            "    interface Sub<P extends Pt<P>> { }\n" +
            "    interface PlaneSub extends Sub<V3> { }\n" +
            "    static final class Pl implements Plane<V3> { }\n" +
            "    static final class Builder<P extends Pt<P>, S extends Sub<P>> {\n" +
            "        private final Class<S> type;\n" +
            "        Builder(final Class<S> type) { this.type = type; }\n" +
            "        List<S> build(final Iterable<? extends Plane<P>> planes) {\n" +
            "            return new ArrayList<S>();\n" +
            "        }\n" +
            "    }\n" +
            "    static List<PlaneSub> facets(final Iterable<? extends Pl> planes) {\n" +
            "        final List<PlaneSub> facets = new Builder<V3, PlaneSub>(PlaneSub.class).build(planes);\n" +
            "        return facets;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + facets(new ArrayList<Pl>()).size();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A null picks its overload by a cast, and a wildcard says nothing to cast an argument to. */
    @Test
    public void castsArgumentsAndFieldsOnlyWhereTheCompilerNeedsIt() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n" +
            "import java.nio.charset.Charset;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static String write(StringBuffer data, OutputStream out) {\n" +
            "        return write(data, out, (String) null);\n" +
            "    }\n" +
            "    static String write(StringBuffer data, OutputStream out, String cs) {\n" +
            "        return \"s\";\n" +
            "    }\n" +
            "    static String write(CharSequence data, OutputStream out, Charset cs) {\n" +
            "        return \"c\";\n" +
            "    }\n" +
            "    static final class AW<T extends Appendable> extends Writer {\n" +
            "        final T target;\n" +
            "        AW(final T target) { this.target = target; }\n" +
            "        public void write(char[] b, int o, int l) { }\n" +
            "        public void flush() { }\n" +
            "        public void close() { }\n" +
            "    }\n" +
            "    static Writer writer(final Appendable appendable) {\n" +
            "        Objects.requireNonNull(appendable, \"appendable\");\n" +
            "        if (appendable instanceof Writer) {\n" +
            "            return (Writer) appendable;\n" +
            "        }\n" +
            "        if (appendable instanceof StringBuilder) {\n" +
            "            return new StringWriter();\n" +
            "        }\n" +
            "        return new AW<>(appendable);\n" +
            "    }\n" +
            "    static final Object NONE = new Object();\n" +
            "    static <T> Iterator<T> iterate(final T seed) {\n" +
            "        return new Iterator<T>() {\n" +
            "            @SuppressWarnings(\"unchecked\")\n" +
            "            T t = (T) NONE;\n" +
            "            public boolean hasNext() { return true; }\n" +
            "            public T next() { return t == NONE ? (t = seed) : t; }\n" +
            "        };\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return write(new StringBuffer(), null) + writer(new StringBuffer()).getClass().getSimpleName() + iterate(\"i\").next();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** A raw or ? super Object cast types neither a method reference nor a value which has type arguments. */
    @Test
    public void writesNoCastToATypeWhichIsNotResolved() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    interface IOConsumer<T> { void accept(T t) throws Exception; }\n" +
            "    interface IOFunction<T, R> { R apply(T t) throws Exception; }\n" +
            "    interface IOBiFunction<T, U, R> { R apply(T t, U u) throws Exception; }\n" +
            "    static <T> void accept(final IOConsumer<T> consumer, final T t) {\n" +
            "        try { consumer.accept(t); } catch (final Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    static <T, R> R apply(final IOFunction<T, R> function, final T t) {\n" +
            "        try { return function.apply(t); } catch (final Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    static <T, U, R> R erase(final IOBiFunction<? super T, ? super U, ? extends R> function, final T t, final U u) {\n" +
            "        try { return function.apply(t, u); } catch (final Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    interface IOSpliterator<T> {\n" +
            "        Spliterator<T> unwrap();\n" +
            "        default void forEachRemaining(final IOConsumer<? super T> action) throws Exception {\n" +
            "            unwrap().forEachRemaining(t -> accept((IOConsumer<T>) x -> action.accept(x), t));\n" +
            "        }\n" +
            "        default boolean tryAdvance(final IOConsumer<? super T> action) throws Exception {\n" +
            "            return unwrap().tryAdvance(t -> accept((IOConsumer<T>) x -> action.accept(x), t));\n" +
            "        }\n" +
            "    }\n" +
            "    static final class Unchecked<T> {\n" +
            "        private final IOSpliterator<T> delegate;\n" +
            "        Unchecked(final IOSpliterator<T> delegate) { this.delegate = delegate; }\n" +
            "        void forEachRemaining(final Consumer<? super T> action) {\n" +
            "            accept(delegate::forEachRemaining, action::accept);\n" +
            "        }\n" +
            "        boolean tryAdvance(final Consumer<? super T> action) {\n" +
            "            return apply(delegate::tryAdvance, action::accept);\n" +
            "        }\n" +
            "    }\n" +
            "    interface Op<T> extends IOBiFunction<T, T, T> { }\n" +
            "    static <T> Optional<T> reduce(final Stream<T> stream, final Op<T> accumulator) {\n" +
            "        return stream.reduce((t, u) -> erase(accumulator, t, u));\n" +
            "    }\n" +
            "    static <T> T reduce(final Stream<T> stream, final T identity, final Op<T> accumulator) {\n" +
            "        return stream.reduce(identity, (t, u) -> erase(accumulator, t, u));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final List<String> source = Arrays.asList(\"a\", \"b\", \"c\");\n" +
            "        final Unchecked<String> u = new Unchecked<>(source::spliterator);\n" +
            "        final StringBuilder sb = new StringBuilder();\n" +
            "        u.tryAdvance(sb::append);\n" +
            "        u.forEachRemaining(sb::append);\n" +
            "        return sb + reduce(source.stream(), (a, b) -> a + b).get() + reduce(source.stream(), \"-\", (a, b) -> b + a);\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Without lambdas, only a cast types what an anonymous class passes on. */
    @Test
    public void keepsTheCastsWhichTypeAnonymousClassesStandingForLambdas() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "import java.util.stream.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    interface IOBiFunction<T, U, R> { R apply(T t, U u) throws Exception; }\n" +
            "    interface Op<T> extends IOBiFunction<T, T, T> { }\n" +
            "    static <T, U, R> R erase(final IOBiFunction<? super T, ? super U, ? extends R> function, final T t, final U u) {\n" +
            "        try { return function.apply(t, u); } catch (final Exception e) { throw new RuntimeException(e); }\n" +
            "    }\n" +
            "    static <T> Optional<T> reduce(final Stream<T> stream, final Op<T> accumulator) {\n" +
            "        return stream.reduce((t, u) -> erase(accumulator, t, u));\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + reduce(Stream.of(\"a\", \"b\"), (a, b) -> a + b).get();\n" +
            "    }\n" +
            "}\n",
            "-g", "--compiler-target", "1.7");
    }

    /** A value computed ahead of a loop stays there where the loop would change it. */
    @Test
    public void computesOnceWhatALoopConditionMustNotRecompute() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static int sum;\n" +
            "    static void write(final byte[] buf, int offs, final int len) {\n" +
            "        for (final int hi = offs + len; offs < hi;) {\n" +
            "            sum += buf[offs++];\n" +
            "        }\n" +
            "    }\n" +
            "    static void read(final String text) throws IOException {\n" +
            "        final StringReader reader = new StringReader(text);\n" +
            "        int c;\n" +
            "        while ((c = next(reader)) != -1) {\n" +
            "            sum += c;\n" +
            "        }\n" +
            "    }\n" +
            "    static int next(final Reader reader) throws IOException {\n" +
            "        return reader.read();\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        write(new byte[] { 1, 2, 3, 4, 5 }, 1, 3);\n" +
            "        try {\n" +
            "            read(\"ab\");\n" +
            "        } catch (final IOException e) {\n" +
            "            throw new RuntimeException(e);\n" +
            "        }\n" +
            "        return \"\" + sum;\n" +
            "    }\n" +
            "}\n",
            "-g:none");
    }

    /** A variable which a constructor declares is not the class variable of the same name. */
    @Test
    public void keepsApartTheVariableWhichAConstructorDeclares() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static class StringMap extends HashMap<String, Long> { }\n" +
            "    static class Box<T, U, S extends Map<T, U>> {\n" +
            "        final String kinds;\n" +
            "        <V> Box(final Class<V> first, final Class<S> map) {\n" +
            "            kinds = first.getSimpleName() + map.getSimpleName();\n" +
            "        }\n" +
            "    }\n" +
            "    static class Shadow<T, U, S extends Map<T, U>> {\n" +
            "        final String kinds;\n" +
            "        <T> Shadow(final Class<T> first, final Class<S> map) {\n" +
            "            kinds = first.getSimpleName() + map.getSimpleName();\n" +
            "        }\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        final Box<String, Long, StringMap> box = new Box<String, Long, StringMap>(Integer.class, StringMap.class);\n" +
            "        final Shadow<String, Long, StringMap> shadow = new Shadow<String, Long, StringMap>(Integer.class, StringMap.class);\n" +
            "        return box.kinds + shadow.kinds;\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** Diamond inference may drop a raw view of a variable, but not a cast which narrows it. */
    @Test
    public void keepsACastWhichIsNoRawViewOfAVariable() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "\n" +
            "public class Sample {\n" +
            "    static class Box<T> implements Iterator<T> {\n" +
            "        final T value;\n" +
            "        Box(final Function<? super String, T> function, final String text) {\n" +
            "            value = function.apply(text);\n" +
            "        }\n" +
            "        public boolean hasNext() { return false; }\n" +
            "        public T next() { return value; }\n" +
            "    }\n" +
            "    static Iterable<Object> boxes(final Object value) {\n" +
            "        return () -> new Box<Object>(Function.identity(), (String) value);\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        return \"\" + boxes(\"a\").iterator().next();\n" +
            "    }\n" +
            "}\n",
            "-g");
    }

    /** The parameters of an implicit lambda are typed by its target, whatever erasure shows. */
    @Test
    public void leavesOutTheCastsWhichErasedLambdaParametersSeemToNeed() throws Exception {
        assertRoundTripsOf(
            "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface IOBiFunction<T, U, R> { R apply(T t, U u) throws Exception; }\n"
            + "    interface IOBinaryOperator<T> extends IOBiFunction<T, T, T> { }\n"
            + "    static <T, U, R> R apply(final IOBiFunction<? super T, ? super U, ? extends R> f, final T t, final U u) {\n"
            + "        try { return f.apply(t, u); } catch (final Exception e) { throw new RuntimeException(e); }\n"
            + "    }\n"
            + "    static abstract class Base<S> {\n"
            + "        abstract S unwrap();\n"
            + "    }\n"
            + "    static final class Wrapper<T> extends Base<Stream<T>> {\n"
            + "        Stream<T> unwrap() { return (Stream<T>) Stream.of(\"a\", \"b\"); }\n"
            + "        <U> U reduce(final U identity, final IOBiFunction<U, ? super T, U> accumulator, final IOBinaryOperator<U> combiner) {\n"
            + "            return unwrap().reduce(identity, (t, u) -> apply(accumulator, t, u), (t, u) -> apply(combiner, t, u));\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return new Wrapper<String>().reduce(\"\", (a, b) -> a + b, (a, b) -> a + b);\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** The lambdas of a call on a raw value take objects, which each function they call has to accept. */
    @Test
    public void castsEachFunctionWhichTakesTheParametersOfALambdaOnARawValue() throws Exception {
        assertRoundTripsOf(
            "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface IOBiFunction<T, U, R> { R apply(T t, U u) throws Exception; }\n"
            + "    interface IOBinaryOperator<T> extends IOBiFunction<T, T, T> { }\n"
            + "    static <T, U, R> R apply(final IOBiFunction<? super T, ? super U, ? extends R> f, final T t, final U u) {\n"
            + "        try { return f.apply(t, u); } catch (final Exception e) { throw new RuntimeException(e); }\n"
            + "    }\n"
            + "    interface Base<S> { S unwrap(); }\n"
            + "    interface Wrapper<T> extends Base<Stream<T>> {\n"
            + "        default <U> U reduce(final U identity, final IOBiFunction<U, ? super T, U> accumulator, final IOBinaryOperator<U> combiner) {\n"
            + "            return unwrap().reduce(identity, (t, u) -> apply(accumulator, t, u), (t, u) -> apply(combiner, t, u));\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Wrapper<String> w = () -> Stream.of(\"a\", \"b\");\n"
            + "        return w.reduce(\"\", (a, b) -> a + b, (a, b) -> a + b);\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** An overload which another function rules out needs no cast. */
    @Test
    public void writesNoCastWithARawTypeArgumentOverAMethodReference() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "import java.util.function.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface IOConsumer<T> { void accept(T t) throws Exception; }\n"
            + "    interface Spliterating<T> { void forEachRemaining(IOConsumer<? super T> action) throws Exception; }\n"
            + "    interface IOIntConsumer { void accept(int i) throws Exception; }\n"
            + "    static void accept(final IOIntConsumer consumer, final int i) { }\n"
            + "    static <T> void accept(final IOConsumer<T> consumer, final T t) {\n"
            + "        try { consumer.accept(t); } catch (final Exception e) { throw new RuntimeException(e); }\n"
            + "    }\n"
            + "    static final class Unchecked<T> {\n"
            + "        final Spliterating<T> delegate;\n"
            + "        Unchecked(final Spliterating<T> delegate) { this.delegate = delegate; }\n"
            + "        void forEachRemaining(final Consumer<? super T> action) {\n"
            + "            accept(delegate::forEachRemaining, action::accept);\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final StringBuilder b = new StringBuilder();\n"
            + "        new Unchecked<String>(a -> a.accept(\"x\")).forEachRemaining(b::append);\n"
            + "        return b.toString();\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** A jump from before a try block to the loop which starts it goes where control goes anyway. */
    @Test
    public void dropsAJumpIntoALoopWhichStartsATryBlock() throws Exception {
        assertRoundTripsOf(
            "import java.io.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    static String find(final BufferedReader reader, final boolean finished) {\n"
            + "        if (finished) {\n"
            + "            return \"done\";\n"
            + "        }\n"
            + "        try {\n"
            + "            while (true) {\n"
            + "                final String line = reader.readLine();\n"
            + "                if (line == null) {\n"
            + "                    return \"none\";\n"
            + "                }\n"
            + "                if (line.startsWith(\"x\")) {\n"
            + "                    return line;\n"
            + "                }\n"
            + "            }\n"
            + "        } catch (final IOException e) {\n"
            + "            throw new IllegalStateException(e);\n"
            + "        }\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return find(new BufferedReader(new StringReader(\"a\\nxb\")), false);\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** What runs on the way out of a loop may use its variables. */
    @Test
    public void keepsCodeWhichLeavesALoopWithinTheScopeOfItsVariables() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n"
            + "    static int parse(final String word) {\n"
            + "        return Integer.parseInt(word);\n"
            + "    }\n"
            + "    static String find(final String[][] groups) {\n"
            + "        final StringBuilder all = new StringBuilder();\n"
            + "        for (final String[] words : groups) {\n"
            + "            String found = null;\n"
            + "            try {\n"
            + "                parse(words[0]);\n"
            + "            } catch (final NumberFormatException e) {\n"
            + "                for (final String word : words) {\n"
            + "                    if (word.length() > 1) {\n"
            + "                        boolean upper = true;\n"
            + "                        for (int i = 0; i < word.length(); ++i) {\n"
            + "                            if (!Character.isUpperCase(word.charAt(i))) {\n"
            + "                                upper = false;\n"
            + "                                break;\n"
            + "                            }\n"
            + "                        }\n"
            + "                        if (upper) {\n"
            + "                            found = word;\n"
            + "                            break;\n"
            + "                        }\n"
            + "                    }\n"
            + "                }\n"
            + "            }\n"
            + "            if (found != null) {\n"
            + "                all.append(found);\n"
            + "            }\n"
            + "        }\n"
            + "        return all.toString();\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return find(new String[][] { { \"a\", \"Bb\", \"CD\" }, { \"1\" }, { \"x\", \"EF\" } });\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** An argument of a type which names a variable says what the variable of the class is. */
    @Test
    public void bindsClassVariablesFromTheDeclaredTypesOfConstructorArguments() throws Exception {
        assertRoundTripsOf(
            "import java.util.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    interface Transformer<I, O> { O transform(I input); }\n"
            + "    static final class Transforming<I, O> implements Comparator<I> {\n"
            + "        private final Transformer<? super I, ? extends O> transformer;\n"
            + "        private final Comparator<O> decorated;\n"
            + "        Transforming(final Transformer<? super I, ? extends O> transformer, final Comparator<O> decorated) {\n"
            + "            this.transformer = transformer;\n"
            + "            this.decorated = decorated;\n"
            + "        }\n"
            + "        public int compare(final I a, final I b) {\n"
            + "            return decorated.compare(transformer.transform(a), transformer.transform(b));\n"
            + "        }\n"
            + "    }\n"
            + "    static <I, O> Comparator<I> transformed(final Comparator<O> comparator, final Transformer<? super I, ? extends O> transformer) {\n"
            + "        return new Transforming<I, O>(transformer, comparator);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Comparator<String> order = Sample.<String, Integer>transformed(Comparator.<Integer>naturalOrder(), String::length);\n"
            + "        return \"\" + order.compare(\"a\", \"bb\");\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** A compound assignment narrows its result, not its operand. */
    @Test
    public void keepsTheTypeOfACompoundAssignmentOperand() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n"
            + "    private static final double SHRINK = 1.3;\n"
            + "    static int next(int gap) {\n"
            + "        gap = (int) (gap / SHRINK);\n"
            + "        return Math.max(gap, 1);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        int count = 1;\n"
            + "        count += next(7) > 0 ? 1 : 0;\n"
            + "        return \"\" + next(100) + next(7) + count;\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** A long 0 or 1 is not a boolean. */
    @Test
    public void keepsLongZeroAndOneAsNumbers() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n"
            + "    static long bits(final boolean[] src, final int shift) {\n"
            + "        final long bits = (src[0] ? 1L : 0) << shift;\n"
            + "        return bits;\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        return \"\" + bits(new boolean[] { true }, 40);\n"
            + "    }\n"
            + "}\n",
            "-g");
    }

    /** A jump back into a try block must not be replaced by a copy outside it. */
    @Test
    public void keepsRetriedCallsInsideTheirTryBlock() throws Exception {
        assertRoundTripsOf(
            "public class Sample {\n"
            + "    static class Outer {\n"
            + "        static class Inner { }\n"
            + "    }\n"
            + "    static String find(final String name) throws ClassNotFoundException {\n"
            + "        String next = name;\n"
            + "        int dot = -1;\n"
            + "        do {\n"
            + "            try {\n"
            + "                return Class.forName(next).getName();\n"
            + "            } catch (final ClassNotFoundException ex) {\n"
            + "                dot = next.lastIndexOf('.');\n"
            + "                if (dot != -1) {\n"
            + "                    next = next.substring(0, dot) + '$' + next.substring(dot + 1);\n"
            + "                }\n"
            + "            }\n"
            + "        } while (dot != -1);\n"
            + "        throw new ClassNotFoundException(next);\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        try {\n"
            + "            return find(\"Sample.Outer.Inner\") + find(\"java.lang.String\");\n"
            + "        } catch (final ClassNotFoundException e) {\n"
            + "            return e.getMessage();\n"
            + "        }\n"
            + "    }\n"
            + "}\n",
            "-g");
    }
}
