package com.strobel.decompiler;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;

/** Round trips of the constructors of local classes, whose hidden parameters the source does not declare. */
public class LocalClassConstructorTests extends DecompilerTest {
    private static final String SOURCE =
        "import java.lang.annotation.*;\n" +
        "public class Sample {\n" +
        "  @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) public @interface P {}\n" +
        "  int f = 1;\n" +
        "  String unused(String a) {\n" +
        "    class Unused { final String s; Unused(@P String x) { s = x; } }\n" +
        "    return new Unused(a).s;\n" +
        "  }\n" +
        "  String used(String a) {\n" +
        "    class Used { final String s; Used(@P String x) { s = x + f; } }\n" +
        "    return new Used(a).s;\n" +
        "  }\n" +
        "  String captured(String a, final int count) {\n" +
        "    class Captured { final String s; Captured(@P String x) { s = x + count; } }\n" +
        "    return new Captured(a).s;\n" +
        "  }\n" +
        "  String delegating(String a) {\n" +
        "    class Delegating { final String s; Delegating(@P String x) { s = x + f; } Delegating() { this(\"d\"); } }\n" +
        "    return new Delegating().s + new Delegating(a).s;\n" +
        "  }\n" +
        "  String capturedDelegating(final int count, final long big) {\n" +
        "    class CapturedDelegating { final String s; CapturedDelegating(@P char x) { s = \"\" + x + count + big + f; }\n" +
        "      CapturedDelegating() { this('a'); } CapturedDelegating(@P String y) { this((char) (count + y.length())); } }\n" +
        "    return new CapturedDelegating().s + new CapturedDelegating(\"yy\").s + new CapturedDelegating('z').s;\n" +
        "  }\n" +
        "  static String staticDelegating(final char seed, final int count) {\n" +
        "    class StaticDelegating { final String r; StaticDelegating(@P String x, boolean y) { r = x + y + seed + count; }\n" +
        "      StaticDelegating(@P String x) { this(x, count > 0); } StaticDelegating() { this(\"\" + seed); r.length(); } }\n" +
        "    return new StaticDelegating().r + new StaticDelegating(\"z\").r;\n" +
        "  }\n" +
        "  String outerTyped(Sample other) {\n" +
        "    class OuterTyped { final int i; OuterTyped(@P Sample x) { i = x.f; } }\n" +
        "    return \"\" + new OuterTyped(other).i + new OuterTyped(this).i;\n" +
        "  }\n" +
        "  String initialized(final int count) {\n" +
        "    class Initialized { final int k = count + f; final String s; Initialized(@P String x) { s = x + k; } }\n" +
        "    return new Initialized(\"i\").s;\n" +
        "  }\n" +
        "  static String wide(final long big) {\n" +
        "    class Wide { final String r; Wide(@P String x) { r = x + big; } }\n" +
        "    return new Wide(\"w\").r;\n" +
        "  }\n" +
        "  static Object numbered(final long big, final String tag) {\n" +
        "    class Numbered { final Object r; Numbered(@P int x) { r = \"\" + x + tag + big; } }\n" +
        "    return new Numbered(3).r;\n" +
        "  }\n" +
        "  static String inMethod(final String tag) {\n" +
        "    class InMethod { String get(String x) { return x + tag; } }\n" +
        "    return new InMethod().get(\"m\");\n" +
        "  }\n" +
        "  static String inLocal(final String tag) {\n" +
        "    class InLocal { String get() { String a = String.valueOf(1); return a + a + tag; } }\n" +
        "    return new InLocal().get();\n" +
        "  }\n" +
        "  static String inField(final String tag) {\n" +
        "    class InField { final String s = String.valueOf(2); String get() { return s + tag; } }\n" +
        "    return new InField().get();\n" +
        "  }\n" +
        "  public static class Base { protected String s = \"base\"; }\n" +
        "  static String inherited(final String tag) {\n" +
        "    class Inherited extends Base { String get() { return s + tag; } }\n" +
        "    return new Inherited().get();\n" +
        "  }\n" +
        "  static String inAnonymous(String t) {\n" +
        "    final String tag = t.trim();\n" +
        "    return new Object() {\n" +
        "      final String s = String.valueOf(3);\n" +
        "      public String toString() { return s + tag; }\n" +
        "    }.toString();\n" +
        "  }\n" +
        "  static String inNested(final long big) {\n" +
        "    class Middle {\n" +
        "      String get() {\n" +
        "        class Inner { String get(long x) { return \"\" + x + big; } }\n" +
        "        return new Inner().get(1);\n" +
        "      }\n" +
        "    }\n" +
        "    return new Middle().get();\n" +
        "  }\n" +
        "  public static String run() {\n" +
        "    Sample t = new Sample();\n" +
        "    return t.unused(\"a\") + t.used(\"b\") + t.captured(\"c\", 2) + t.delegating(\"e\") +\n" +
        "           t.outerTyped(t) + t.initialized(3) + wide(5L) +\n" +
        "           numbered(5L, \"t\") + inMethod(\"u\") + inLocal(\"v\") + inField(\"w\") + inherited(\"y\") +\n" +
        "           inAnonymous(\"z\") + inNested(9L) + t.capturedDelegating(4, 6L) + staticDelegating('q', 8);\n" +
        "  }\n" +
        "}\n";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static final String RESOURCE_SOURCE =
        "import java.io.*;\n" +
        "public class Sample {\n" +
        "  static int resource(final StringReader x) throws IOException {\n" +
        "    class Reading {\n" +
        "      int get() throws IOException { { final int x = 1; Math.abs(x); } return x.read(); }\n" +
        "    }\n" +
        "    try (x) {\n" +
        "      return new Reading().get();\n" +
        "    }\n" +
        "  }\n" +
        "  public static String run() throws IOException {\n" +
        "    return \"\" + resource(new StringReader(\"r\"));\n" +
        "  }\n" +
        "}\n";

