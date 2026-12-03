package com.strobel.decompiler;

import org.junit.Test;

/**
 * The --merge-variables option.
 */
public class MergeVariablesTest extends RoundTripSupport {
    private static final String FLAGS =
        "public class Sample {\n" +
        "    static boolean flag(int n) { return n % 2 == 0; }\n" +
        "    static boolean[] flags = new boolean[] { true, false };\n" +
        "    static boolean state;\n" +
        "    static String mix(int n, Object o, boolean given) {\n" +
        "        StringBuilder out = new StringBuilder();\n" +
        "        {\n" +
        "            boolean a = flag(n);\n" +
        "            boolean b = flags[0];\n" +
        "            boolean c = a & b;\n" +
        "            boolean d = a | given;\n" +
        "            boolean e = c ^ d;\n" +
        "            out.append(c).append(d).append(e);\n" +
        "        }\n" +
        "        {\n" +
        "            boolean f = o instanceof String;\n" +
        "            boolean g = state;\n" +
        "            out.append(f).append(g);\n" +
        "        }\n" +
        "        {\n" +
        "            boolean h = n > 3 ? flag(n) : given;\n" +
        "            boolean i = state = h;\n" +
        "            out.append(h).append(i);\n" +
        "        }\n" +
        "        {\n" +
        "            int j = n & 1;\n" +
        "            int k = n | j;\n" +
        "            out.append(j).append(k);\n" +
        "        }\n" +
        "        {\n" +
        "            boolean m = !given;\n" +
        "            for (int x = 0; x < n; x++) {\n" +
        "                m = !m;\n" +
        "            }\n" +
        "            out.append(m);\n" +
        "        }\n" +
        "        {\n" +
        "            int q = 0;\n" +
        "            if (n > 2) {\n" +
        "                q = 1;\n" +
        "            }\n" +
        "            out.append(q + n);\n" +
        "        }\n" +
        "        {\n" +
        "            long big = n * 2L;\n" +
        "            out.append(big);\n" +
        "        }\n" +
        "        {\n" +
        "            long other = n * 3L;\n" +
        "            out.append(other);\n" +
        "        }\n" +
        "        return out.toString();\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return mix(5, \"s\", true) + mix(2, 1, false);\n" +
        "    }\n" +
        "}\n";

    @Test
    public void mergesVariablesWithoutBreakingTheCode() throws Exception {
        assertRoundTrips("-g:none", "--merge-variables");
        assertRoundTrips("-g", "--merge-variables");
    }

    @Test
    public void keepsBooleansApartFromNumbersWhenMergingVariables() throws Exception {
        assertRoundTripsOf(FLAGS, "-g:none", "--merge-variables");
        assertRoundTripsOf(FLAGS, "-g", "--merge-variables");
    }
}
