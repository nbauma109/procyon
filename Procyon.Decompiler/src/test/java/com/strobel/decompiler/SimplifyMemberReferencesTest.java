package com.strobel.decompiler;

import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * The --simplify-member-references option.
 */
public class SimplifyMemberReferencesTest extends RoundTripSupport {
    private static final String STATICS =
        "public class Sample {\n" +
        "    static int count;\n" +
        "    static final int LIMIT;\n" +
        "    static {\n" +
        "        Sample.count = 2;\n" +
        "        LIMIT = Sample.count + 1;\n" +
        "    }\n" +
        "    static int total() { return 1; }\n" +
        "    static String join(String a) { return a; }\n" +
        "    static class Base {\n" +
        "        static String kind() { return \"base\"; }\n" +
        "    }\n" +
        "    static class Derived extends Base {\n" +
        "        String describe() { return Derived.kind() + Base.kind() + Sample.total(); }\n" +
        "    }\n" +
        "    static class Hiding {\n" +
        "        static int total() { return 20; }\n" +
        "        int both() { return total() + Sample.total() + Hiding.total(); }\n" +
        "    }\n" +
        "    static class Plain {\n" +
        "        int use() { return Sample.total() + Sample.join(\"ab\").length() + Plain.own(); }\n" +
        "        static int own() { return 3; }\n" +
        "    }\n" +
        "    interface Named {\n" +
        "        static String label() { return \"n\"; }\n" +
        "        default String full() { return Named.label() + Sample.total(); }\n" +
        "    }\n" +
        "    static class Impl implements Named {\n" +
        "        String both() { return Named.label() + full(); }\n" +
        "    }\n" +
        "    static int local() {\n" +
        "        class Loc {\n" +
        "            int go() { return Sample.total() + Sample.count; }\n" +
        "        }\n" +
        "        return new Loc().go();\n" +
        "    }\n" +
        "    static int shadow(int count) {\n" +
        "        Sample.count = count + Sample.count;\n" +
        "        return Sample.count + count;\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return new Derived().describe() + new Hiding().both() + new Plain().use() + new Impl().both()\n" +
        "            + local() + shadow(5) + LIMIT + Sample.<String>pick(\"z\") + Math.max(1, 2) + Integer.toString(4);\n" +
        "    }\n" +
        "    static <T> T pick(T t) { return t; }\n" +
        "}\n";

    @Test
    public void simplifiesOnlyTheReferencesWhichKeepTheirMeaning() throws Exception {
        assertRoundTrips("-g:none", "--simplify-member-references");

        final String code = assertRoundTrips("-g", "--simplify-member-references");

        assertTrue(code, code.contains("other.value"));
        assertTrue(code, code.contains("count + Sample.count"));
        assertTrue(code, code.contains("Sample.this.value + count + Sample.name()") ||
                         code.contains("Sample.this.value + count + name()"));
        assertTrue(code, code.contains("return name() + Sample.name();"));
    }

    @Test
    public void simplifiesStaticReferencesFromNestedTypes() throws Exception {
        assertRoundTripsOf(STATICS, "-g:none", "--simplify-member-references");

        final String code = assertRoundTripsOf(STATICS, "-g", "--simplify-member-references");

        assertTrue(code, code.contains("total() + Sample.total()"));
    }
}
