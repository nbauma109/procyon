package com.strobel.decompiler;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.*;

/** Recompiles decompiled Java 21 pattern switches and compares their behavior with the original. */
public class PatternSwitchRoundTripTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void enumConstantLabels() throws Exception {
        assertRoundTrip(
            "  sealed interface Shape permits Kind, Box {}\n" +
            "  enum Kind implements Shape { A, B }\n" +
            "  record Box(int size) implements Shape {}\n" +
            "  static int size(Shape shape) {\n" +
            "    return switch (shape) { case Kind.A -> 1; case Kind.B -> 2; case Box box -> box.size(); };\n" +
            "  }\n" +
            "  static String name(Shape shape) {\n" +
            "    switch (shape) { case Kind.A -> { return \"a\"; } case Kind.B -> { return \"b\"; } case Box box -> { return \"\" + box.size(); } }\n" +
            "  }\n" +
            "  static int mixed(Object o) {\n" +
            "    return switch (o) { case Kind.A -> 1; case String s -> s.length(); default -> 0; };\n" +
            "  }\n" +
            "  enum E { X, Y }\n" +
            "  static int own(E e) {\n" +
            "    return switch (e) { case X -> 1; case E o -> 2; };\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = \"\" + own(E.X) + own(E.Y);\n" +
            "    for (Shape s : new Shape[] { Kind.A, Kind.B, new Box(7) }) out += size(s) + name(s) + \";\";\n" +
            "    for (Object o : new Object[] { Kind.A, Kind.B, \"four\", 5 }) out += mixed(o) + \",\";\n" +
            "    try { size(null); } catch (NullPointerException e) { out += \"npe\"; }\n" +
            "    return out;\n" +
            "  }\n");
    }

    @Test
    public void stringIntegerAndCharacterConstantLabels() throws Exception {
        assertRoundTrip(
            "  static int text(String s) {\n" +
            "    return switch (s) { case \"a\" -> 1; case String t -> t.length(); };\n" +
            "  }\n" +
            "  static int number(Integer n) {\n" +
            "    return switch (n) { case -1 -> 9; case 1 -> 1; case Integer i when i > 5 -> 3; case Integer i -> 4; };\n" +
            "  }\n" +
            "  static int letter(Character c) {\n" +
            "    return switch (c) { case 'a' -> 1; case Character x when x > 'm' -> 2; case Character x -> 3; };\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = text(\"a\") + \",\" + text(\"abc\") + \";\";\n" +
            "    for (int n : new int[] { -1, 1, 3, 8 }) out += number(n);\n" +
            "    for (char c : new char[] { 'a', 'b', 'z' }) out += letter(c);\n" +
            "    return out;\n" +
            "  }\n");
    }

    @Test
    public void guardedLabelsAmongConstants() throws Exception {
        assertRoundTrip(
            "  enum E { X, Y, Z }\n" +
            "  static int rank(String text) {\n" +
            "    return switch (text) { case \"a\" -> 1; case String t when t.length() > 2 -> 2; case String t -> 3; };\n" +
            "  }\n" +
            "  static int ordinal(E e) {\n" +
            "    return switch (e) { case X -> 1; case E o when o.ordinal() > 1 -> 2; case E o -> 3; };\n" +
            "  }\n" +
            "  static String mixed(Object o) {\n" +
            "    String out = \"\";\n" +
            "    switch (o) {\n" +
            "      case null -> out = \"null\";\n" +
            "      case E.X -> out = \"x\";\n" +
            "      case String s when s.length() > 2 && s.startsWith(\"x\") -> out = s;\n" +
            "      case Integer i when i > 3 || i < -3 -> out = \"big\";\n" +
            "      case Double d when d > 1.5 -> out = \"double\";\n" +
            "      case Long l when !(l == 2L) -> out = \"long\";\n" +
            "      default -> {}\n" +
            "    }\n" +
            "    return out + \".\";\n" +
            "  }\n" +
            "  static int total(Object[] items) {\n" +
            "    int total = 0;\n" +
            "    for (Object o : items) {\n" +
            "      if (o == null) continue;\n" +
            "      total = total * 7 + switch (o) { case Integer i when i > 0 -> i; case String s when !s.isEmpty() -> s.length(); default -> 1; };\n" +
            "    }\n" +
            "    return total;\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = \"\" + rank(\"a\") + rank(\"abc\") + rank(\"bc\") + ordinal(E.X) + ordinal(E.Y) + ordinal(E.Z) + \";\";\n" +
            "    Object[] items = { null, E.X, E.Y, \"xyz\", \"xy\", \"abc\", \"\", 9, -9, 0, 1.0, 2.0, Double.NaN, 2L, 3L };\n" +
            "    for (Object o : items) out += mixed(o);\n" +
            "    return out + total(items);\n" +
            "  }\n");
    }

    @Test
    public void guardsOverNumbersAndNulls() throws Exception {
        assertRoundTrip(
            "  enum E { X, Y }\n" +
            "  static int range(Object o) {\n" +
            "    return switch (o) {\n" +
            "      case null -> 0;\n" +
            "      case Integer i when i >= 10 -> 1;\n" +
            "      case Integer i when i < 0 -> 2;\n" +
            "      case Integer i when i <= 3 -> 3;\n" +
            "      case Integer i when i == 5 -> 4;\n" +
            "      case Long l when l != 7L -> 5;\n" +
            "      case Double d when d < 1.0 -> 6;\n" +
            "      default -> 7;\n" +
            "    };\n" +
            "  }\n" +
            "  static int orNull(String s) {\n" +
            "    return switch (s) { case null -> 0; case \"a\" -> 1; case String t -> 2; };\n" +
            "  }\n" +
            "  static E flip(E e) {\n" +
            "    switch (e) { case X -> { return E.Y; } case E other -> { return E.X; } }\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = \"\";\n" +
            "    for (Object o : new Object[] { null, 11, 10, -1, 0, 3, 4, 5, 6L, 7L, 0.5, 2.0, Double.NaN, \"\" }) out += range(o);\n" +
            "    out += \"\" + orNull(null) + orNull(\"a\") + orNull(\"b\") + flip(E.X) + flip(E.Y);\n" +
            "    return out;\n" +
            "  }\n");
    }

    @Test
    public void statementSwitchesKeepNullOnTheDefaultArm() throws Exception {
        assertRoundTrip(
            "  static int plain(Object o) {\n" +
            "    switch (o) { case String s: return s.length(); case null, default: return 7; }\n" +
            "  }\n" +
            "  static int guarded(Object o) {\n" +
            "    switch (o) { case String s when s.length() > 1: return s.length(); case null, default: return 7; }\n" +
            "  }\n" +
            "  static String rejecting(Object o) {\n" +
            "    try {\n" +
            "      switch (o) { case String s when s.length() > 1: return s; default: return \"other\"; }\n" +
            "    } catch (NullPointerException e) { return \"npe\"; }\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = \"\";\n" +
            "    for (Object o : new Object[] { null, \"a\", \"abc\", 1 }) out += \"\" + plain(o) + guarded(o) + rejecting(o) + \";\";\n" +
            "    return out;\n" +
            "  }\n");
    }

    @Test
    public void guardedSwitchesLeavingEnclosingLoops() throws Exception {
        assertRoundTrip(
            "  static int single(Object[] row) {\n" +
            "    int total = 0;\n" +
            "    outer: for (Object o : row) {\n" +
            "      switch (o) {\n" +
            "        case Integer i when i > 9 -> { break outer; }\n" +
            "        case String s when s.isEmpty() -> { continue outer; }\n" +
            "        default -> total++;\n" +
            "      }\n" +
            "      total += 10;\n" +
            "    }\n" +
            "    return total;\n" +
            "  }\n" +
            "  static int nested(Object[][] rows) {\n" +
            "    int total = 0;\n" +
            "    outer: for (Object[] row : rows) for (Object o : row) {\n" +
            "      switch (o) {\n" +
            "        case Integer i when i > 9 -> { break outer; }\n" +
            "        case String s when s.isEmpty() -> { continue outer; }\n" +
            "        default -> total++;\n" +
            "      }\n" +
            "      total += 10;\n" +
            "    }\n" +
            "    return total;\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    String out = \"\";\n" +
            "    for (Object[] row : new Object[][] { {}, { 1, \"a\" }, { \"\", 2 }, { 3, 11, 4 } }) out += single(row) + \",\";\n" +
            "    out += nested(new Object[][] { { 1, \"\", 2 }, {}, { \"b\", 3L }, { 4, 12, 5 }, { 6 } });\n" +
            "    return out + \",\" + nested(new Object[][] { { 1 }, { 2, 3 } });\n" +
            "  }\n");
    }

    @Test
    public void statementSwitchesRunningOffTheLastArm() throws Exception {
        assertRoundTrip(
            "  static final StringBuilder LOG = new StringBuilder();\n" +
            "  static void print(Object value) {\n" +
            "    switch (value) { case String s: LOG.append(s); break; case null: break; default: break; }\n" +
            "  }\n" +
            "  static void conditional(Object value) {\n" +
            "    switch (value) { case String s: if (s.length() > 1) LOG.append(s.length()); break; default: break; }\n" +
            "    LOG.append(';');\n" +
            "  }\n" +
            "  public static String run() {\n" +
            "    for (Object o : new Object[] { \"a\", null, 1, \"bc\" }) {\n" +
            "      print(o);\n" +
            "      try { conditional(o); } catch (NullPointerException e) { LOG.append(\"npe\"); }\n" +
            "    }\n" +
            "    return LOG.toString();\n" +
            "  }\n");
    }

    @Test
    public void ecjRecordSwitchWithGuardAndThrowingAccessor() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_21")));

        for (final String mode : new String[] { "debug", "no-debug" }) {
            final File original = folder.newFolder();
            for (final String name : new String[] { "Fixture", "Fixture$Shape", "Fixture$Circle", "Fixture$Square" }) {
                final String path = "/fixtures/ecj/record-switch/" + mode + "/" + name + ".class.b64";
                try (InputStream stream = getClass().getResourceAsStream(path)) {
                    assertNotNull(path, stream);
                    Files.copy(Base64.getMimeDecoder().wrap(stream), new File(original, name + ".class").toPath());
                }
            }

            final PlainTextOutput output = new PlainTextOutput();
            Decompiler.decompile(new File(original, "Fixture.class").getAbsolutePath(), output, DecompilerSettings.javaDefaults());
            final String decompiled = output.toString();
            assertTrue(decompiled, decompiled.contains("case Square(int "));
            assertFalse(decompiled, decompiled.contains("invokedynamic"));
            final Object expected = run(original);
            assertEquals("big circle:circle:square 3:npe:IllegalStateException:side", expected);
            assertEquals(decompiled, expected, run(compile(compiler, decompiled, "-g")));
        }
    }

    private void assertRoundTrip(final String members) throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_21")));

        final String source = "public class Fixture {\n" + members + "}\n";

        for (final String debug : new String[] { "-g", "-g:none" }) {
            final File original = compile(compiler, source, debug);
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, "Fixture.class").getAbsolutePath(), output, DecompilerSettings.javaDefaults());

            final String decompiled = output.toString();

            assertFalse(decompiled, decompiled.contains("invokedynamic"));
            assertEquals(decompiled, run(original), run(compile(compiler, decompiled, debug)));
        }
    }

    private File compile(final JavaCompiler compiler, final String source, final String debug) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Fixture.java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final List<String> arguments = new ArrayList<>(Arrays.asList(debug, "--release", "21", "-d", directory.getPath()));

        arguments.add(file.getPath());

        assertEquals(source, 0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        return directory;
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            final Method method = loader.loadClass("Fixture").getMethod("run");
            return method.invoke(null);
        }
    }
}
