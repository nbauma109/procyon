package com.strobel.decompiler;

import com.strobel.decompiler.languages.Language;
import com.strobel.decompiler.languages.Languages;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BytecodeAstLanguageTests extends DecompilerTest {
    @Test
    public void rendersOptimizedAndUnoptimizedMethodBodies() {
        for (final Language language : Arrays.asList(Languages.bytecodeAst(), Languages.bytecodeAstUnoptimized())) {
            final String output = render(Fixture.class, language, 0);
            assertTrue(output, output.contains("calculate"));
            assertTrue(output, output.contains("return"));
            assertTrue(output, output.contains("choose"));
            assertTrue(output, output.contains("safeDivide"));
            assertTrue(output, output.contains("Nested"));
        }
    }

    @Test
    public void rendersEachOptimizationStage() {
        for (final Language language : Languages.debug()) {
            final String output = render(Fixture.class, language, OPTION_EXCLUDE_NESTED);
            assertTrue(language.getName() + ": " + output, output.contains("calculate"));
            assertTrue(language.getName() + ": " + output, output.contains("return"));
            assertFalse(language.getName() + ": " + output, output.contains("class Nested"));
        }
    }

    @Test
    public void rendersInterfacesAnnotationsAndEnumerations() {
        final Language language = Languages.bytecodeAst();
        assertTrue(render(Operation.class, language, 0).contains("interface"));
        assertTrue(render(Operation.class, language, 0).contains("apply"));
        assertTrue(render(Marker.class, language, 0).contains("@interface"));
        assertTrue(render(Choice.class, language, 0).contains("enum"));
    }

    private static String render(final Class<?> type, final Language language, final int options) {
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(type.getName().replace('.', '/'), output, createSettings(language, options));
        final String text = output.toString();
        assertFalse(text, text.contains("!!! ERROR"));
        assertFalse(text, text.contains("// java.lang."));
        assertFalse(text, text.contains("// com.strobel."));
        // A failure in whatever package is written as a commented stack trace.
        assertFalse(text, text.contains("at com.strobel."));
        return text;
    }

    public interface Operation {
        int apply(int value);
    }

    public @interface Marker {
        String value();
    }

    public enum Choice {
        FIRST, SECOND
    }

    public static class Fixture {
        private static int seed = 7;

        public static int calculate(final int[] values) {
            int sum = seed;
            for (final int value : values) {
                if (value < 0) {
                    continue;
                }
                sum += value * 2;
            }
            return sum;
        }

        public static String choose(final int value) {
            switch (value) {
                case 0:
                    return "zero";
                case 2:
                    return "two";
                default:
                    return "other";
            }
        }

        public static int safeDivide(final int left, final int right) {
            try {
                return left / right;
            }
            catch (final ArithmeticException exception) {
                return -1;
            }
            finally {
                seed++;
            }
        }

        public static <T> T first(final List<T> values) {
            return values.get(0);
        }

        public static class Nested {
            public int getSeed() {
                return seed;
            }
        }
    }
}
