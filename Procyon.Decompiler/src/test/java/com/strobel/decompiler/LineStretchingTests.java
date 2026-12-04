package com.strobel.decompiler;

import com.strobel.decompiler.languages.LineNumberPosition;
import com.strobel.decompiler.languages.java.BraceEnforcement;
import com.strobel.decompiler.languages.java.JavaFormattingOptions;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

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
    public void keepsBracesAroundADeclarationOfAGenericType() throws Exception {
        for (final String declaration : new String[] {
            "final java.util.List<String> b = new java.util.ArrayList<>();",
            "Map<String, List<int[]>> b = null;",
            "List<?>[] b;"
        }) {
            final String result = stretch("if (a) {\n    " + declaration + "\n}\nc();", 3, 4);
            assertTrue(result, result.contains("{") && result.contains("}"));
        }
    }

    @Test
    public void keepsBracesAroundADeclarationWithNamesBeyondAscii() throws Exception {
        for (final String declaration : new String[] {
            "final Caf\\u00e9[] array = null;",
            "Caf\u00e9 b = null;",
            "final Box<\\u00e9t\\u00e9> \\u00e9 = null;",
            "return\u00e9 b;"
        }) {
            final String result = stretch("if (a) {\n    " + declaration + "\n}\nc();", 3, 4);
            assertTrue(result, result.contains("{") && result.contains("}"));
        }
    }

    @Test
    public void keepsTheBracesWhichThePrinterWouldNotRemove() throws Exception {
        for (final String statement : new String[] { "assert b;", "yield 1;" }) {
            final String result = stretch("if (a) {\n    " + statement + "\n}\nc();", 3, 4);
            assertTrue(result, result.contains("{") && result.contains("}"));
        }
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

    @Test
    public void givesUpAStrayAnchorRatherThanAllThoseAfterIt() throws Exception {
        final String result = stretch("a();\nb();\nc();\nd();\ne();", new int[] { 1, 50, 3, 4, 5 });
        assertEquals(lines("a();", "b();", "c();", "d();", "e();"), result);
    }

    @Test
    public void joinsWhereItHelpsTheMostAnchors() throws Exception {
        // Only a line saved before c() brings it and all those after it back to their numbers.
        final String result = stretch("a();\nx();\nb();\nc();\nd();", new int[] { 1, 2, 3, 3, 4 });
        assertEquals(lines("a();", "x();", "b();  c();", "d();"), result);
    }

    @Test
    public void omitsBracesWrittenOnTheirOwnLines() throws Exception {
        final String result = stretch("if (a)\n{\n    b();\n}\nc();", 3, 5);
        assertEquals(lines("if (a)", "    b();", "c();"), result);
    }

    @Test
    public void omitsTheBracesOfAnElseBlockWrittenAfterItsClosingBrace() throws Exception {
        final String result = stretch("if (a) {\n    b();\n} else {\n    c();\n}\nd();", 5, 6);
        assertEquals(lines("if (a) {", "    b();", "} else", "    c();", "d();"), result);
    }

    @Test
    public void movesABraceUpWhenOnlyOneLineIsMissingFromABlockWithBracesOnTheirOwnLines() throws Exception {
        final String result = stretch("if (a)\n{\n    b();\n}\nc();", 4, 5);
        assertEquals(lines("if (a)  {", "    b();", "}", "c();"), result);
    }

    @Test
    public void omitsTheBracesOfAnElseWrittenOnItsOwnLines() throws Exception {
        final String result = stretch("}\nelse\n{\n    c();\n}\nd();", 3, 6);
        assertEquals(lines("}  else", "    c();", "d();"), result);
    }

    @Test
    public void joinsStatementsRatherThanDroppingBracesWhichWereAskedFor() throws Exception {
        final JavaFormattingOptions preferences = JavaFormattingOptions.createDefault();
        preferences.IfElseBraceEnforcement = BraceEnforcement.AddBraces;

        final String result = stretch("x();\ny();\nif (a) {\n    b();\n}\nc();", 5, 6, preferences);

        assertEquals(lines("x();", "y();", "if (a) {", "    b();  }", "c();"), result);
    }

    @Test
    public void movesUpAnElseBeforeJoiningStatements() throws Exception {
        final String result = stretch("x();\ny();\n}\nelse {\n    c();", 4, 5);
        assertEquals(lines("x();", "y();", "}  else {", "    c();"), result);
    }

    @Test
    public void movesUpAKeywordUnlessAskedToLeaveItOnANewLine() throws Exception {
        for (final String keyword : new String[] { "else {", "else if (b) {", "catch (E e) {", "finally {", "while (b);" }) {
            final String source = "    }\n" + keyword + "\n@Override\ny();";
            final JavaFormattingOptions preferences = JavaFormattingOptions.createDefault();

            placeKeywordsOnNewLines(preferences, false);

            final String moved = stretch(source, 3, 4, preferences);

            assertTrue(moved, moved.contains("}  " + keyword) && moved.contains("@Override"));

            placeKeywordsOnNewLines(preferences, true);

            final String kept = stretch(source, 3, 4, preferences);

            assertEquals(lines("    }", keyword, "y();"), kept);
        }
    }

    @Test
    public void keepsTheBracesWhichTheEnforcementOfTheirStatementAskedFor() throws Exception {
        for (final String header : new String[] { "if (a) {", "while (a) {", "for (x : y) {", "for (;;) {" }) {
            final String source = "x();\ny();\n" + header + "\n    b();\n}\nc();";
            final JavaFormattingOptions preferences = JavaFormattingOptions.createDefault();

            enforceBraces(preferences, BraceEnforcement.DoNotChange);

            final String dropped = stretch(source, 5, 6, preferences);

            assertFalse(dropped, dropped.contains("{"));

            enforceBraces(preferences, BraceEnforcement.AddBraces);

            final String kept = stretch(source, 5, 6, preferences);

            assertTrue(kept, kept.contains("{") && kept.contains("}"));
        }
    }

    private static void placeKeywordsOnNewLines(final JavaFormattingOptions preferences, final boolean onNewLines) {
        preferences.PlaceElseOnNewLine = onNewLines;
        preferences.PlaceElseIfOnNewLine = onNewLines;
        preferences.PlaceCatchOnNewLine = onNewLines;
        preferences.PlaceFinallyOnNewLine = onNewLines;
        preferences.PlaceWhileOnNewLine = onNewLines;
    }

    private static void enforceBraces(final JavaFormattingOptions preferences, final BraceEnforcement enforcement) {
        preferences.IfElseBraceEnforcement = enforcement;
        preferences.ForBraceEnforcement = enforcement;
        preferences.ForEachBraceEnforcement = enforcement;
        preferences.WhileBraceEnforcement = enforcement;
    }

    private static String stretch(
        final String source,
        final int originalLine,
        final int emittedLine,
        final JavaFormattingOptions preferences) throws Exception {

        final AbstractLineNumberFormatter formatter = new InMemoryLineNumberFormatter(source,
            Collections.singletonList(new LineNumberPosition(originalLine, emittedLine, 1)),
            EnumSet.of(LineNumberOption.STRETCHED));

        formatter.setPreferences(preferences);

        return formatter.reformatFile();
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

    /**
     * Stretches code each line of which has a known original number.
     */
    private static String stretch(final String source, final int[] originalLines) throws Exception {
        final List<LineNumberPosition> positions = new ArrayList<>();

        for (int i = 0; i < originalLines.length; i++) {
            positions.add(new LineNumberPosition(originalLines[i], i + 1, 1));
        }

        return new InMemoryLineNumberFormatter(source, positions, EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
    }

    private static String stretch(final String source, final int originalLine, final int emittedLine) throws Exception {
        return new InMemoryLineNumberFormatter(source,
            Collections.singletonList(new LineNumberPosition(originalLine, emittedLine, 1)),
            EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
    }
}
