package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.ir.attributes.TypeAnnotationsAttribute;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.annotations.CustomAnnotation;
import com.strobel.assembler.metadata.annotations.TypeAnnotation;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;

public class TypeAnnotationTests extends DecompilerTest {
    private static final String ANNOTATIONS =
        "  @Target(ElementType.TYPE_USE) @Retention(RetentionPolicy.RUNTIME) public @interface N {}\n" +
        "  @Target(ElementType.TYPE_USE) public @interface I {}\n" +
        "  @Target({ElementType.TYPE_USE, ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.CONSTRUCTOR})\n" +
        "  @Retention(RetentionPolicy.RUNTIME) public @interface B {}\n";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void keepsTypeAnnotationsOfDeclarations() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "public class Sample<@Sample.N T extends @Sample.N Number & Comparable<@Sample.N T>> {\n" +
            ANNOTATIONS +
            "  static class Nest {}\n" +
            "  List<@N String> names;\n" +
            "  String @N [] array;\n" +
            "  @N String[] @I [] array2;\n" +
            "  @B String both;\n" +
            "  @B String[] bothArray;\n" +
            "  String @B [] onlyArray;\n" +
            "  Map<@N String, ? extends @I List<@N int[]>>[] map;\n" +
            "  List<@N ? super @I Integer> wild;\n" +
            "  List<@N ?> unbounded;\n" +
            "  List<? extends @N Object> objects;\n" +
            "  Map.@N Entry<String, String> entry;\n" +
            "  Sample.@N Nest nest;\n" +
            "  @N Sample<T>.In in;\n" +
            "  Sample<T>.@I In.@N Deep deep;\n" +
            "  @N int primitive;\n" +
            "  class In { class Deep {} In(@N int x) {} In(@N Sample<T> Sample.this, @N String y) {} void f(Sample<T>.@N In this) {} }\n" +
            "  enum E { A(1); E(@N int x) {} }\n" +
            "  static abstract class Sub<V> extends @N ArrayList<@I V> implements @N Cloneable { private static final long serialVersionUID = 1; }\n" +
            "  static class Explicit<@N X extends @I Object> extends @N Object {}\n" +
            "  interface J extends @N Cloneable {}\n" +
            "  <@I X extends Object & @N Comparable<X>> @N List<X> m(@N Sample<T> this, @B X x, int @N ... rest)\n" +
            "      throws @N Exception, @I Error { return null; }\n" +
            "  @B Sample() {}\n" +
            "  @N Sample(int i) {}\n" +
            "  @B void v() {}\n" +
            "  static void body(Object o) { @N String s = (@N String) o; System.out.println(s); }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        for (final String expected : new String[]{
            "List<@N String> names;",
            "String @N [] array;",
            "@N String[] @I [] array2;",
            "Map<@N String, ? extends @I List<@N int[]>>[] map;",
            "List<@N ? super @I Integer> wild;",
            "Map.@N Entry<String, String> entry;",
            "@N Sample<T>.In in;",
            "int @N ... ",
            "extends @N ArrayList<@I V> implements @N Cloneable"
        }) {
            assertTrue(expected + " is missing from:\n" + code, code.contains(expected));
        }

        assertFalse(code, code.contains("@B @B"));
    }

    @Test
    public void keepsTypeAnnotationsOfRecordComponents() throws Exception {
        requireJava21();

        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  record R<X>(@N X x, @B String y, List<@N String> z) {}\n" +
            "  record Compact(@N int a, List<@N String> b) { Compact { Objects.requireNonNull(b); } }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "21");

        assertTrue(code, code.contains("record Compact(@N int a, List<@N String> b)"));
    }

    @Test
    public void keepsAnnotationsWhichAreOnlyOnTheTypeOfADeclaration() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  java.lang.@B String field;\n" +
            "  java.lang.@B String[] array;\n" +
            "  java.lang.@B String method(java.lang.@B String value) { return value; }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("java.lang.@B String field;"));
    }

    @Test
    public void leavesTheOwnerOfARawInnerTypeRaw() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample<T extends Number> {\n" +
            ANNOTATIONS +
            "  class In {}\n" +
            "  <T> void raw(@N Sample.In value) {}\n" +
            "  void generic(@N Sample<T>.In value) {}\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("@N Sample.In "));
        assertTrue(code, code.contains("@N Sample<T>.In "));
    }

    @Test
    public void keepsTheAnnotationsOfACanonicalConstructorApartFromThoseOfTheComponents() throws Exception {
        requireJava21();

        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  record Other(@N String x) { public Other(@I String x) { this.x = x; } }\n" +
            "  record Bare(@N String x, int y) { public Bare(String x, int y) { this.x = x; this.y = y; } }\n" +
            "  record Same(@N String x) { public Same(@N String x) { this.x = x; } }\n" +
            "}\n";

        assertKeepsAnnotations(source, "21");
    }

    @Test
    public void namesTheGenericOwnersOfAReceiver() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample<T> {\n" +
            ANNOTATIONS +
            "  class In {\n" +
            "    void f(@N Sample<T>.In this) {}\n" +
            "    void g(Sample<@N T>.In this) {}\n" +
            "    class Deep {\n" +
            "      Deep(@N Sample<T>.In Sample.In.this) {}\n" +
            "      void h(Sample<T>.In.@N Deep this) {}\n" +
            "    }\n" +
            "  }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("@N Sample<T>.In this"));
    }

    @Test
    public void leavesTheOwnerOfAReceiverImplicitWhereNoAnnotationNeedsIt() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample<T extends Number> {\n" +
            ANNOTATIONS +
            "  class In {\n" +
            "    <T> void shadowing(@N In this) {}\n" +
            "  }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("@N In this"));
    }

    @Test
    public void keepsDifferingAnnotationsOfADeclarationAndItsTypeApart() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            "  @Target({ElementType.TYPE_USE, ElementType.FIELD}) @Retention(RetentionPolicy.RUNTIME)\n" +
            "  public @interface V { int value(); }\n" +
            "  @V(1) java.lang.@V(2) String value;\n" +
            "  @Target({ElementType.TYPE_USE, ElementType.FIELD}) @Retention(RetentionPolicy.RUNTIME)\n" +
            "  public @interface A {}\n" +
            "  @A @V(1) java.lang.@V(2) String mixed;\n" +
            "  @A java.lang.@A String twice;\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("@V(1)"));
        assertTrue(code, code.contains("V(2) String value;"));
    }

    @Test
    public void keepsRecordAccessorsWhichAreAnnotatedOtherwiseThanTheirComponents() throws Exception {
        requireJava21();

        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  record Bare(@N String value) { public String value() { return this.value; } }\n" +
            "  record Other(@N String value) { public @I String value() { return this.value; } }\n" +
            "  record Plain(String value, @N String other) { public @N String value() { return this.value; } }\n" +
            "}\n";

        assertKeepsAnnotations(source, "21");
    }

    @Test
    public void keepsTypeAnnotationsOfCatchParameters() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  void single(Runnable r) { try { r.run(); } catch (@N IllegalStateException e) { use(e); } }\n" +
            "  void multiple(Runnable r) {\n" +
            "    try { r.run(); } catch (@N IllegalArgumentException | @I NullPointerException e) { use(e); }\n" +
            "    finally { r.run(); }\n" +
            "  }\n" +
            "  void several(Runnable r) {\n" +
            "    try { r.run(); } catch (IllegalStateException e) { use(e); } catch (@N RuntimeException e) { use(e); }\n" +
            "  }\n" +
            "  void qualified(Runnable r) { try { r.run(); } catch (java.lang.@N Error e) { use(e); } }\n" +
            "  Runnable lambda(Runnable r) { return () -> { try { r.run(); } catch (@N Exception e) { use(e); } }; }\n" +
            "  void plain(Runnable r) { try { r.run(); } catch (Exception e) { use(e); } }\n" +
            "  void use(Object o) { System.out.println(o); }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "8");

        assertTrue(code, code.contains("catch (final @N IllegalStateException "));
        assertTrue(code, code.contains("catch (final @N IllegalArgumentException | @I NullPointerException "));
    }

    @Test
    public void keepsTypeAnnotationsOfExplicitTypeArguments() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T> T id(T value) { return value; }\n" +
            "  <T> void none() {}\n" +
            "  <T> Sample(int i, String s) {}\n" +
            "  <T> Sample(int i) { <@N T>this(i, \"x\"); }\n" +
            "  Sample() {}\n" +
            "  static class Sub extends Sample { Sub() { <@I String>super(1); } }\n" +
            "  static class Box<V> { <T> Box(T value) {} }\n" +
            "  void implicit() { Sample.<@N String>id(\"x\"); this.<@I String>none(); }\n" +
            "  void other(Sample other) { other.<@N String>none(); }\n" +
            "  String result(String s) { String r = Sample.<@N String>id(s); return r; }\n" +
            "  void nested() { Sample.<@N String>id(Sample.<@I String>id(\"y\")); }\n" +
            "  void inner(String s) { use(Sample.<@I String>id(s)); }\n" +
            "  void creation() { use(new <@N String>Sample(2)); use(new <@I String>Box<Integer>(\"b\")); }\n" +
            "  void references() {\n" +
            "    Function<String, String> f = Sample::<@N String>id; use(f);\n" +
            "    Function<Integer, Sample> s = Sample::<@I Object>new; use(s);\n" +
            "  }\n" +
            "  <T> Sample me() { return this; }\n" +
            "  void chained() { this.<@N Object>me().<@B Object>me(); }\n" +
            "  List<String> nestedArgument(List<String> l) { return Sample.<List<@N String>>id(l); }\n" +
            "  void use(Object o) { System.out.println(o); }\n" +
            "}\n";

        final File original = compile(source, "8", "-g");
        final String code = decompile(original);

        assertEquals(code, annotationsOf(original), annotationsOf(compile(code, "8", "-g")));

        for (final String expected : new String[]{
            ").<@B Object>me(",
            "<List<@N String>>id(",
            "<@N Object>this(",
            "<@I Object>super(",
            "Sample.<@N String>id(",
            "this.<@I ",
            "new <@N Object> Sample(",
            "Sample::<@N String>id",
            "Sample::<@I "
        }) {
            assertTrue(expected + " is missing from:\n" + code, code.contains(expected));
        }
    }

    @Test
    public void recoversTheTypeArgumentsOfOtherKindsOfCalls() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static class Oops extends RuntimeException { private static final long serialVersionUID = 1; }\n" +
            "  static class Base { <T> T pick(T value) { return value; } static <T> void sink() {} }\n" +
            "  static class Sub extends Base {\n" +
            "    String parent(String s) { String r = super.<@N String>pick(s); return r; }\n" +
            "  }\n" +
            "  static <T> T id(T value) { return value; }\n" +
            "  <T> T pick(T value) { return value; }\n" +
            "  <V> V variable(V value) { V r = Sample.<@N V>id(value); return r; }\n" +
            "  int[] array(int[] values) { int[] r = Sample.<int @N []>id(values); return r; }\n" +
            "  String[] arrays(String[] values) { String[] r = Sample.<@N String []>id(values); return r; }\n" +
            "  void inherited() { Sub.<@N Object>sink(); }\n" +
            "  void references() {\n" +
            "    BiFunction<Sample, String, String> unbound = Sample::<@N String>pick; use(unbound);\n" +
            "    Function<String, String> bound = this::<@I String>pick; use(bound);\n" +
            "    Runnable sink = Base::<@N Object>sink; use(sink);\n" +
            "  }\n" +
            "  void caught(Runnable r) { try { r.run(); } catch (Sample.@N Oops e) { use(e); } }\n" +
            "  void use(Object o) { System.out.println(o); }\n" +
            "}\n";

        final File original = compile(source, "8", "-g");
        final String code = decompile(original);

        assertEquals(code, annotationsOf(original), annotationsOf(compile(code, "8", "-g")));
    }

    @Test
    public void dropsTheAnnotationsOfTypeArgumentsWhichCannotBeRecovered() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T> T id(T value) { return value; }\n" +
            "  void discarded() { Collections.<@N String>emptyList(); }\n" +
            "  void anonymous() { Sample.<@N Object>id(new Object() {}); }\n" +
            "}\n";

        final String code = decompile(compile(source, "8", "-g"));

        compile(code, "8", "-g");
        assertTrue(code, code.contains("Collections.emptyList();"));
    }

    @Test
    public void dropsTheAnnotationsOfTheTypeArgumentsOfAnUnknownMethod() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  String call(String s) { String r = Other.<@N String>id(s); return r; }\n" +
            "}\n" +
            "class Other { static <T> T id(T value) { return value; } }\n";

        final File original = compile(source, "8", "-g");

        assertTrue(new File(original, "Other.class").delete());

        final String code = decompile(original);

        assertTrue(code, code.contains("Other.id("));
        assertFalse(code, code.contains("@N String>"));
    }

    @Test
    public void recoversTypeArgumentsWhichAcceptEveryArgument() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T> void sink(T a, T b) {}\n" +
            "  static <T extends Number> void bounded() {}\n" +
            "  void widened(Object o) { Sample.<@N Object>sink(\"x\", new Object()); Sample.<@N Object>sink(\"x\", o); }\n" +
            "  void numbers() { Sample.<@N Number>sink(1, 2L); }\n" +
            "  void reference() { BiConsumer<String, Object> f = Sample::<@N Object>sink; use(f); }\n" +
            "  void unused() { Sample.<@N Integer>bounded(); }\n" +
            "  void use(Object o) { System.out.println(o); }\n" +
            "}\n";

        final File original = compile(source, "8", "-g");
        final String code = decompile(original);

        assertEquals(code, annotationsOf(original), annotationsOf(compile(code, "8", "-g")));
    }

    @Test
    public void leavesTypeArgumentsImplicitWhereNoTypeSatisfiesTheBounds() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T extends Number & Comparable<T>> void intersection() {}\n" +
            "  static <E extends Enum<E>> void recursive() {}\n" +
            "  enum Color { RED }\n" +
            "  void unused() { Sample.<@N Integer>intersection(); Sample.<@N Color>recursive(); }\n" +
            "}\n";

        final String code = decompile(compile(source, "8", "-g"));

        compile(code, "8", "-g");
        assertFalse(code, code.contains("@N Number"));
    }

    @Test
    public void recoversTypeArgumentsWhichTheSourceCanStillUse() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T> void sink(T a) {}\n" +
            "  static void sink(String a) {}\n" +
            "  void overloaded() { Sample.<@N Object>sink((Object) \"x\"); }\n" +
            "  Function<String, List<Object>> reference() { return Collections::<@N Object>singletonList; }\n" +
            "  List<Object> call() { return Collections.<@N Object>singletonList(\"x\"); }\n" +
            "}\n";

        final File original = compile(source, "8", "-g");
        final String code = decompile(original);

        assertEquals(code, annotationsOf(original), annotationsOf(compile(code, "8", "-g")));
    }

    @Test
    public void leavesInaccessibleTypeArgumentsImplicit() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static <T> void sink(T a) {}\n" +
            "  void hidden() { Sample.<@N Object>sink(Provider.hidden()); }\n" +
            "}\n" +
            "class Provider { private static class Hidden {} public static Hidden hidden() { return new Hidden(); } }\n";

        final String code = decompile(compile(source, "8", "-g"));
        final File directory = compile(source, "8", "-g");

        Files.write(new File(directory, "Sample.java").toPath(),
                    (code + "class Provider { private static class Hidden {} public static Hidden hidden() { return null; } }\n")
                        .getBytes(StandardCharsets.UTF_8));

        assertEquals(code, 0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-d", directory.getPath(), new File(directory, "Sample.java").getPath()));
    }

    private String assertKeepsAnnotations(final String source, final String release) throws Exception {
        final File original = compile(source, release);
        final String code = decompile(original);
        final File recompiled = compile(code, release);

        assertEquals(code, annotationsOf(original), annotationsOf(recompiled));
        return code;
    }

    @Test
    public void keepsTypeAnnotationsWithinMethodBodies() throws Exception {
        final String source =
            "import java.lang.annotation.*;\n" +
            "import java.io.*;\n" +
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  static class Box<T> {}\n" +
            "  String casts(Object o) { String s = (@N String) o; return s; }\n" +
            "  int castArgument(Object o) { return Integer.parseInt((@N String) o); }\n" +
            "  boolean test(Object o) { return o instanceof @N String; }\n" +
            "  Object creation() { return new @N StringBuilder(); }\n" +
            "  Object anonymous() { return new @N Object() { public String toString() { return \"x\"; } }; }\n" +
            "  void arrays(int n) {\n" +
            "    use(new @N int[n]); use(new int @N [n]); use(new @N String[n][2]); use(new String @N [n][]);\n" +
            "    use(new String[n] @I []); use(new @N String @I [] {\"a\"});\n" +
            "  }\n" +
            "  Object initializers() { String[][] a = new String @N [] @I [] {{\"a\"}}; return a; }\n" +
            "  void references(List<String> l) {\n" +
            "    Function<Object, String> f = @N String::valueOf; Supplier<List<String>> s = @N ArrayList::new; use(f); use(s);\n" +
            "  }\n" +
            "  void locals(List<String> l, Object o) {\n" +
            "    @N String a = \"x\"; use(a); use(a);\n" +
            "    @N String unused = l.get(0);\n" +
            "    @N int i = l.size(); i++; use(i);\n" +
            "    String @N [] array = new String[1]; use(array); use(array);\n" +
            "    for (@N String x : l) { use(x); }\n" +
            "    for (@N int k = 0; k < 3; k++) { use(k); }\n" +
            "    Runnable r = () -> { @N String inner = (@N String) o; use(inner); use(inner); }; r.run();\n" +
            "  }\n" +
            "  void reused(int x) { { int a = x; x = a; } { @N int b = x; use(b); } }\n" +
            "  void resource() throws Exception { try (@N Closeable c = new StringReader(\"\")) { use(c); } }\n" +
            "  void generic() { List<@N String> names = new ArrayList<@N String>(); use(names); use(names); }\n" +
            "  void use(Object o) { System.out.println(o); }\n" +
            "}\n";

        // Without the local variable table, the types of the variables are not all known.
        final File original = compile(source, "8", "-g");
        final String code = decompile(original);

        assertEquals(code, annotationsOf(original), annotationsOf(compile(code, "8", "-g")));

        for (final String expected : new String[]{
            "(@N String)o",
            "o instanceof @N String",
            "new @N StringBuilder()",
            "new int @N [n]",
            "new String[n] @I []",
            "new String @N [] @I [] {",
            "@N String::valueOf",
            "for (final @N String x : ",
            "new ArrayList<@N String>()"
        }) {
            assertTrue(expected + " is missing from:\n" + code, code.contains(expected));
        }
    }

    @Test
    public void keepsTypeAnnotationsOfPatternVariables() throws Exception {
        requireJava21();

        final String source =
            "import java.lang.annotation.*;\n" +
            "public class Sample {\n" +
            ANNOTATIONS +
            "  int pattern(Object o) { if (o instanceof @N String s) { return s.length(); } return 0; }\n" +
            "}\n";

        final String code = assertKeepsAnnotations(source, "17");

        assertTrue(code, code.contains("o instanceof final @N String "));
    }

    private static void requireJava21() {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        Assume.assumeTrue(
            compiler != null &&
            compiler.getSourceVersions().stream().anyMatch(version -> "RELEASE_21".equals(version.name()))
        );
    }

    private File compile(final String source, final String release, final String... options) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Sample.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        assertNotNull("A Java development kit is required.", compiler);
        final List<String> arguments = new ArrayList<>(Arrays.asList(options));

        Collections.addAll(arguments, "-source", release, "-target", release, "-d", directory.getPath(), file.getPath());
        assertEquals(source, 0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        return directory;
    }

    private static String decompile(final File directory) {
        final DecompilerSettings settings = defaultSettings();
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(directory, "Sample.class").getAbsolutePath(), output, settings);
        return output.toString();
    }

    /** The annotations of all the classes in a directory, as their class files store them. */
    private static Map<String, List<String>> annotationsOf(final File directory) throws IOException {
        final Map<String, List<String>> result = new TreeMap<>();
        final File[] files = directory.listFiles((parent, name) -> name.endsWith(".class"));

        assertNotNull(files);

        for (final File file : files) {
            final String name = file.getName().substring(0, file.getName().length() - ".class".length());
            final MetadataSystem metadata = new MetadataSystem(
                new com.strobel.assembler.metadata.CompositeTypeLoader(
                    new ArrayTypeLoader(Files.readAllBytes(file.toPath())),
                    new InputTypeLoader()
                )
            );
            final TypeDefinition type = metadata.lookupType(name).resolve();

            add(result, name, type.getSourceAttributes(), type.getAnnotations());

            for (final FieldDefinition field : type.getDeclaredFields()) {
                add(result, name + "." + field.getName(), field.getSourceAttributes(), field.getAnnotations());
            }

            for (final MethodDefinition method : type.getDeclaredMethods()) {
                final String key = name + "." + method.getName() + method.getErasedSignature();

                add(result, key, method.getSourceAttributes(), method.getAnnotations());

                for (final ParameterDefinition parameter : method.getParameters()) {
                    add(result, key + " #" + parameter.getPosition(),
                        Collections.<SourceAttribute>emptyList(), parameter.getAnnotations());
                }
            }
        }

        return result;
    }

    private static void add(
        final Map<String, List<String>> result,
        final String key,
        final List<SourceAttribute> attributes,
        final List<CustomAnnotation> annotations) {

        final List<String> found = new ArrayList<>();

        for (final CustomAnnotation annotation : annotations) {
            found.add("declaration " + annotation.getAnnotationType().getInternalName());
        }

        for (final SourceAttribute attribute : attributes) {
            if (!(attribute instanceof TypeAnnotationsAttribute)) {
                continue;
            }

            for (final TypeAnnotation annotation : ((TypeAnnotationsAttribute) attribute).getAnnotations()) {
                final StringBuilder path = new StringBuilder();

                for (int i = 0; i < annotation.getPathLength(); i++) {
                    path.append(' ').append(annotation.getPathKind(i)).append(':').append(annotation.getPathArgument(i));
                }

                // Instruction offsets and the numbering of local variables may differ.
                found.add(attribute.getName() + " " + annotation.getTargetType() + " " + annotation.getIndex() + " " +
                          annotation.getBoundIndex() + path + " " +
                          annotation.getAnnotation().getAnnotationType().getInternalName());
            }
        }

        if (!found.isEmpty()) {
            Collections.sort(found);
            result.put(key, found);
        }
    }
}