    private static final String INHERITING_SOURCE =
        "public class Sample {\n" +
        "  static String besideInherited(final String x) {\n" +
        "    class Beside extends Base {\n" +
        "      String get() { { final String x = \"l\"; x.length(); } return x; }\n" +
        "    }\n" +
        "    return new Beside().get();\n" +
        "  }\n" +
        "  public static String run() {\n" +
        "    return besideInherited(\"e\");\n" +
        "  }\n" +
        "}\n";

    /** The decompiled source of a class says nothing of the fields which it inherits from another one. */
    @Test
    public void namesACaptureApartFromTheFieldsInheritedFromAnotherClass() throws Exception {
        final File library = compile("class Base { protected String x2 = \"BAD\"; }", "8");
        final String[] options = { "-g", "-classpath", library.getPath() };
        final File original = compile(INHERITING_SOURCE, "8", options);

        Files.copy(new File(library, "Base.class").toPath(), new File(original, "Base.class").toPath());

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, "Sample.class").getAbsolutePath(), output, defaultSettings());

        final String code = output.toString();
        final File recompiled = compile(code, "8", options);

        Files.copy(new File(library, "Base.class").toPath(), new File(recompiled, "Base.class").toPath());

        try (final URLClassLoader actual = loader(recompiled)) {
            assertEquals(code, "e", run(actual));
        }
    }

    @Test
    public void keepsTheConstructorsOfLocalClassesForJava8() throws Exception {
        assertKeepsConstructors("8");
        assertKeepsConstructors("8", "-g", "-parameters");
    }

    @Test
    public void keepsTheConstructorsOfLocalClassesForJava21() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        Assume.assumeTrue(
            compiler != null &&
            compiler.getSourceVersions().stream().anyMatch(version -> "RELEASE_21".equals(version.name()))
        );

        assertKeepsConstructors("21");
        assertKeepsConstructors("21", "-g", "-parameters");
        assertRoundTrips(RESOURCE_SOURCE, "21");
        assertRoundTrips(RESOURCE_SOURCE, "21", "-g", "-parameters");
    }

    private void assertKeepsConstructors(final String release, final String... options) throws Exception {
        assertRoundTrips(SOURCE, release, options);
    }

    private void assertRoundTrips(final String source, final String release, final String... options) throws Exception {
        final File original = compile(source, release, options);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, "Sample.class").getAbsolutePath(), output, defaultSettings());

        final String code = output.toString();
        final File recompiled = compile(code, release, options);

        try (final URLClassLoader expected = loader(original);
             final URLClassLoader actual = loader(recompiled)) {

            assertEquals(code, constructorsOf(original, expected), constructorsOf(recompiled, actual));
            assertEquals(code, run(expected), run(actual));
        }
    }

    private File compile(final String source, final String release, final String... options) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Sample.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        assertNotNull("A Java development kit is required.", compiler);

        final List<String> arguments = new ArrayList<>(Arrays.asList("-source", release, "-target", release,
                                                                     "-d", directory.getPath()));

        arguments.addAll(Arrays.asList(options));
        arguments.add(file.getPath());

        assertEquals(source, 0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        return directory;
    }

    private static URLClassLoader loader(final File directory) throws IOException {
        return new URLClassLoader(new URL[] { directory.toURI().toURL() }, null);
    }

    private static Object run(final ClassLoader loader) throws ReflectiveOperationException {
        return loader.loadClass("Sample").getMethod("run").invoke(null);
    }

    /** The constructors of the local classes in a directory, with the annotations of their parameters. */
    private static Map<String, List<String>> constructorsOf(final File directory, final ClassLoader loader)
        throws ClassNotFoundException {

        final Map<String, List<String>> result = new TreeMap<>();
        final String[] files = directory.list();

        assertNotNull(files);

        for (final String file : files) {
            if (file.startsWith("Sample$1") && file.endsWith(".class")) {
                final List<String> constructors = new ArrayList<>();

                for (final Constructor<?> constructor : loader.loadClass(file.substring(0, file.length() - 6))
                                                              .getDeclaredConstructors()) {

                    constructors.add(constructor + " " + Arrays.deepToString(constructor.getParameterAnnotations()));
                }

                constructors.sort(null);
                result.put(file, constructors);
            }
        }

        assertFalse(result.isEmpty());
        return result;
    }
}
