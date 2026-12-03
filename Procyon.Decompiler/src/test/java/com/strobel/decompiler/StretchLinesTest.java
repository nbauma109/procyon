package com.strobel.decompiler;

import java.io.File;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The --stretch-lines option.
 */
public class StretchLinesTest extends RoundTripSupport {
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
}
