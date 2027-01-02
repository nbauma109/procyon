/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/** The copies of a {@code finally} block on each way out are folded back into one. */
public class FinallyBlockTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String SOURCE =
        "import java.util.concurrent.locks.*;\n" +
        "public class Cleaned {\n" +
        "  static final StringBuilder log = new StringBuilder(); static final Lock lock = new ReentrantLock(); static Object cached;\n" +
        "  static void plain(boolean b) { log.append('a'); try { if (b) throw new IllegalStateException(\"p\"); log.append('b'); } finally { log.append('c'); } }\n" +
        "  static int early(int k) { try { if (k > 0) return k * 2; log.append(k); } finally { log.append('f'); } return -1; }\n" +
        "  static Object memo() { if (cached == null) { lock.lock(); try { if (cached == null) { cached = \"v\"; } } finally { lock.unlock(); } } return cached; }\n" +
        "  static String valued(int n) { try { return \"n\" + n; } finally { n++; log.append(n); } }\n" +
        "  static int loop(int k) { int s = 0; try { for (int i = 0; i < k; i++) { if (i == 3) return s; s += i; } } finally { log.append(s); } return s + 100; }\n" +
        "  public static String run() {\n" +
        "    plain(false); try { plain(true); } catch (IllegalStateException e) { log.append(e.getMessage()); }\n" +
        "    return \"\" + early(2) + early(0) + memo() + valued(4) + loop(2) + loop(9) + log;\n" +
        "  }\n" +
        "}\n";

    @Test
    public void foldsTheCopiesOfFinallyBlocks() throws Exception {
        final File original = compile(SOURCE);
        final byte[] bytes = Files.readAllBytes(new File(original, "Cleaned.class").toPath());
        final String decompiled = ModernDecompiler.decompile(bytes, name -> null).source;

        assertEquals(decompiled, run(original), run(compile(decompiled)));
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("Cleaned").getMethod("run").invoke(null);
        }
    }

    private File compile(final String source) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Cleaned.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-d", directory.getPath(), file.getPath()));
        return directory;
    }
}
