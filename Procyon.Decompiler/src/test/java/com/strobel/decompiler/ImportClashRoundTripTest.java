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
 * Checks that the simple names of the decompiled sources still name the types of the originals.
 */
public class ImportClashRoundTripTest extends RoundTripSupport {
    private static final String NESTED =
        "public class Sample {\n" +
        "    class Member extends java.awt.geom.Line2D.Double { }\n" +
        "    static class Nested extends java.awt.geom.Point2D.Float { }\n" +
        "    static String beside(final String x) {\n" +
        "        class Beside extends java.awt.geom.Line2D.Double {\n" +
        "            String get() { Double self = this; return x + self.getX2() + java.lang.Double.valueOf(1); }\n" +
        "        }\n" +
        "        return new Beside().get();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        java.util.List<String> list = new java.util.ArrayList<String>();\n" +
        "        java.util.Map<String, String> map = new java.util.HashMap<String, String>();\n" +
        "        java.awt.Point point = new java.awt.Point(1, 2);\n" +
        "        java.awt.List peer = null;\n" +
        "        list.add(beside(\"a\"));\n" +
        "        return \"\" + list + map + point.x + peer + new Nested().getX();\n" +
        "    }\n" +
        "}\n";

    @Test
    public void testNestedTypesNamedAsJavaLangTypes() throws Exception {
        final String code = assertRoundTripsOf(NESTED, "-g");

        assertTrue(code, code.contains("class Beside extends Line2D.Double"));
    }

    @Test
    public void testNestedTypesNamedAsJavaLangTypesWithCollapsedImports() throws Exception {
        final String code = assertRoundTripsOf(NESTED, "-g", "-ci");

        assertTrue(code, code.contains("class Beside extends Line2D.Double"));
        assertTrue(code, code.contains("import java.util.List;"));
    }

    @Test
    public void testNestedTypesNamedAsJavaLangTypesForRelease8() throws Exception {
        assumeTrue("JDK 8 has no --release, and the other tests compile for 8 there", SourceVersion.latest().ordinal() >= 9);
        compilerOptions.add("--release");
        compilerOptions.add("8");
        testNestedTypesNamedAsJavaLangTypesWithCollapsedImports();
    }

    @Test
    public void testImportedTypeNamedAsJavaLangTypeKeepsItsImport() throws Exception {
        final File original = folder.newFolder("original");
        final File sources = folder.newFolder("sources");
        final File thread = new File(folder.newFolder("p"), "Thread.java");
        final File sample = new File(folder.newFolder("s"), "Sample.java");

        Files.write(thread.toPath(), "package p; public class Thread { }".getBytes(StandardCharsets.UTF_8));
        Files.write(
            sample.toPath(),
            "public class Sample { public static String run() { return new p.Thread().getClass().getName(); } }"
                .getBytes(StandardCharsets.UTF_8)
        );
        javac(original, thread, sample);

        decompile("-ci", "-o", sources.getAbsolutePath(), new File(original, "Sample.class").getAbsolutePath());

        final File decompiled = new File(sources, "Sample.java");
        final String code = new String(Files.readAllBytes(decompiled.toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("import p.Thread;"));

        final File recompiled = folder.newFolder("recompiled");

        javac(recompiled, thread, decompiled);
        assertEquals(code, run(original), run(recompiled));
    }

    private static void javac(final File classes, final File... sources) {
        final String[] arguments = new String[sources.length + 3];

        arguments[0] = "-nowarn";
        arguments[1] = "-d";
        arguments[2] = classes.getPath();

        for (int i = 0; i < sources.length; i++) {
            arguments[i + 3] = sources[i].getPath();
        }

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments));
    }
}
