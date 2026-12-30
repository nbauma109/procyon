package com.strobel.decompiler;

import com.strobel.decompiler.languages.BytecodeOutputOptions;
import com.strobel.decompiler.languages.Languages;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Regression coverage for the failure shapes discussed at https://vineflower.org/output-comparison/. */
public class VineflowerComparisonTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void preservesDiscardedBoxingAndShortensWidenedFloatInitializers() throws Exception {
        final String source = "public class ComparisonFixture {\n" +
            "  public void precision() { double x = 0.2f; }\n" +
            "  public void discarded(int x) { if (x != 0) Integer.valueOf(42); else Boolean.valueOf(false); Float.valueOf(0.9f); }\n" +
            "  public static String overload(double d) { return \"double\"; }\n" +
            "  public static String overload(float f) { return \"float\"; }\n" +
            "  public static String run() { return overload((double) 0.2f); }\n" +
            "}";
        final File original = compile(source, "8");
        final String output = decompile(original);
        assertTrue(output, output.contains("double x = 0.2f"));
        assertTrue(output, output.contains("Integer.valueOf(42)"));
        assertTrue(output, output.contains("Boolean.valueOf(false)"));
        assertTrue(output, output.contains("Float.valueOf(0.9f)"));
        final File recompiled = compile(output, "8");
        try (URLClassLoader loader = loader(recompiled)) {
            assertEquals("double", loader.loadClass("ComparisonFixture").getMethod("run").invoke(null));
        }
    }

    @Test(timeout = 30000)
    public void preservesShortCircuitAssignmentsAndSwitchLoopExit() throws Exception {
        final String source = "public class ComparisonFixture {\n" +
            "  public static int assignments(int n) { int p = n * 2; int k; boolean ignored = n < 5 && (k = n + 5) > 0 && (p /= k) != 0; return p; }\n" +
            "  public static String loop(int i) { String result = \"\"; switch(i) { case 0: label: { for (int j = 0; j < 10; ++j) { if (j == 3) break label; } result += \"zero\"; } result += \"after\"; case 1: result += \"one\"; } return result; }\n" +
            "}";
        final File original = compile(source, "8");
        final String output = decompile(original);
        final File recompiled = compile(output, "8");
        try (URLClassLoader first = loader(original); URLClassLoader second = loader(recompiled)) {
            for (int i : new int[]{-6, -1, 0, 1, 2, 4, 5, 6}) {
                assertEquals(first.loadClass("ComparisonFixture").getMethod("assignments", int.class).invoke(null, i),
                             second.loadClass("ComparisonFixture").getMethod("assignments", int.class).invoke(null, i));
                assertEquals(first.loadClass("ComparisonFixture").getMethod("loop", int.class).invoke(null, i),
                             second.loadClass("ComparisonFixture").getMethod("loop", int.class).invoke(null, i));
            }
        }
    }

    @Test
    public void recoversModernPatternsAndImplicitEnumSealing() throws Exception {
        requireJava21();
        final String source = "public class ComparisonFixture {\n" +
            "  public enum Choice { A {{ System.out.print(\"a\"); }}, B {{ System.out.print(\"b\"); }} }\n" +
            "  public record Pair(int number, Object value) { public int number() { if (number < 0) throw new IllegalArgumentException(\"accessor\"); return number; } }\n" +
            "  public static String classify(Object value) { return switch(value) { case Integer n -> Integer.toString(n); case String s -> s; default -> \"other\"; }; }\n" +
            "  public static String nullable(Object value) { return switch(value) { case Integer n -> Integer.toString(n); case null, default -> \"other\"; }; }\n" +
            "  public void destructure(Pair pair) { if (pair instanceof Pair(int n, Object value)) { if (value == null) throw new IllegalStateException(\"body\"); System.out.println(n); System.out.println(value); } }\n" +
            "  public void inline(Object value) { accept(value, value instanceof String s && s.length() > 2); }\n" +
            "  private void accept(Object value, boolean flag) {}\n" +
            "  public static int anonymous() { var x = new Object() { int value() { return 7; } }; return x.value(); }\n" +
            "  public int instanceAnonymous() { var x = new Object() { int value() { return 8; } }; return x.value(); }\n" +
            "}";
        final File original = compile(source, "21");
        final String output = decompile(original);
        assertFalse(output, output.contains("permits"));
        assertFalse(output, output.contains("invokedynamic(!)"));
        assertFalse(output, output.contains("while (true)"));
        assertTrue(output, output.contains("instanceof Pair("));
        assertTrue(output, output.contains("case Integer"));
        assertTrue(output, output.contains("instanceof final String"));
        final File recompiled = compile(output, "21");
        try (URLClassLoader loader = loader(recompiled)) {
            final Class<?> type = loader.loadClass("ComparisonFixture");
            assertEquals("12", type.getMethod("classify", Object.class).invoke(null, 12));
            assertEquals("foo", type.getMethod("classify", Object.class).invoke(null, "foo"));
            assertEquals("other", type.getMethod("classify", Object.class).invoke(null, new Object()));
            assertEquals("other", type.getMethod("nullable", Object.class).invoke(null, new Object[]{null}));
            try {
                type.getMethod("classify", Object.class).invoke(null, new Object[]{null});
                fail("Null must fail an ordinary pattern switch");
            } catch (InvocationTargetException e) {
                assertTrue(e.getCause() instanceof NullPointerException);
            }
            assertEquals(7, type.getMethod("anonymous").invoke(null));
            assertEquals(8, type.getMethod("instanceAnonymous").invoke(type.getConstructor().newInstance()));
            final Class<?> pair = loader.loadClass("ComparisonFixture$Pair");
            final Object receiver = type.getConstructor().newInstance();
            type.getMethod("destructure", pair).invoke(receiver, new Object[]{null});
            final java.lang.reflect.Method destructure = type.getMethod("destructure", pair);
            final Object badAccessor = pair.getConstructor(int.class, Object.class).newInstance(-1, "ok");
            final Object badBody = pair.getConstructor(int.class, Object.class).newInstance(1, null);
            try {
                destructure.invoke(receiver, badAccessor);
                fail("Expected a MatchException from the accessor");
            } catch (InvocationTargetException e) {
                assertEquals("java.lang.MatchException", e.getCause().getClass().getName());
                assertTrue(e.getCause().getCause() instanceof IllegalArgumentException);
            }
            try {
                destructure.invoke(receiver, badBody);
                fail("Expected the original exception from the pattern body");
            } catch (InvocationTargetException e) {
                assertTrue(e.getCause() instanceof IllegalStateException);
            }
        }
    }

    @Test
    public void recoversSwitchResultsAndStatementPatterns() throws Exception {
        requireJava21();
        final String source = "public class ComparisonFixture {\n" +
            "  Object value; double widened = 0.3f; double ordinary = 0.3;\n" +
            "  public String field() { return switch(value) { case Integer n -> Integer.toString(n); case String s -> s; default -> null; }; }\n" +
            "  public static String supplied(java.util.function.Supplier<Object> s) { return switch(s.get()) { case Integer n -> Integer.toString(n); case String t -> t; default -> \"other\"; }; }\n" +
            "  public static void statement(Object value) { switch(value) { case Integer i: System.out.println(Integer.toString(i)); break; case String s: System.out.println(s); break; default: break; } }\n" +
            "  public static String printed(Object value) { return switch(value) { case Integer n -> Integer.toString(n); case String s -> s; case null, default -> \"other\"; }; }\n" +
            "  public void inlineAgain(Object value) { boolean b = value instanceof String s && s.length() > 2; accept(value, b); }\n" +
            "  private void accept(Object value, boolean flag) {}\n" +
            "}";
        final File original = compile(source, "21");
        final String output = decompile(original);
        assertTrue(output, output.contains("case String"));
        assertTrue(output, output.contains("double widened = 0.3f"));
        final File recompiled = compile(output, "21");
        try (URLClassLoader first = loader(original); URLClassLoader second = loader(recompiled)) {
            final Class<?> a = first.loadClass("ComparisonFixture");
            final Class<?> b = second.loadClass("ComparisonFixture");
            for (final Object value : new Object[] { "text", 4, new Object(), null }) {
                assertEquals(a.getMethod("printed", Object.class).invoke(null, value),
                             b.getMethod("printed", Object.class).invoke(null, value));
            }
        }
    }

    @Test
    public void leavesUnsupportedPatternShapesUnchanged() throws Exception {
        requireJava21();
        final String source = "public class ComparisonFixture {\n" +
            "  record Pair(int number, Object value) {}\n" +
            "  public void guarded(Object value) { switch(value) { case String s when s.length() > 2: System.out.print(s); break; default: break; } }\n" +
            "  public void constants(Object value) { switch(value) { case String s: System.out.print(s); break; case null: break; default: break; } }\n" +
            "  public void loop(Pair pair) { while(pair instanceof Pair(int n, Object value)) { System.out.println(n); if (value == null) break; } }\n" +
            "  public void ordinary(Object value) { while(true) { if (value instanceof String) { System.out.println(value); return; } if (value == null) break; } }\n" +
            "}";
        final String output = decompile(compile(source, "21"));
        assertTrue(output, output.contains("SwitchBootstraps.typeSwitch"));
        assertTrue(output, output.contains("while"));
    }

    @Test
    public void readsDynamicConstantsAmongBootstrapArguments() throws Exception {
        requireJava21();
        final String source =
            "public class ComparisonFixture {\n" +
            "  sealed interface Shape permits Kind, Box {}\n" +
            "  enum Kind implements Shape { A, B }\n" +
            "  record Box(int size) implements Shape {}\n" +
            "  static int size(Shape shape) {\n" +
            "    return switch (shape) { case Kind.A -> 1; case Kind.B -> 2; case Box box -> box.size(); };\n" +
            "  }\n" +
            "}";
        final File directory = compile(source, "21");
        final String output = decompile(directory);
        assertTrue(output, output.contains("SwitchBootstraps.typeSwitch"));

        final DecompilerSettings listing = defaultSettings();
        listing.setLanguage(Languages.bytecode());
        listing.setBytecodeOutputOptions(BytecodeOutputOptions.createVerbose());
        final PlainTextOutput bytecode = new PlainTextOutput();
        Decompiler.decompile(new File(directory, "ComparisonFixture.class").getAbsolutePath(), bytecode, listing);
        assertTrue(bytecode.toString(), bytecode.toString().contains("invoke:Ljava/lang/Enum$EnumDesc;"));
    }

    @Test
    public void keepsSwitchesWithConstantsAmongGuardedPatterns() throws Exception {
        requireJava21();
        final String source =
            "public class ComparisonFixture {\n" +
            "  static int rank(String text) {\n" +
            "    return switch (text) { case \"a\" -> 1; case String t when t.length() > 2 -> 2; case String t -> 3; };\n" +
            "  }\n" +
            "}";
        final String output = decompile(compile(source, "21"));
        assertTrue(output, output.contains("SwitchBootstraps.typeSwitch"));
    }

    private static void requireJava21() {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_21")));
    }

    private File compile(final String source, final String version) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "ComparisonFixture.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        assertEquals(source, 0, compiler.run(null, null, null, "-g", "-source", version, "-target", version,
            "-d", directory.getPath(), file.getPath()));
        return directory;
    }

    private static String decompile(final File directory) {
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(directory, "ComparisonFixture.class").getAbsolutePath(), output, defaultSettings());
        return output.toString();
    }

    private static URLClassLoader loader(final File directory) throws Exception {
        return new URLClassLoader(new URL[]{directory.toURI().toURL()}, null);
    }
}
