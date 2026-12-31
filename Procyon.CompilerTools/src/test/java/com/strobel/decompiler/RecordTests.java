package com.strobel.decompiler;

import org.junit.Test;

import java.io.StringWriter;

import static org.junit.Assert.assertEquals;

/**
 * Records, read from class files committed with their source, as the tests are compiled for Java 8.
 */
public class RecordTests {
    @Test
    public void keepsTheDeclaredModifiersOfRecords() {
        final StringWriter writer = new StringWriter();

        Decompiler.decompile("RecordModifiers", new PlainTextOutput(writer), DecompilerSettings.legacyDefaults());

        final StringBuilder declarations = new StringBuilder();

        for (final String line : writer.toString().split("\r?\n")) {
            if (line.contains("record ")) {
                declarations.append(line.trim()).append('\n');
            }
        }

        // The implicit modifiers, final and static, are not written.
        assertEquals("public record RecordModifiers(int a) {\n" +
                     "public record Visible(int b) {}\n" +
                     "protected record Inherited(int c) {}\n" +
                     "private record Hidden(int d) {}\n" +
                     "record Local(int e) {}\n",
                     declarations.toString());
    }
}
