package com.strobel.decompiler;

import org.junit.Test;

public class ConditionalFieldAssignmentTests extends DecompilerTest {
    public static class Fixture {
        public int value;
        public int other;

        public boolean reverseGuard(final boolean guard, final int incoming) {
            if (!guard) {
                value = incoming;
                if (value == incoming) {
                    return true;
                }
            }
            return false;
        }

        public boolean bothBranches(final boolean guard, final int incoming) {
            if (guard) {
                value = incoming;
                if (value == incoming) {
                    return true;
                }
            }
            else {
                other = incoming;
                if (other == incoming) {
                    return true;
                }
            }
            return false;
        }
    }

    @Test
    public void preservesAssignmentsBeforeFieldReads() {
        verifyOutput(
            Fixture.class,
            defaultSettings(),
            "public static class Fixture {\n" +
            "    public int value;\n" +
            "    public int other;\n" +
            "    public boolean reverseGuard(final boolean guard, final int incoming) {\n" +
            "        if (!guard) {\n" +
            "            this.value = incoming;\n" +
            "            if (this.value == incoming) {\n" +
            "                return true;\n" +
            "            }\n" +
            "        }\n" +
            "        return false;\n" +
            "    }\n" +
            "    public boolean bothBranches(final boolean guard, final int incoming) {\n" +
            "        if (guard) {\n" +
            "            this.value = incoming;\n" +
            "            if (this.value == incoming) {\n" +
            "                return true;\n" +
            "            }\n" +
            "        } else {\n" +
            "            this.other = incoming;\n" +
            "            if (this.other == incoming) {\n" +
            "                return true;\n" +
            "            }\n" +
            "        }\n" +
            "        return false;\n" +
            "    }\n" +
            "}\n"
        );
    }
}
