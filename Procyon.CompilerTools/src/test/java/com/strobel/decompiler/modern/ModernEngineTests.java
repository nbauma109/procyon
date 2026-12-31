package com.strobel.decompiler.modern;

import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class ModernEngineTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void defaultPipelineRecompilesAndPreservesArithmetic() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int run(int a, int b) { return (a + 11) * (b - 3) ^ 9; } " +
            "public static long wide(long a, long b) { return (a - b) * 123L; } " +
            "public static double fraction(double a, double b) { return (a + 2.5) / b; } " +
            "public static int identity(int a) { return a; } "+
            "public static int choose(int a, int b) { if (a < b) return a + 1; return b - 1; } }");
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getPath(), output);
        final File rebuilt = compile(output.toString());
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int x : new int[]{0, -1, 123, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
                assertEquals(left.getMethod("run", int.class, int.class).invoke(null, x, 9),
                             right.getMethod("run", int.class, int.class).invoke(null, x, 9));
            }
            for (int x : new int[]{-1, 0, 1, 10}) {
                assertEquals(left.getMethod("choose", int.class, int.class).invoke(null, x, 1),
                             right.getMethod("choose", int.class, int.class).invoke(null, x, 1));
            }
            assertEquals(left.getMethod("wide", long.class, long.class).invoke(null, Long.MIN_VALUE, 2L),
                         right.getMethod("wide", long.class, long.class).invoke(null, Long.MIN_VALUE, 2L));
            assertEquals(left.getMethod("fraction", double.class, double.class).invoke(null, 2d, 0d),
                         right.getMethod("fraction", double.class, double.class).invoke(null, 2d, 0d));
        }
    }

    @Test
    public void unsupportedBytecodeDoesNotFallBackOrEmitPartialClass() throws Exception {
        final File original = compile("public class Fixture { public static int run(int a) { try { return 100 / a; } catch (ArithmeticException e) { return -1; } } }");
        final String path = new File(original, "Fixture.class").getPath();
        final PlainTextOutput output = new PlainTextOutput();
        try {
            Decompiler.decompile(path, output);
            fail("Expected the unsupported modern opcode to be reported");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("Modern engine:"));
            assertEquals("", output.toString());
        }
        Decompiler.decompile(path, output, DecompilerSettings.legacyDefaults());
        assertTrue(output.toString(), output.toString().contains("class Fixture"));
    }


    @Test
    public void loopsLocalsAndBranchesRoundTrip() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static long run(int n) { long total = 0; for (int i = 0; i < n; i++) { " +
            "if (i % 2 == 0) total += (long) i * i; else total -= i; } return total; } " +
            "public static int nested(int n) { int sum = 0; for (int i = 0; i < n; i++) { " +
            "for (int j = 0; j < i; j++) sum += j; } return sum; } " +
            "public static int choose(int a) { int x; if (a < 0) x = 5; else x = a * 2; return x + 1; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("while ("));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            for (String method : new String[] {"run", "nested", "choose"}) {
                for (int n : new int[] {-10, 0, 1, 2, 9, 100}) {
                    assertEquals(method + " " + n, a.loadClass("Fixture").getMethod(method, int.class).invoke(null, n),
                        b.loadClass("Fixture").getMethod(method, int.class).invoke(null, n));
                }
            }
        }
    }

    @Test
    public void fieldsCallsAndConstructorsRoundTrip() throws Exception {
        final File original = compile("public class Fixture { private int count; private static int calls; " +
            "public Fixture(int n) { count = n; } " +
            "public int step(int n) { count += n; return count; } " +
            "public static int tick() { calls++; return calls; } " +
            "public static int order() { return tick() * 10 + tick(); } " +
            "public static int overloaded(int x) { return 1; } " +
            "public static int overloaded(long x) { return 2; } " +
            "public static int overload() { return overloaded(4L); } " +
            "public static int postincrement(int n) { return n++; } " +
            "public static int fieldPostincrement() { return calls++; } " +
            "public static String message() { return \"Hello\\nworld!\"; } " +
            "public static void main(String[] args) { System.out.println(message()); } }");
        final String source = decompile(original);
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            final Object l = left.getConstructor(int.class).newInstance(7);
            final Object r = right.getConstructor(int.class).newInstance(7);
            for (int n : new int[] {0, 1, -3, Integer.MAX_VALUE})
                assertEquals(left.getMethod("step", int.class).invoke(l, n), right.getMethod("step", int.class).invoke(r, n));
            for (String method : new String[] {"order", "order", "overload", "fieldPostincrement", "fieldPostincrement", "message"})
                assertEquals(left.getMethod(method).invoke(null), right.getMethod(method).invoke(null));
            assertEquals(left.getMethod("postincrement", int.class).invoke(null, Integer.MAX_VALUE),
                         right.getMethod("postincrement", int.class).invoke(null, Integer.MAX_VALUE));
            assertEquals(captureMain(left), captureMain(right));
        }
    }

    private static String captureMain(final Class<?> type) throws Exception {
        final java.io.PrintStream old = System.out;
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.PrintStream capture = new java.io.PrintStream(bytes, true, "UTF-8")) {
            System.setOut(capture);
            type.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
        }
        finally { System.setOut(old); }
        return bytes.toString("UTF-8");
    }

    private String decompile(final File original) {
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getPath(), output);
        return output.toString();
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[] { dir.toURI().toURL() }, null);
    }
}
