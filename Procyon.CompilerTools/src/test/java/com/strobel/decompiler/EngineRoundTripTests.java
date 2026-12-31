package com.strobel.decompiler;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class EngineRoundTripTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void legacyPreservesControlFlowAndExceptionBehaviour() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeNotNull(compiler);
        final String source =
            "public class EngineFixture {\n" +
            "  public static int run(int n) {\n" +
            "    int total = 0;\n" +
            "    for (int i = 0; i < n; i++) {\n" +
            "      try {\n" +
            "        if (i % 3 == 0) continue;\n" +
            "        total += switchValue(i % 4);\n" +
            "      } finally { total++; }\n" +
            "    }\n" +
            "    return total;\n" +
            "  }\n" +
            "  private static int switchValue(int v) {\n" +
            "    switch (v) { case 0: return 7; case 1: return 9; default: return -2; }\n" +
            "  }\n" +
            "}\n";

        final File original = compile(compiler, source);
        for (final DecompilerEngine engine : new DecompilerEngine[] { DecompilerEngine.LEGACY }) {
            final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
            settings.setEngine(engine);
            final PlainTextOutput output = new PlainTextOutput();
            Decompiler.decompile(new File(original, "EngineFixture.class").getAbsolutePath(), output, settings);
            final String result = output.toString();
            assertFalse(result, result.contains("An error occurred while decompiling"));
            final File rebuilt = compile(compiler, result);
            for (int n = 0; n < 20; n++) {
                assertEquals(engine.name(), invoke(original, n), invoke(rebuilt, n));
            }
        }
    }

    private File compile(final JavaCompiler compiler, final String source) throws Exception {
        final File directory = folder.newFolder();
        final File file = new File(directory, "EngineFixture.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, compiler.run(null, null, null, "-g", "-d", directory.getPath(), file.getPath()));
        return directory;
    }

    private static Object invoke(final File directory, final int n) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("EngineFixture").getMethod("run", int.class).invoke(null, n);
        }
    }
}
