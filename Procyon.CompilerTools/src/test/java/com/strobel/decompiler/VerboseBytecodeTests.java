package com.strobel.decompiler;

import com.strobel.decompiler.languages.BytecodeOutputOptions;
import com.strobel.decompiler.languages.Languages;
import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.function.IntUnaryOperator;

import static org.junit.Assert.*;

public class VerboseBytecodeTests extends DecompilerTest {
    @Test
    public void rendersVerboseClassFileStructures() {
        final String output = render(Fixture.class, BytecodeOutputOptions.createVerbose(), OPTION_EXCLUDE_NESTED);
        assertContains(output, "Major version: 52", "SourceFile", "Signature", "BootstrapMethods",
            "ConstantValue", "LocalVariableTable", "StackMapTable:", "stack=", "Exceptions",
            "apply", "invokedynamic", "tableswitch", "lookupswitch", "multianewarray",
            "monitorenter", "monitorexit", "IOException");
    }

    @Test
    public void respectsHeaderAndAttributeOptions() {
        final BytecodeOutputOptions options = new BytecodeOutputOptions();
        final String output = render(Fixture.class, options, OPTION_EXCLUDE_NESTED);
        assertContains(output, "class", "denseSwitch", "tableswitch", "lookupswitch");
        assertFalse(output, output.contains("Major version:"));
        assertFalse(output, output.contains("BootstrapMethods:"));
        assertFalse(output, output.contains("LocalVariableTable:"));
        assertFalse(output, output.contains("stack="));
        assertFalse(output, output.contains("StackMapTable:"));
    }

    @Test
    public void rendersNestedTypesAndDifferentTypeKinds() {
        final BytecodeOutputOptions options = BytecodeOutputOptions.createVerbose();
        assertContains(render(Fixture.class, options, 0), "class", "Nested");
        assertContains(render(Operation.class, options, OPTION_EXCLUDE_NESTED), "interface", "apply");
        assertContains(render(Marker.class, options, OPTION_EXCLUDE_NESTED), "@interface", "value");
        assertContains(render(Choice.class, options, OPTION_EXCLUDE_NESTED), "enum", "FIRST", "SECOND");
    }

    private static String render(final Class<?> type, final BytecodeOutputOptions options, final int flags) {
        final DecompilerSettings settings = createSettings(Languages.bytecode(), flags);
        settings.setBytecodeOutputOptions(options);
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(type.getName().replace('.', '/'), output, settings);
        final String result = output.toString();
        assertFalse(result, result.contains("Method could not be disassembled"));
        return result;
    }

    private static void assertContains(final String output, final String... fragments) {
        for (final String fragment : fragments) {
            assertTrue("Missing " + fragment + " in:\n" + output, output.contains(fragment));
        }
    }

    public interface Operation {
        int apply(int value);
    }

    public @interface Marker {
        String value() default "marker";
    }

    public enum Choice {
        FIRST, SECOND
    }

    @Deprecated
    public static class Fixture<T extends Number> {
        public static final int LIMIT = 23;
        private List<T> values;

        public T first() throws IOException {
            if (values.isEmpty()) {
                throw new IOException("empty");
            }
            return values.get(0);
        }

        public IntUnaryOperator apply(final int offset) {
            return value -> value + offset;
        }

        public int denseSwitch(final int value) {
            switch (value) {
                case 0: return 10;
                case 1: return 11;
                case 2: return 12;
                default: return -1;
            }
        }

        public int sparseSwitch(final int value) {
            switch (value) {
                case 1: return 10;
                case 100: return 11;
                case 1000: return 12;
                default: return -1;
            }
        }

        public int[][] matrix(final int rows, final int columns) {
            return new int[rows][columns];
        }

        public int guarded(final int left, final int right) {
            synchronized (this) {
                try {
                    return left / right;
                }
                catch (final ArithmeticException exception) {
                    return -1;
                }
            }
        }

        public static class Nested {
        }
    }
}
