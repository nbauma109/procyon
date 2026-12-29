package com.strobel.decompiler;

import java.io.File;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The line numbers of statements inside lambda bodies.
 */
public class LambdaLineNumberTest extends RoundTripSupport {
    private static final String SAMPLE =
        "import java.util.ArrayList;\n" +            // 1
        "public class Sample {\n" +                  // 2
        "    public static String run() {\n" +       // 3
        "        ArrayList<String> list = new ArrayList<>();\n" +
        "        list.add(\"a\");\n" +               // 5
        "        list.forEach(s -> {\n" +            // 6
        "\n" +
        "\n" +
        "            System.out.print(s);\n" +       // 9
        "\n" +
        "        });\n" +
        "        return list.toString();\n" +        // 12
        "    }\n" +
        "}\n";

    @Test
    public void reportsTheLineOfAStatementInALambda() throws Exception {
        final File classes = compile("lines", "-g", SAMPLE);
        final String code = decompile("-dl", new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, code.contains("/*SL:6*/"));
        assertTrue(code, code.contains("/*EL:9*/"));
        assertTrue(code, code.contains("/*SL:12*/"));
    }

    @Test
    public void stretchesALambdaBodyToItsOwnLine() throws Exception {
        final String code = assertRoundTripsOf(SAMPLE, "-g", "-sl");

        assertEquals(code, 9, lineOf(code, "System.out.print"));
    }
}
