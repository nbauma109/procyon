package com.strobel.decompiler;

import com.strobel.decompiler.languages.LineNumberPosition;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;

import static org.junit.Assert.*;

public class LineNumberFormatterTests {
    private static final String NEWLINE = System.lineSeparator();

    @Test
    public void preservesSourceWithoutPositions() throws Exception {
        final String source = "first" + NEWLINE + "second" + NEWLINE;
        assertEquals(source, new InMemoryLineNumberFormatter(source, Collections.emptyList(),
            EnumSet.noneOf(LineNumberOption.class)).reformatFile());
    }

    @Test
    public void addsLeadingCommentsWithoutStretching() throws Exception {
        final String result = new InMemoryLineNumberFormatter("first\nsecond\nthird",
            Collections.singletonList(new LineNumberPosition(7, 2, 1)),
            EnumSet.of(LineNumberOption.LEADING_COMMENTS)).reformatFile();
        assertTrue(result.contains("/*7*/second"));
        assertEquals(3, result.split("\\R").length);
    }

    @Test
    public void stretchesSourceToOriginalLineNumber() throws Exception {
        final String result = new InMemoryLineNumberFormatter("first\nsecond",
            Collections.singletonList(new LineNumberPosition(5, 2, 1)),
            EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
        final String[] lines = result.split("\\R");
        assertEquals(5, lines.length);
        assertEquals("second", lines[4]);
    }

    @Test
    public void removesBlankLinesWhenCompressingSource() throws Exception {
        final String result = new InMemoryLineNumberFormatter("first\n\n\nsecond",
            Collections.singletonList(new LineNumberPosition(2, 4, 1)),
            EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
        assertEquals("first" + NEWLINE + "second" + NEWLINE, result);
    }

    @Test
    public void separatesMultipleOriginalPositionsOnOneLine() throws Exception {
        final String result = new InMemoryLineNumberFormatter("a(); b();",
            Arrays.asList(new LineNumberPosition(1, 1, 1), new LineNumberPosition(2, 1, 6)),
            EnumSet.of(LineNumberOption.LEADING_COMMENTS)).reformatFile();
        assertTrue(result.contains("/*1*/a();"));
        assertTrue(result.contains("/*2*/     b();"));
    }
}
