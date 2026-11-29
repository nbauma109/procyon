package com.strobel.decompiler;

import com.strobel.decompiler.languages.LineNumberPosition;
import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class LineNumberFormatterTests {
    @Test
    public void testFileAndInMemoryFormattingWithDifferentEncodings() throws Exception {
        final String source = "String value = \"caf\u00e9\";" + System.lineSeparator();
        final List<LineNumberPosition> positions = Collections.singletonList(new LineNumberPosition(3, 1, 1));
        final EnumSet<LineNumberOption> options = EnumSet.of(LineNumberOption.LEADING_COMMENTS);
        final String expected = "/*3*/" + source;

        assertEquals(expected, new InMemoryLineNumberFormatter(source, positions, options).reformatFile());

        for (final Charset charset : new Charset[] { StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1 }) {
            final Path file = Files.createTempFile("line-number-formatter", ".java");
            try {
                Files.write(file, source.getBytes(charset));
                assertEquals(expected, new LineNumberFormatter(file.toFile(), positions, options, charset).reformatFile());
            }
            finally {
                Files.deleteIfExists(file);
            }
        }
    }
}
