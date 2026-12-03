package com.strobel.decompiler;

import org.junit.Test;

/**
 * Lambdas have to refer to what they capture, whether or not the variables kept their names.
 */
public class LambdaCaptureRoundTripTest extends RoundTripSupport {
    private static final String CAPTURES =
        "import java.util.function.IntSupplier;\n" +
        "import java.util.function.Supplier;\n" +
        "public class Sample {\n" +
        "    private int value = 7;\n" +
        "    static String captures(final String text) {\n" +
        "        final StringBuilder out = new StringBuilder();\n" +
        "        final int b = 2;\n" +
        "        final IntSupplier f = () -> b;\n" +
        "        out.append(f.getAsInt());\n" +
        "        final String prefix = text.concat(\"-\");\n" +
        "        final int n = prefix.length();\n" +
        "        final Supplier<String> s = () -> prefix.concat(String.valueOf(n));\n" +
        "        out.append(s.get());\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return captures(\"ab\") + new Sample().value;\n" +
        "    }\n" +
        "}\n";

    @Test
    public void refersToTheCapturedVariables() throws Exception {
        assertRoundTripsOf(CAPTURES, "-g:none");
        assertRoundTripsOf(CAPTURES, "-g");
    }
}
