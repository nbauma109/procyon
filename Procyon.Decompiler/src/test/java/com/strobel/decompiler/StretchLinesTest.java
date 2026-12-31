package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.decompiler.languages.TypeDecompilationResults;
import com.strobel.decompiler.languages.java.BraceEnforcement;
import com.strobel.decompiler.languages.java.BraceStyle;
import com.strobel.decompiler.languages.java.JavaFormattingOptions;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumSet;
import javax.tools.ToolProvider;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The --stretch-lines option.
 */
public class StretchLinesTest extends RoundTripSupport {
    private static final String CROWDED =
        "import java.util.List;\n" +
        "import java.util.ArrayList;\n" +
        "import java.util.Map;\n" +
        "import java.util.HashMap;\n" +
        "public class Sample {\n" +
        "    static int sum(int n) { List<Integer> l = new ArrayList<Integer>(); Map<Integer, Integer> m = new HashMap<Integer, Integer>();\n" +
        "        for (int i = 0; i < n; i++) { l.add(i); }\n" +
        "        if (l.size() > 2) { m.put(1, 2); } else { m.put(2, 3); } return l.size() + m.size(); }\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "    public static String run() {\n" +
        "        return \"\" + sum(5);\n" +
        "    }\n" +
        "}\n";

    private static final String CLASHING =
        "import java.util.List;\n" +
        "import java.util.ArrayList;\n" +
        "import java.awt.Point;\n" +
        "import java.awt.Color;\n" +
        "public class Sample {\n" +
        "    static int sum(int n) { List<Point> l = new ArrayList<Point>(); Color c = Color.RED;\n" +
        "        for (int i = 0; i < n; i++) { l.add(new Point(i, i)); }\n" +
        "        if (l.size() > 2) { l.remove(0); } else { l.add(new Point()); } return l.size() + c.getRed(); }\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "    public static String run() {\n" +
        "        return \"\" + sum(5);\n" +
        "    }\n" +
        "}\n";

    private static final String EXTERNAL =
        "import p.List;\n" +
        "import java.awt.Point;\n" +
        "import java.awt.Color;\n" +
        "public class Sample {\n" +
        "    static int sum(int n) { List l = new List(); Color c = Color.RED;\n" +
        "        for (int i = 0; i < n; i++) { l.add(new Point(i, i)); }\n" +
        "        if (l.size() > 2) { l.add(null); } else { l.add(new Point()); } return l.size() + c.getRed(); }\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "    public static String run() {\n" +
        "        return \"\" + sum(5);\n" +
        "    }\n" +
        "}\n";

    /** A method short of room next to one whose variables have room to stay apart. */
    private static final String UNEVEN =
        "public class Sample {\n" +
        "    static String crowded(int n) { StringBuilder out = new StringBuilder();\n" +
        "        { int a; if (n > 1) { out.append('>'); a = 1; } else { a = n; } out.append(a * a); }\n" +
        "        { int b; if (n > 2) { out.append('>'); b = 2; } else { b = n; } out.append(b * b); }\n" +
        "        return out.toString(); }\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "\n" +
        "    static String roomy(int n) {\n" +
        "        StringBuilder out = new StringBuilder();\n" +
        "        {\n" +
        "            int c;\n" +
        "            if (n > 3) {\n" +
        "                out.append('>');\n" +
        "                c = 3;\n" +
        "            }\n" +
        "            else {\n" +
        "                c = n;\n" +
        "            }\n" +
        "            out.append(c * c);\n" +
        "        }\n" +
        "        {\n" +
        "            int d;\n" +
        "            if (n > 4) {\n" +
        "                out.append('>');\n" +
        "                d = 4;\n" +
        "            }\n" +
        "            else {\n" +
        "                d = n;\n" +
        "            }\n" +
        "            out.append(d * d);\n" +
        "        }\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return crowded(1) + roomy(5);\n" +
        "    }\n" +
        "}\n";

    private static final String OVERRIDES =
        "public class Sample {\n" +
        "    public static Object run() {\n" +
        "        return new Sample().toString() + new Sample().hashCode();\n" +
        "    }\n" +
        "\n" +
        "    public String toString() {\n" +
        "        return \"x\";\n" +
        "    }\n" +
        "\n" +
        "    @Override\n" +
        "    public int hashCode() {\n" +
        "        return 1;\n" +
        "    }\n" +
        "}\n";

    @Test
    public void stretchesLinesWithoutBreakingTheCode() throws Exception {
        assertRoundTrips("-g", "--stretch-lines");
        assertRoundTrips("-g:none", "--stretch-lines", "--with-line-numbers");

        final String code = assertRoundTrips("-g", "--stretch-lines", "--with-line-numbers");
        assertStatementKeptItsLine(code);
    }

    private static void assertStatementKeptItsLine(final String code) {
        assertEquals(code, lineOf(SOURCE, "p = 5;"), lineOf(code, "p = 5;"));
    }

    @Test
    public void stretchesLinesOnTheConsole() throws Exception {
        final File classFile = new File(compile("original", "-g", SOURCE), "Sample.class");
        final String printed = decompile("--stretch-lines", "--with-line-numbers", classFile.getAbsolutePath());

        assertTrue(printed, printed.contains("/*"));
        assertStatementKeptItsLine(printed);
    }

    @Test
    public void writesOverrideAnnotationsOnlyWhereTheLinesAllowThemWhileStretching() throws Exception {
        final String code = assertRoundTripsOf(OVERRIDES, "-g", "--stretch-lines");

        assertEquals(code, 1, code.split("@Override", -1).length - 1);
        assertTrue(code, code.indexOf("toString() {") < code.indexOf("@Override"));
        assertEquals(code, lineOf(OVERRIDES, "return \"x\";"), lineOf(code, "return \"x\";"));
        assertEquals(code, lineOf(OVERRIDES, "return 1;"), lineOf(code, "return 1;"));
    }

    @Test
    public void shortensCrowdedCodeWhileStretching() throws Exception {
        final String code = assertRoundTripsOf(CROWDED, "-g", "--stretch-lines");

        assertTrue(code, code.contains("import java.util.*;"));
        assertEquals(code, lineOf(CROWDED, "return \"\" + sum(5);"), lineOf(code, "return \"\" + sum(5);"));
    }

    @Test
    public void mergesVariablesOnlyInTheMethodsShortOfRoomWhileStretching() throws Exception {
        final String code = assertRoundTripsOf(UNEVEN, "-g:lines", "--stretch-lines");
        final int roomy = code.indexOf("String roomy(");

        assertEquals(code, 1, declarations(code.substring(0, roomy)));
        assertEquals(code, 2, declarations(code.substring(roomy)));
        assertEquals(code, lineOf(UNEVEN, "return crowded(1)"), lineOf(code, "return crowded(1)"));
    }

    private static int declarations(final String code) {
        return code.split("\\bint n\\d+;", -1).length - 1;
    }

    @Test
    public void keepsImportsExplicitWherePackagesShareANameWhileStretching() throws Exception {
        assertRoundTripsOf(CLASHING, "-g", "--stretch-lines", "--with-line-numbers");

        final String code = assertRoundTripsOf(CLASHING, "-g", "--stretch-lines");

        assertTrue(code, code.contains("import java.util.List;") || code.contains("import java.util.*;"));
        assertTrue(code, !code.contains("import java.awt.*;") || !code.contains("import java.util.*;"));
    }

    @Test
    public void keepsImportsExplicitWhereAnImportedTypeIsMissingWhileStretching() throws Exception {
        final File sources = folder.newFolder("external-java");
        final File classes = folder.newFolder("external");
        final File list = new File(sources, "p/List.java");
        final File sample = new File(sources, "Sample.java");

        Files.createDirectories(list.getParentFile().toPath());
        Files.write(list.toPath(), ("package p; public class List { public void add(Object o) { }" +
                                    " public int size() { return 0; } }").getBytes(StandardCharsets.UTF_8));
        Files.write(sample.toPath(), EXTERNAL.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g", "-nowarn", "-d", classes.getPath(), list.getPath(), sample.getPath()));
        Files.delete(new File(classes, "p/List.class").toPath());

        final String code = decompile("--stretch-lines", new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, code.contains("import p.List;"));
    }

    @Test
    public void stretchesLinesInEveryBraceStyle() throws Exception {
        for (final BraceStyle style : BraceStyle.values()) {
            for (final BraceEnforcement enforcement : BraceEnforcement.values()) {
                assertStretchedRoundTrip(style, enforcement);
            }
        }
    }

    /**
     * Stretches code printed in the given style, which the command line cannot ask for, and checks
     * that it still compiles, behaves the same and has its statement on its original line.
     */
    private void assertStretchedRoundTrip(final BraceStyle style, final BraceEnforcement enforcement) throws Exception {
        final String name = style + "-" + enforcement;
        final File original = compile(name + "-original", "-g", CROWDED);
        final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
        final JavaFormattingOptions formatting = settings.getJavaFormattingOptions();

        formatting.ClassBraceStyle = style;
        formatting.MethodBraceStyle = style;
        formatting.StatementBraceStyle = style;
        formatting.IfElseBraceEnforcement = enforcement;
        formatting.ForBraceEnforcement = enforcement;
        formatting.ForEachBraceEnforcement = enforcement;
        formatting.WhileBraceEnforcement = enforcement;
        settings.setStretchLines(true);
        settings.setTypeLoader(new CompositeTypeLoader(new ArrayTypeLoader(
            Files.readAllBytes(new File(original, "Sample.class").toPath())), new InputTypeLoader()));

        final String code = stretched(settings);

        assertEquals(code, run(original), run(compile(name + "-recompiled", "-g", code)));
        assertEquals(name + "\n" + code, lineOf(CROWDED, "return \"\" + sum(5);"), lineOf(code, "return \"\" + sum(5);"));
    }

    private static String stretched(final DecompilerSettings settings) throws IOException {
        final DecompilationOptions options = new DecompilationOptions();

        options.setSettings(settings);
        options.setFullDecompilation(true);

        final StringWriter emitted = new StringWriter();
        final TypeDefinition type = new MetadataSystem(settings.getTypeLoader()).lookupType("Sample").resolve();
        final TypeDecompilationResults results =
            settings.getLanguage().decompileType(type, new PlainTextOutput(emitted), options);
        final AbstractLineNumberFormatter formatter = new InMemoryLineNumberFormatter(
            emitted.toString(), results.getLineNumberPositions(), EnumSet.of(LineNumberOption.STRETCHED));

        formatter.setPreferences(settings.getJavaFormattingOptions());

        return formatter.reformatFile();
    }
}
