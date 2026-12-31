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
        final File original = compile("public class Fixture { public static int run(int a) { while (a > 0) a--; return a; } }");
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
