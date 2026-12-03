package com.strobel.decompiler;

import com.strobel.decompiler.languages.LineNumberPosition;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;

import static org.junit.Assert.*;

public class LineStretchingTests {
    private static final String NEWLINE = System.lineSeparator();

    @Test
    public void insertsBlankLinesAboveTheSignatureOfAMethod() throws Exception {
        final String result = stretch("class A\n{\n    @Override\n    void a()\n    {\n        b();", 8, 6);
        assertEquals(lines("class A", "{", "", "", "    @Override", "    void a()", "    {", "        b();"), result);
    }

    @Test
    public void omitsBracesAroundASingleStatementWhenShortOfLines() throws Exception {
        final String result = stretch("if (a) {\n    b();\n}\nc();", 3, 4);
        assertEquals(lines("if (a)", "    b();", "c();"), result);
    }

    @Test
    public void keepsBracesAroundADeclaration() throws Exception {
        final String result = stretch("if (a) {\n    final int b = 1;\n}\nc();", 3, 4);
        assertTrue(result, result.contains("{") && result.contains("}"));
    }

    @Test
    public void omitsAnOverrideAnnotationWhichWouldCostTheLineSeparatingMethods() throws Exception {
        final String result = stretch("    }\n\n    @Override\n    void a() {\n        b();", 4, 5);
        assertEquals(lines("    }", "", "    void a() {", "        b();"), result);
    }

    @Test
    public void keepsAnOverrideAnnotationForWhichThereIsRoom() throws Exception {
        final String result = stretch("    }\n\n    @Override\n    void a() {\n        b();", 5, 5);
        assertEquals(lines("    }", "", "    @Override", "    void a() {", "        b();"), result);
    }

    @Test
    public void removesTheBlankLineAfterATypeHeaderBeforeAnOverrideAnnotation() throws Exception {
        final String result = stretch("class A {\n\n    @Override\n    void a() {\n        b();", 4, 5);
        assertEquals(lines("class A {", "    @Override", "    void a() {", "        b();"), result);
    }

    private static String lines(final String... lines) {
        return String.join(NEWLINE, lines) + NEWLINE;
    }

    @Test
    public void turnsLineCommentsIntoBlockCommentsWhenJoiningLines() throws Exception {
        final String result = stretch("a(); // first\n// second\nb();", 1, 3);
        assertEquals("a(); /* first */  /* second */  b();" + NEWLINE, result);
    }

    @Test
    public void doesNotJoinALineWhoseCommentCannotBecomeABlockComment() throws Exception {
        final String result = stretch("a(); // closes */\nb();", 1, 2);
        assertEquals("a(); // closes */" + NEWLINE + "b();" + NEWLINE, result);
    }

    @Test
    public void ignoresCommentMarkersInLiterals() throws Exception {
        final String result = stretch("a(\"//\", '\"', \"\\\"//\");\nb();", 1, 2);
        assertEquals("a(\"//\", '\"', \"\\\"//\");  b();" + NEWLINE, result);
    }

    @Test
    public void leavesTheContentOfTextBlocksUntouched() throws Exception {
        final String source = "s = \"\"\"\n  // text\n\n  \\\"\"\" more\n  \"\"\";\nb();";
        final String result = new InMemoryLineNumberFormatter(source,
            Collections.singletonList(new LineNumberPosition(1, 6, 1)),
            EnumSet.of(LineNumberOption.STRETCHED, LineNumberOption.LEADING_COMMENTS)).reformatFile();
        assertEquals(
            Arrays.asList("     s = \"\"\"", "  // text", "", "  \\\"\"\" more", "  \"\"\";  b();"),
            Arrays.asList(result.split("\\R")));
    }

    @Test
    public void joinsTheLineClosingATextBlockWithTheNextOne() throws Exception {
        final String result = stretch("s = \"\"\"\n  text\"\"\";\nb();", 2, 3);
        assertEquals("s = \"\"\"" + NEWLINE + "  text\"\"\";  b();" + NEWLINE, result);
    }

    @Test
    public void doesNotPrefixLinesInsideBlockComments() throws Exception {
        final String result = new InMemoryLineNumberFormatter("/*\n * note\n */\nb();",
            Collections.singletonList(new LineNumberPosition(4, 4, 1)),
            EnumSet.of(LineNumberOption.LEADING_COMMENTS)).reformatFile();
        assertEquals(Arrays.asList("     /*", " * note", " */", "/*4*/b();"), Arrays.asList(result.split("\\R")));
    }

    private static String stretch(final String source, final int originalLine, final int emittedLine) throws Exception {
        return new InMemoryLineNumberFormatter(source,
            Collections.singletonList(new LineNumberPosition(originalLine, emittedLine, 1)),
            EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
    }
}
