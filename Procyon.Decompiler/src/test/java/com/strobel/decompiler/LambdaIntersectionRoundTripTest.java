package com.strobel.decompiler;

import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * Lambdas and method references have to implement the same interfaces once recompiled, including
 * {@code Serializable} and markers.
 */
public class LambdaIntersectionRoundTripTest extends RoundTripSupport {
    private static final String INTERSECTIONS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Marker {}\n" +
        "    public interface Tag<T> {}\n" +
        "    public interface Job extends Runnable, Serializable {}\n" +
        "    public interface Same<A> extends Function<A, A> {}\n" +
        "    int base = 4;\n" +
        "    static Runnable serializable() { return (Runnable & Serializable) () -> {}; }\n" +
        "    static Runnable marked() { return (Runnable & Marker) () -> {}; }\n" +
        "    static Runnable both() { return (Runnable & Marker & Tag & Serializable) () -> {}; }\n" +
        "    static Job job() { return () -> {}; }\n" +
        "    static Object length() { return (Function<String, Integer> & Serializable) s -> s.length(); }\n" +
        "    static Function<String, Integer> reference() { return (Function<String, Integer> & Serializable) String::length; }\n" +
        "    static <T> Supplier<T> constant(T t) { return (Supplier<T> & Serializable) () -> t; }\n" +
        "    static Supplier<List<String>> lists() { return (Supplier<List<String>> & Serializable) ArrayList::new; }\n" +
        "    Object field() { Function<Integer, Integer> f = (Function<Integer, Integer> & Serializable) x -> x + base; return f; }\n" +
        "    static Object trim() { return (Same<String> & Serializable) s -> s.trim(); }\n" +
        "    static Object maximum() { return (BiFunction<Integer, Integer, Integer> & Marker) Math::max; }\n" +
        "    static String take(Function<String, Integer> f) { return f.apply(\"ab\") + kinds(f); }\n" +
        "    static String over(Runnable r) { return \"runnable\" + kinds(r); }\n" +
        "    static String over(Serializable s) { return \"serializable\"; }\n" +
        "    static String kinds(Object o) {\n" +
        "        return \" \" + (o instanceof Serializable) + (o instanceof Marker) + (o instanceof Tag);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return kinds(serializable()) + kinds(marked()) + kinds(both()) + kinds(job()) + kinds(length())\n" +
        "            + kinds(reference()) + reference().apply(\"abc\") + kinds(constant(\"c\")) + constant(\"c\").get()\n" +
        "            + kinds(lists()) + lists().get() + kinds(new Sample().field()) + kinds(trim()) + kinds(maximum())\n" +
        "            + take((Function<String, Integer> & Serializable) s -> s.length() + 1)\n" +
        "            + over((Runnable) (Runnable & Serializable) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheAdditionalInterfaces() throws Exception {
        assertRoundTripsOf(INTERSECTIONS, "-g:none");

        final String code = assertRoundTripsOf(INTERSECTIONS, "-g");

        assertTrue(code, code.contains("(Runnable & Serializable)"));
        assertTrue(code, code.contains("(Runnable & Marker)"));
    }
}
