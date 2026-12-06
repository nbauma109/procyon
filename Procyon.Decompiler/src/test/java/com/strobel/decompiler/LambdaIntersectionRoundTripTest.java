package com.strobel.decompiler;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import javax.lang.model.SourceVersion;
import javax.tools.ToolProvider;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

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

    private static final String BOUNDS =
        "import java.io.Serializable;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Bounded<T extends Number> extends Runnable {}\n" +
        "    public interface Other<T extends Number> {}\n" +
        "    public interface Numbered<T extends Number> extends Function<String, String> {}\n" +
        "    public interface Sorted<T extends Comparable<T>> extends Runnable {}\n" +
        "    static Object bounded() { return (Bounded<Integer> & Serializable) () -> {}; }\n" +
        "    static Object other() { return (Runnable & Other<Integer> & Serializable) () -> {}; }\n" +
        "    static Object numbered() { return (Numbered<Integer> & Serializable) s -> s.trim(); }\n" +
        "    static Object sorted() { return (Sorted<String> & Serializable) () -> {}; }\n" +
        "    static String kinds(Object o) {\n" +
        "        return \" \" + (o instanceof Serializable) + (o instanceof Bounded) + (o instanceof Other)\n" +
        "            + (o instanceof Numbered) + (o instanceof Sorted);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return kinds(bounded()) + kinds(other()) + kinds(numbered()) + kinds(sorted());\n" +
        "    }\n" +
        "}\n";

    private static final String INHERITED_OVERLOADS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public static class Base { public String over(Runnable r) { return \"runnable\"; } }\n" +
        "    public static class Derived extends Base {\n" +
        "        public String over(Serializable s) { return \"serializable\"; }\n" +
        "        String own() { return over((Runnable) (Runnable & Serializable) () -> {}); }\n" +
        "        class Inner { String outer() { return over((Runnable) (Runnable & Serializable) () -> {}); } }\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return new Derived().over((Runnable) (Runnable & Serializable) () -> {}) + new Derived().own()\n" +
        "            + new Derived().new Inner().outer();\n" +
        "    }\n" +
        "}\n";

    private static final String PLACES =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Marker {}\n" +
        "    public interface Counted<N extends Number, R> extends Supplier<R> {}\n" +
        "    public static class Holder {\n" +
        "        final String kind;\n" +
        "        Holder(int n, Runnable r) { kind = \"runnable\" + n + (r instanceof Serializable); }\n" +
        "        Holder(int n, Serializable s) { kind = \"serializable\" + n; }\n" +
        "    }\n" +
        "    final Comparator<String> order = (Comparator<String> & Marker) (a, b) -> b.compareTo(a);\n" +
        "    static final Runnable FIRST = (Runnable & Marker) () -> {};\n" +
        "    static Supplier<Runnable> nested() { return () -> { return (Runnable & Serializable) () -> {}; }; }\n" +
        "    static Object counted() { return (Counted<Integer, String> & Serializable) () -> \"counted\"; }\n" +
        "    static String kinds(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof Marker); }\n" +
        "    public static String run() {\n" +
        "        return new Holder(1, (Runnable) (Runnable & Serializable) () -> {}).kind + kinds(new Sample().order)\n" +
        "            + kinds(FIRST) + kinds(nested().get()) + kinds(counted()) + ((Supplier<?>) counted()).get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheInterfacesWhereverTheLambdaIsWritten() throws Exception {
        assertRoundTripsOf(PLACES, "-g");
        assertRoundTripsOf(PLACES, "-g:none");
    }

    private static final String NESTED_MARKERS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Lists<T> extends Supplier<List<T>> {}\n" +
        "    public interface Same<A> extends Function<A, A> {}\n" +
        "    public interface Texts extends Supplier<String> {}\n" +
        "    static Supplier<List<String>> stated() { return (Supplier<List<String>> & Lists<String> & Serializable) ArrayList::new; }\n" +
        "    static Object unstated() { return (Supplier<List<String>> & Lists<String> & Serializable) ArrayList::new; }\n" +
        "    public interface Own<T> extends Supplier<List<T>> { @Override List<T> get(); }\n" +
        "    static Supplier<List<String>> alone() { return (Own<String> & Serializable) ArrayList::new; }\n" +
        "    static Function<String, String> same() { return (Function<String, String> & Same<String> & Serializable) s -> s.trim(); }\n" +
        "    static Supplier<String> texts() { return (Supplier<String> & Texts & Serializable) () -> \"t\"; }\n" +
        "    static String kinds(Object o) {\n" +
        "        return \" \" + (o instanceof Serializable) + (o instanceof Lists) + (o instanceof Same) + (o instanceof Texts);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return kinds(stated()) + kinds(unstated()) + kinds(alone()) + kinds(same()) + kinds(texts()) + same().apply(\" s \") + texts().get();\n" +
        "    }\n" +
        "}\n";

    private static final String MARKER_ALONE =
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Same<A> extends Function<A, A> {}\n" +
        "    static Object marked() { return (Function<String, String> & Same<String>) s -> s.trim(); }\n" +
        "    public static String run() {\n" +
        "        return \"\" + (marked() instanceof Same);\n" +
        "    }\n" +
        "}\n";

    @Test
    public void namesAMarkerWhichExtendsTheFunctionalInterface() throws Exception {
        // Java 8 asks for the marker itself, as it would for a lambda cast to the marker alone.
        assumeTrue("only newer compilers ask for the parent", SourceVersion.latest().ordinal() >= 21);
        assertRoundTripsOf(MARKER_ALONE, "-g");
    }

    private static final String VARIABLE_ARGUMENTS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    static String over(Runnable... r) { return \"runnables\" + r.length; }\n" +
        "    static String over(Serializable... s) { return \"serializables\" + s.length; }\n" +
        "    static String mixed(int n, Runnable... r) { return \"runnables\" + n; }\n" +
        "    static String mixed(int n, Serializable s) { return \"serializable\" + n; }\n" +
        "    public static String run() {\n" +
        "        return over((Runnable) (Runnable & Serializable) () -> {})\n" +
        "            + over((Runnable) (Runnable & Serializable) () -> {}, (Runnable) (Runnable & Serializable) () -> {})\n" +
        "            + mixed(1, (Runnable) (Runnable & Serializable) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsGenericMarkersInAgreementWithTheFunctionalType() throws Exception {
        assertRoundTripsOf(NESTED_MARKERS, "-g");
    }

    @Test
    public void keepsTheMethodSelectedAmongVariableArguments() throws Exception {
        assertRoundTripsOf(VARIABLE_ARGUMENTS, "-g");
    }

    private static final String SHARED_ANCESTOR_AND_TARGETS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    interface Parent<T> {}\n" +
        "    interface F<T> extends Parent<T> { String get(); }\n" +
        "    interface M<T> extends Parent<T> { String get(); }\n" +
        "    static F<String> sibling() { return (F<String> & M<String> & Serializable) () -> \"x\"; }\n" +
        "    static Supplier<List<String>> field = (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "    static String over(Runnable r) { return \"runnable\" + (r instanceof Serializable); }\n" +
        "    static String over(Serializable s) { return \"serializable\"; }\n" +
        "    static String conditional(boolean b) {\n" +
        "        return over((Runnable)(b ? (Runnable & Serializable) () -> {} : (Runnable & Serializable) () -> {}));\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return sibling().get() + (sibling() instanceof M) + field.get().size() + conditional(true) + conditional(false);\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsSharedGenericAncestorsAndStatedTargets() throws Exception {
        assertRoundTripsOf(SHARED_ANCESTOR_AND_TARGETS, "-g");
        assertRoundTripsOf(SHARED_ANCESTOR_AND_TARGETS, "-g:none");
    }

    private static final String PASSED_ARGUMENTS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Numbers<T extends Number> { <T> T id(T x); }\n" +
        "    static <T> T id(T x) { return x; }\n" +
        "    static Numbers shadowing() { return (Numbers<Integer> & Serializable) Sample::id; }\n" +
        "    static String take(Supplier<List<String>> s) { return kind(s) + s.get(); }\n" +
        "    static String wild(Supplier<? extends List<String>> s) { return kind(s) + s.get(); }\n" +
        "    static <T> String any(Supplier<T> s) { return kind(s) + s.get(); }\n" +
        "    static String many(Supplier<List<String>>... s) { return kind(s[0]) + s.length; }\n" +
        "    static class Holder {\n" +
        "        final String kind;\n" +
        "        Holder(Consumer<List<String>> c) { kind = kind(c); }\n" +
        "    }\n" +
        "    static class Box<E> {\n" +
        "        String put(Supplier<E> s) { return kind(s) + s.get(); }\n" +
        "        String same(E e) { return put((Supplier<E> & Serializable) () -> e); }\n" +
        "    }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable); }\n" +
        "    public static String run() {\n" +
        "        return kind(shadowing()) + take((Supplier<List<String>> & Serializable) ArrayList::new)\n" +
        "            + wild((Supplier<List<String>> & Serializable) ArrayList::new)\n" +
        "            + any((Supplier<List<String>> & Serializable) ArrayList::new)\n" +
        "            + many((Supplier<List<String>> & Serializable) ArrayList::new)\n" +
        "            + new Holder((Consumer<List<String>> & Serializable) l -> l.get(0).trim()).kind\n" +
        "            + new Box<List<String>>().put((Supplier<List<String>> & Serializable) ArrayList::new)\n" +
        "            + new Box<String>().same(\"e\");\n" +
        "    }\n" +
        "}\n";

    @Test
    public void takesTypeArgumentsFromTheParameterTheLambdaIsPassedAs() throws Exception {
        assertRoundTripsOf(PASSED_ARGUMENTS, "-g");
        assertRoundTripsOf(PASSED_ARGUMENTS, "-g:none");
    }

    private static final String ENCLOSING_TARGETS_AND_BOUNDS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Marker {}\n" +
        "    static class Box<T> { Supplier<List<T>> field; }\n" +
        "    static String assign(Box<String> b) {\n" +
        "        b.field = (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "        return kind(b.field) + b.field.get();\n" +
        "    }\n" +
        "    static Supplier<List<String>> either(boolean b) {\n" +
        "        return b ? (Supplier<List<String>> & Serializable) ArrayList::new\n" +
        "                 : (Supplier<List<String>> & Serializable) LinkedList::new;\n" +
        "    }\n" +
        "    static String over(Runnable r) { return \"runnable\"; }\n" +
        "    static <T extends Object & Serializable> String over(T r) { return \"generic\"; }\n" +
        "    static <T extends Runnable & Marker> String both(T r) { return \"both\" + kind(r); }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof Marker); }\n" +
        "    public static String run() {\n" +
        "        return assign(new Box<String>()) + kind(either(true)) + either(false).get()\n" +
        "            + over((Runnable) (Runnable & Serializable) () -> {}) + both((Runnable & Marker) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void seesTargetsAndOverloadBoundsAroundTheLambda() throws Exception {
        assertRoundTripsOf(ENCLOSING_TARGETS_AND_BOUNDS, "-g");
        assertRoundTripsOf(ENCLOSING_TARGETS_AND_BOUNDS, "-g:none");
    }

    private static final String ASSIGNMENTS_AND_ANCESTORS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface F<T extends Number & Runnable> { T get(); }\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface G<T> extends Parent<T> { List<T> get(); }\n" +
        "    public interface M extends Parent<String> {}\n" +
        "    static Supplier<List<String>> local(boolean b) {\n" +
        "        Supplier<List<String>> s = null;\n" +
        "        if (b) s = (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "        return s;\n" +
        "    }\n" +
        "    static <T extends Number & Runnable> F bounds(T t) { return (F<T> & Serializable) () -> t; }\n" +
        "    static G ancestor() { return (G<String> & M & Serializable) ArrayList::new; }\n" +
        "    static String kind(Object o) {\n" +
        "        return \" \" + (o instanceof Serializable) + (o instanceof M);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return kind(local(true)) + local(true).get() + kind(ancestor()) + ancestor().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void agreesWithAssignmentsBoundsAndAncestors() throws Exception {
        assertRoundTripsOf(ASSIGNMENTS_AND_ANCESTORS, "-g");
        assertRoundTripsOf(ASSIGNMENTS_AND_ANCESTORS, "-g:none");
    }

    private static final String NARROWED_OVERLOAD =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public interface Job extends Runnable, Serializable {}\n" +
        "    static String over(Runnable r) { return \"runnable \" + (r instanceof Job); }\n" +
        "    static String over(Serializable s) { return \"serializable\"; }\n" +
        "    public static String run() {\n" +
        "        return over((Runnable) (Runnable & Job) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheMethodSelectedWhereTheMarkerIsNamed() throws Exception {
        // Java 8 makes this a plain lambda of the marker.
        assumeTrue("only newer compilers ask for the parent", SourceVersion.latest().ordinal() >= 21);
        assertRoundTripsOf(NARROWED_OVERLOAD, "-g");
    }

    private static final String LAMBDA_RESULTS_AND_FIXED_ANCESTORS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F extends Parent<String> { String get(); }\n" +
        "    public interface M<T> extends Parent<T> {}\n" +
        "    static Supplier<Supplier<List<String>>> nested() {\n" +
        "        return () -> (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "    }\n" +
        "    static Supplier<Supplier<Supplier<List<String>>>> deeper() {\n" +
        "        return () -> () -> (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "    }\n" +
        "    static F fixed() { return (F & M<String> & Serializable) () -> \"x\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return kind(nested().get()) + nested().get().get() + kind(deeper().get().get()) + kind(fixed()) + fixed().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void followsLambdaResultsAndFixedAncestors() throws Exception {
        assertRoundTripsOf(LAMBDA_RESULTS_AND_FIXED_ANCESTORS, "-g");
        assertRoundTripsOf(LAMBDA_RESULTS_AND_FIXED_ANCESTORS, "-g:none");
    }

    private static final String SIBLINGS_OF_A_FIXED_ANCESTOR =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F<T> extends Parent<T> { String get(); }\n" +
        "    public interface M<T> extends Parent<T> {}\n" +
        "    public interface N extends Parent<String> {}\n" +
        "    static F<String> three() { return (F<String> & M<String> & N & Serializable) () -> \"x\"; }\n" +
        "    static Object unstated() { return (F<String> & M<String> & N & Serializable) () -> \"y\"; }\n" +
        "    static String kind(Object o) {\n" +
        "        return \" \" + (o instanceof Serializable) + (o instanceof M) + (o instanceof N);\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return kind(three()) + three().get() + kind(unstated());\n" +
        "    }\n" +
        "}\n";

    private static final String SWITCH_RESULTS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    static Supplier<List<String>> arms(int n) {\n" +
        "        return switch (n) {\n" +
        "            case 0 -> (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "            default -> (Supplier<List<String>> & Serializable) LinkedList::new;\n" +
        "        };\n" +
        "    }\n" +
        "    static Supplier<List<String>> yields(int n) {\n" +
        "        return switch (n) {\n" +
        "            case 0 -> { n++; yield (Supplier<List<String>> & Serializable) ArrayList::new; }\n" +
        "            case 1 -> (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "            default -> (Supplier<List<String>> & Serializable) LinkedList::new;\n" +
        "        };\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return \"\" + (arms(0) instanceof Serializable) + arms(1).get() + (yields(0) instanceof Serializable)\n" +
        "            + yields(1).get() + yields(2).get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void reconcilesSiblingsWithAFixedAncestor() throws Exception {
        assertRoundTripsOf(SIBLINGS_OF_A_FIXED_ANCESTOR, "-g");
    }

    @Test
    public void followsTheResultsOfSwitchExpressions() throws Exception {
        assumeTrue("switch expressions need Java 16", SourceVersion.latest().ordinal() >= 16);
        assertRoundTripsOf(SWITCH_RESULTS, "-g");
    }

    private static final String INHERITED_MEMBERS_AND_PARTIAL_ANCESTORS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    static class Box<T> {\n" +
        "        Supplier<List<T>> field;\n" +
        "        String put(Supplier<List<T>> s) { return kind(s) + s.get(); }\n" +
        "    }\n" +
        "    static class Strings extends Box<String> {}\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F<A, B> extends Parent<A> { B get(); }\n" +
        "    public interface M extends Parent<String> {}\n" +
        "    static String assign(Strings b) {\n" +
        "        b.field = (Supplier<List<String>> & Serializable) ArrayList::new;\n" +
        "        return kind(b.field) + b.field.get();\n" +
        "    }\n" +
        "    static String pass(Strings b) { return b.put((Supplier<List<String>> & Serializable) ArrayList::new); }\n" +
        "    static F partial() { return (F<String, Integer> & M & Serializable) () -> 1; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return assign(new Strings()) + pass(new Strings()) + kind(partial()) + partial().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void seesInheritedMembersAndPartialAncestors() throws Exception {
        assertRoundTripsOf(INHERITED_MEMBERS_AND_PARTIAL_ANCESTORS, "-g");
        assertRoundTripsOf(INHERITED_MEMBERS_AND_PARTIAL_ANCESTORS, "-g:none");
    }

    private static final String RECEIVERS_MARKERS_AND_BOUNDS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    static class Box<T> {\n" +
        "        String over(Runnable r) { return \"runnable\" + (r instanceof Serializable); }\n" +
        "        String over(T t) { return \"t\"; }\n" +
        "    }\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F extends Parent<String> { String get(); }\n" +
        "    public interface M<A, B> extends Parent<A> {}\n" +
        "    public interface G<T extends List<String>> { T get(); }\n" +
        "    static String call(Box<Serializable> b) { return b.over((Runnable) (Runnable & Serializable) () -> {}); }\n" +
        "    static F marked() { return (F & M<String, Integer> & Serializable) () -> \"x\"; }\n" +
        "    static G bounded() { return (G<ArrayList<String>> & Serializable) ArrayList::new; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return call(new Box<Serializable>()) + kind(marked()) + marked().get() + kind(bounded()) + bounded().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsReceiversPartialMarkersAndParameterizedBounds() throws Exception {
        assertRoundTripsOf(RECEIVERS_MARKERS_AND_BOUNDS, "-g");
        assertRoundTripsOf(RECEIVERS_MARKERS_AND_BOUNDS, "-g:none");
    }

    private static final String CONSTRUCTED_TYPES_AND_FIXED_ARGUMENTS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    static class Box<T> {\n" +
        "        final String kind;\n" +
        "        Box(Runnable r) { kind = \"runnable\" + (r instanceof Serializable); }\n" +
        "        Box(T t) { kind = \"t\"; }\n" +
        "    }\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F extends Parent<List<String>> { String get(); }\n" +
        "    public interface M<T> extends Parent<T> {}\n" +
        "    static F listed() { return (F & M<List<String>> & Serializable) () -> \"x\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return new Box<Serializable>((Runnable) (Runnable & Serializable) () -> {}).kind + kind(listed()) + listed().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsConstructedTypesAndFixedArguments() throws Exception {
        assertRoundTripsOf(CONSTRUCTED_TYPES_AND_FIXED_ARGUMENTS, "-g");
        assertRoundTripsOf(CONSTRUCTED_TYPES_AND_FIXED_ARGUMENTS, "-g:none");
    }

    private static final String ARRAYS_NARROWING_AND_COMPOUND_BOUNDS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.function.*;\n" +
        "public class Sample {\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F<T> extends Parent<T[]> { String get(); }\n" +
        "    public interface M extends Parent<String[]> {}\n" +
        "    public interface Narrow<T> extends Consumer<List<T>> {}\n" +
        "    public interface P<A, B extends Number & Runnable> extends Parent<A> {}\n" +
        "    public interface Q extends Parent<String> { String get(); }\n" +
        "    static class N extends Number implements Runnable {\n" +
        "        public void run() {}\n" +
        "        public int intValue() { return 0; }\n" +
        "        public long longValue() { return 0; }\n" +
        "        public float floatValue() { return 0; }\n" +
        "        public double doubleValue() { return 0; }\n" +
        "    }\n" +
        "    static F array() { return (F<String> & M & Serializable) () -> \"x\"; }\n" +
        "    static Consumer<List<String>> narrowed() { return (Narrow<String> & Serializable) list -> list.add(\"x\"); }\n" +
        "    static Q compound() { return (Q & P<String, N> & Serializable) () -> \"q\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M) + (o instanceof P); }\n" +
        "    public static String run() {\n" +
        "        List<String> list = new ArrayList<>();\n" +
        "        narrowed().accept(list);\n" +
        "        return kind(array()) + array().get() + kind(narrowed()) + list + kind(compound()) + compound().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void followsArraysNarrowedInterfacesAndCompoundBounds() throws Exception {
        assertRoundTripsOf(ARRAYS_NARROWING_AND_COMPOUND_BOUNDS, "-g");
        assertRoundTripsOf(ARRAYS_NARROWING_AND_COMPOUND_BOUNDS, "-g:none");
    }

    private static final String COMPOUND_PARAMETERIZED_BOUNDS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public interface F<T extends Number & Comparable<String>> { T get(); }\n" +
        "    static class N<T> extends Number implements Comparable<T> {\n" +
        "        public int compareTo(T other) { return 0; }\n" +
        "        public int intValue() { return 0; }\n" +
        "        public long longValue() { return 0; }\n" +
        "        public float floatValue() { return 0; }\n" +
        "        public double doubleValue() { return 0; }\n" +
        "    }\n" +
        "    static F f() { return (F<N<String>> & Serializable) N::new; }\n" +
        "    public static String run() {\n" +
        "        return \"\" + (f() instanceof Serializable) + f().get().intValue();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void validatesParameterizedComponentsOfCompoundBounds() throws Exception {
        assertRoundTripsOf(COMPOUND_PARAMETERIZED_BOUNDS, "-g");
    }

    private static final String DEPENDENT_BOUNDS_WILDCARDS_AND_IDENTITIES =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    public interface G<A, B extends List<A>> { B get(); }\n" +
        "    public interface Parent<T> {}\n" +
        "    public interface F<A> extends Parent<List<? extends A>> { String get(); }\n" +
        "    public interface M extends Parent<List<? extends String>> {}\n" +
        "    static G dependent() { return (G<String, ArrayList<String>> & Serializable) ArrayList::new; }\n" +
        "    static F wildcard() { return (F<String> & M & Serializable) () -> \"w\"; }\n" +
        "    static String over(Runnable r) { return \"runnable\"; }\n" +
        "    static String over(Serializable s) { return \"serializable\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return kind(dependent()) + dependent().get() + kind(wildcard()) + wildcard().get()\n" +
        "            + over(Objects.requireNonNull((Runnable) (Runnable & Serializable) () -> {}));\n" +
        "    }\n" +
        "}\n";

    @Test
    public void validatesDependentBoundsAndKeepsOverloadsThroughIdentities() throws Exception {
        assertRoundTripsOf(DEPENDENT_BOUNDS_WILDCARDS_AND_IDENTITIES, "-g");
    }

    private static final String VARIABLE_BOUNDS_AND_REDECLARED_OBJECT_METHODS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    public interface Parent<A> {}\n" +
        "    public interface F<A, B extends A> extends Parent<A> { B get(); }\n" +
        "    public interface M extends Parent<List<String>> {}\n" +
        "    public interface Same<T> { boolean equals(Object x); boolean equals(T[] x); }\n" +
        "    static F f() { return (F<List<String>, ArrayList<String>> & M & Serializable) ArrayList::new; }\n" +
        "    static Same<String> same() { return (Same<String> & Serializable) a -> a[0].length() > 0; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return kind(f()) + f().get() + kind(same()) + same().equals(new String[] { \"x\" });\n" +
        "    }\n" +
        "}\n";

    @Test
    public void substitutesVariableBoundsAndMatchesTheDescriptor() throws Exception {
        assertRoundTripsOf(VARIABLE_BOUNDS_AND_REDECLARED_OBJECT_METHODS, "-g");
    }

    private static final String OVERRIDING_DECLARATIONS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public interface B { Object get(); }\n" +
        "    public interface A<T> { T get(); }\n" +
        "    public interface F<T> extends B, A<T> {}\n" +
        "    static F<String> test() { return (F<String> & Serializable) () -> \"x\"; }\n" +
        "    public static String run() {\n" +
        "        return \"\" + (test() instanceof Serializable) + test().get();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void implementsTheNarrowestOfOverridingDeclarations() throws Exception {
        assertRoundTripsOf(OVERRIDING_DECLARATIONS, "-g");
    }

    private static final String WILDCARD_FALLBACKS_AND_LAMBDA_OVERLOADS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "import java.util.concurrent.Callable;\n" +
        "import java.util.function.Supplier;\n" +
        "public class Sample {\n" +
        "    public interface Parent<A> {}\n" +
        "    public interface F<A, B extends A, C extends B> extends Parent<A> { C get(); }\n" +
        "    public interface M extends Parent<List<String>> {}\n" +
        "    static F f() { return (F<List<String>, List<String>, ArrayList<String>> & M & Serializable) ArrayList::new; }\n" +
        "    static String over(Supplier<Runnable> s) { return \"supplier\" + (s.get() instanceof Serializable); }\n" +
        "    static String over(Callable<Serializable> c) { return \"callable\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return kind(f()) + f().get() + over(() -> (Runnable) (Runnable & Serializable) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsWhatIsKnownThroughWildcardsAndLambdaResults() throws Exception {
        assertRoundTripsOf(WILDCARD_FALLBACKS_AND_LAMBDA_OVERLOADS, "-g");
    }

    private static final String INNER_VARARGS_AND_NESTED_RESULTS =
        "import java.io.Serializable;\n" +
        "import java.util.concurrent.Callable;\n" +
        "import java.util.function.Supplier;\n" +
        "public class Sample {\n" +
        "    class Holder {\n" +
        "        final String kind;\n" +
        "        Holder(Runnable r, int... xs) { kind = \"runnable\" + xs.length; }\n" +
        "        Holder(Serializable s, int... xs) { kind = \"serializable\" + xs.length; }\n" +
        "    }\n" +
        "    static String over(Supplier<Supplier<Runnable>> s) { return \"supplier\"; }\n" +
        "    static String over(Callable<Callable<Serializable>> c) { return \"callable\"; }\n" +
        "    static Holder build(Sample outer) { return outer.new Holder((Runnable) (Runnable & Serializable) () -> {}); }\n" +
        "    public static String run() {\n" +
        "        return over(() -> () -> (Runnable) (Runnable & Serializable) () -> {});\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsOverloadsOfInnerVarargsConstructorsAndNestedResults() throws Exception {
        // The constructor of an inner class is declared with its enclosing instance, which is beside the point.
        final File classes = compile("inner-varargs", "-g", INNER_VARARGS_AND_NESTED_RESULTS);
        final File output = folder.newFolder("inner-varargs-output");

        decompile("-o", output.getAbsolutePath(), new File(classes, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(output, "Sample.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("new Holder((Runnable)(Runnable & Serializable)"));
        assertTrue(code, code.contains("() -> (Runnable)(Runnable & Serializable)"));
    }

    @Test
    public void keepsWhatIsStatedOfInterfacesWhichCannotBeResolved() throws Exception {
        final File sources = folder.newFolder("external-sources");
        final File classes = folder.newFolder("external-classes");
        final File output = folder.newFolder("external-output");
        final File external = new File(sources, "ext");

        assertTrue(external.mkdirs());

        Files.write(
            new File(external, "F.java").toPath(),
            ("package ext;\npublic interface F<T> { void run(T t); }\n").getBytes(StandardCharsets.UTF_8)
        );

        Files.write(
            new File(sources, "Sample.java").toPath(),
            ("import java.io.Serializable;\nimport java.util.List;\nimport ext.F;\n" +
             "public class Sample {\n" +
             "    static F<List<String>> f() {\n" +
             "        return (F<List<String>> & Serializable) l -> System.out.println(l.get(0).trim());\n" +
             "    }\n" +
             "}\n").getBytes(StandardCharsets.UTF_8)
        );

        final int status = ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-nowarn", "-d", classes.getPath(),
            new File(sources, "Sample.java").getPath(), new File(external, "F.java").getPath()
        );

        assertEquals(0, status);
        assertTrue(new File(classes, "ext/F.class").delete());

        decompile("-o", output.getAbsolutePath(), new File(classes, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(output, "Sample.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("(F<List<String>> & Serializable)"));
    }

    private static final String CHAINED_REPAIRS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    public interface Parent<A> {}\n" +
        "    public interface F<A, B extends A, C extends B> extends Parent<A> { C apply(B b); }\n" +
        "    public interface M extends Parent<List<String>> {}\n" +
        "    static F f() { return (F<List<String>, ArrayList<String>, ArrayList<String>> & M & Serializable) b -> b; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        return kind(f()) + f().apply(new ArrayList<String>());\n" +
        "    }\n" +
        "}\n";

    @Test
    public void repairsChainedArgumentsOneAfterTheOther() throws Exception {
        assertRoundTripsOf(CHAINED_REPAIRS, "-g");
    }

    private static final String LATER_BOUNDS_AND_GENERIC_SELECTIONS =
        "import java.io.Serializable;\n" +
        "import java.util.*;\n" +
        "public class Sample {\n" +
        "    public interface Parent<A> {}\n" +
        "    public interface G<A, B extends List<C>, C extends A> extends Parent<A> { C apply(B b); }\n" +
        "    public interface M extends Parent<List<String>> {}\n" +
        "    public interface F<T> { T get(); }\n" +
        "    public interface Job<T> extends F<T>, Serializable {}\n" +
        "    static G g() {\n" +
        "        return (G<List<String>, List<ArrayList<String>>, ArrayList<String>> & M & Serializable) b -> b.get(0);\n" +
        "    }\n" +
        "    static <T> T over(F<T> f) { return f.get(); }\n" +
        "    static String over(Serializable s) { return \"serializable\"; }\n" +
        "    static String kind(Object o) { return \" \" + (o instanceof Serializable) + (o instanceof M); }\n" +
        "    public static String run() {\n" +
        "        String text = over((F<String>) (F<String> & Job<String>) () -> \"x\");\n" +
        "        return kind(g()) + text;\n" +
        "    }\n" +
        "}\n";

    @Test
    public void repairsLaterBoundsAndKeepsGenericSelections() throws Exception {
        assertRoundTripsOf(LATER_BOUNDS_AND_GENERIC_SELECTIONS, "-g");
    }

    private static final String RECEIVERS_WHICH_ADD_METHODS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    public interface Same extends Runnable { default String over(Object x) { return \"same\"; } }\n" +
        "    public interface Other { default String over(String x) { return \"other\"; } }\n" +
        "    public static String run() {\n" +
        "        return ((Same) (Same & Other) () -> {}).over(\"x\");\n" +
        "    }\n" +
        "}\n";

    private static final String ENUM_CONSTANTS =
        "import java.io.Serializable;\n" +
        "public enum Sample {\n" +
        "    A((Runnable) (Runnable & Serializable) () -> {});\n" +
        "    final String kind;\n" +
        "    Sample(Runnable r) { kind = \"runnable\" + (r instanceof Serializable); }\n" +
        "    Sample(Serializable s) { kind = \"serializable\"; }\n" +
        "    public static String run() { return A.kind; }\n" +
        "}\n";

    @Test
    public void keepsTheTypeOfReceiversWhichAddMethods() throws Exception {
        assertRoundTripsOf(RECEIVERS_WHICH_ADD_METHODS, "-g");
    }

    @Test
    public void keepsTheConstructorSelectedForEnumConstants() throws Exception {
        assertRoundTripsOf(ENUM_CONSTANTS, "-g");
    }

    private static final String ENUM_CONSTANTS_WITH_BODIES =
        "import java.io.Serializable;\n" +
        "public enum Sample {\n" +
        "    B((Runnable) (Runnable & Serializable) () -> {}) { String own() { return \"body\"; } };\n" +
        "    Sample(Runnable r) {}\n" +
        "    Sample(Serializable s) {}\n" +
        "}\n";

    @Test
    public void looksAtTheConstructorsOfTheEnumForConstantsWithBodies() throws Exception {
        // Newer class files give the enum a list of permitted subclasses, which is no reason to recompile.
        final File classes = compile("enum-bodies", "-g", ENUM_CONSTANTS_WITH_BODIES);
        final File output = folder.newFolder("enum-bodies-output");

        decompile("-o", output.getAbsolutePath(), new File(classes, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(output, "Sample.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("B((Runnable)(Runnable & Serializable)"));
    }

    private static final String SUPER_CONSTRUCTOR_CALLS =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    class Base {\n" +
        "        Base(Runnable r) {}\n" +
        "        Base(Serializable s) {}\n" +
        "    }\n" +
        "    class Derived extends Base {\n" +
        "        Derived() { super((Runnable) (Runnable & Serializable) () -> {}); }\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsTheConstructorSelectedForSuperConstructorCalls() throws Exception {
        // The constructors of inner classes are declared with their enclosing instance, which is beside the point.
        final File classes = compile("super-calls", "-g", SUPER_CONSTRUCTOR_CALLS);
        final File output = folder.newFolder("super-calls-output");

        decompile("-o", output.getAbsolutePath(), new File(classes, "Sample$Derived.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(output, "Sample$Derived.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("(Runnable)(Runnable & Serializable)"));
    }

    private static final String LOCAL_MARKER =
        "import java.io.Serializable;\n" +
        "public class Sample {\n" +
        "    static String local(boolean b) {\n" +
        "        interface Marker {}\n" +
        "        Runnable r = (Runnable & Marker & Serializable) () -> {};\n" +
        "        String s = \"\" + (r instanceof Serializable);\n" +
        "        if (b) { s += Marker.class.isInstance(r); }\n" +
        "        return s;\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return local(true) + local(false);\n" +
        "    }\n" +
        "}\n";

    @Test
    public void respectsTheBoundsOfGenericInterfaces() throws Exception {
        assertRoundTripsOf(BOUNDS, "-g");
    }

    @Test
    public void keepsTheMethodSelectedAmongInheritedOverloads() throws Exception {
        assertRoundTripsOf(INHERITED_OVERLOADS, "-g");
    }

    @Test
    public void declaresALocalMarkerBeforeTheCastNamingIt() throws Exception {
        assumeTrue("local interfaces need Java 16", SourceVersion.latest().ordinal() >= 16);
        assertRoundTripsOf(LOCAL_MARKER, "-g");
    }

    @Test
    public void keepsTheAdditionalInterfaces() throws Exception {
        assertRoundTripsOf(INTERSECTIONS, "-g:none");

        final String code = assertRoundTripsOf(INTERSECTIONS, "-g");

        assertTrue(code, code.contains("(Runnable & Serializable)"));
        assertTrue(code, code.contains("(Runnable & Marker)"));
    }
}
