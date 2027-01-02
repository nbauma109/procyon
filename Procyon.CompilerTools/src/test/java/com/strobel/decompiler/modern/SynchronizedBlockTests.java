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

/** {@code synchronized} blocks are rebuilt around nesting, loops and early exits. */
public class SynchronizedBlockTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String SOURCE =
        "import java.util.*;\n" +
        "public class Locked {\n" +
        "  static final Object A = new Object(), B = new Object(); static int n; static StringBuilder log = new StringBuilder();\n" +
        "  static void nested(int k) { synchronized (A) { log.append(\"a\"); synchronized (B) { n += k; } log.append(\"b\"); } }\n" +
        "  static int nestedReturn(int k) { synchronized (A) { synchronized (B) { if (k > 0) return k; n++; } return n; } }\n" +
        "  static void loop(List<String> items) { synchronized (items) { for (String s : items) log.append(s); } synchronized (Locked.class) { n++; } }\n" +
        "  static int early(int k) { for (int i = 0; i < 5; i++) { synchronized (A) { if (i == k) return i; log.append(i); } } return -1; }\n" +
        "  static void fail(boolean b) { synchronized (A) { if (b) throw new IllegalStateException(\"x\"); n++; } }\n" +
        "  static boolean held(int k) { synchronized (A) { boolean inA = Thread.holdsLock(A); if (k > 0) { log.append(inA); } else { log.append(!inA); } } return Thread.holdsLock(A); }\n" +
        "  static void fence(Object r) { synchronized (r) { } }\n" +
        "  public static String run() {\n" +
        "    fence(A); nested(1); String r = \"\" + nestedReturn(3) + nestedReturn(0); loop(Arrays.asList(\"q\", \"r\")); r += early(2) + \"\" + early(9);\n" +
        "    try { fail(true); } catch (IllegalStateException e) { r += e.getMessage(); } fail(false); r += held(1) + \"\" + held(0);\n" +
        "    return r + n + log + Thread.holdsLock(A) + Thread.holdsLock(B);\n" +
        "  }\n" +
        "}\n";

    @Test
    public void rebuildsSynchronizedBlocks() throws Exception {
        final File original = compile(SOURCE);
        final byte[] bytes = Files.readAllBytes(new File(original, "Locked.class").toPath());
        final String decompiled = ModernDecompiler.decompile(bytes, name -> null).source;

        assertEquals(decompiled, run(original), run(compile(decompiled)));
    }

    private static Object run(final File directory) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { directory.toURI().toURL() }, null)) {
            return loader.loadClass("Locked").getMethod("run").invoke(null);
        }
    }

    private File compile(final String source) throws IOException {
        final File directory = folder.newFolder();
        final File file = new File(directory, "Locked.java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-d", directory.getPath(), file.getPath()));
        return directory;
    }
}
