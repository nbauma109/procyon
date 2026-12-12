package com.strobel.decompiler.patterns;

import com.strobel.assembler.CodePrinter;
import com.strobel.decompiler.languages.TextLocation;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.TextNode;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class IdentifierAndTextNodeTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void matchesIdentifiersAgainstARegularExpression() {
        final IdentifierExpression identifier = new IdentifierExpression("value1");
        final Match match = new IdentifierExpressionRegexNode("name", "value\\d").match(identifier);

        assertTrue(match.success());
        assertSame(identifier, match.<IdentifierExpression>get("name").iterator().next());
        assertTrue(new IdentifierExpressionRegexNode("value.").matches(identifier));
        assertTrue(new IdentifierExpressionRegexNode(Pattern.compile("v.*")).matches(identifier));
        assertFalse(new IdentifierExpressionRegexNode("name", Pattern.compile("value")).matches(identifier));
        assertFalse(new IdentifierExpressionRegexNode(".*").matches(new TextNode("value1")));
        assertThrows(IllegalArgumentException.class, () -> new IdentifierExpressionRegexNode((String) null));
    }

    @Test
    public void textNodesCompareByTextAndKeepTheirLocations() {
        final TextLocation start = new TextLocation(1, 2);
        final TextLocation end = new TextLocation(1, 6);
        final TextNode node = new TextNode("text", start, end);
        final TextNode copy = new TextNode();

        copy.setText("text");
        copy.setStartLocation(start);
        copy.setEndLocation(end);

        assertTrue(node.matches(copy));
        assertFalse(node.matches(new TextNode("other")));
        assertEquals(start, copy.getStartLocation());
        assertEquals(end, copy.getEndLocation());
        assertEquals(TextLocation.EMPTY, new TextNode("x").getStartLocation());

        copy.freeze();

        assertThrows(IllegalStateException.class, () -> copy.setText("changed"));
        assertThrows(IllegalStateException.class, () -> copy.setStartLocation(end));
        assertThrows(IllegalStateException.class, () -> copy.setEndLocation(start));
    }

    @Test
    public void codePrintersFormatToAWriterAndAStream() {
        final StringWriter writer = new StringWriter();
        final CodePrinter printer = new CodePrinter(writer);

        printer.increaseIndent();
        printer.printf("%d,", 1).format("%d,", 2).printf(Locale.FRANCE, "%.1f;", 1.5).format(Locale.ROOT, "%.1f", 2.5);
        printer.decreaseIndent();
        printer.flush();

        // The calls without a locale format the digits as the default locale does.
        assertEquals(String.format("%d,%d,", 1, 2) + "1,5;2.5", writer.toString());

        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final ByteArrayOutputStream buffered = new ByteArrayOutputStream();
        final StringWriter unflushed = new StringWriter();

        try (final CodePrinter flushing = new CodePrinter(bytes, true);
             final CodePrinter buffering = new CodePrinter(buffered);
             final CodePrinter manual = new CodePrinter(unflushed, false)) {

            flushing.println("line");
            buffering.print('x');
            manual.print('y');
        }

        assertEquals("line" + System.lineSeparator(), bytes.toString());
        assertEquals("x", buffered.toString());
        assertEquals("y", unflushed.toString());
    }

    @Test
    public void codePrintersWriteFiles() throws IOException {
        final File file = folder.newFile();

        try (final CodePrinter printer = new CodePrinter(file.getPath())) {
            printer.print("named");
        }
        assertEquals("named", read(file));

        try (final CodePrinter printer = new CodePrinter(file.getPath(), "UTF-8")) {
            printer.print("é");
        }
        assertEquals("é", read(file));

        try (final CodePrinter printer = new CodePrinter(file)) {
            printer.print("direct");
        }
        assertEquals("direct", read(file));

        try (final CodePrinter printer = new CodePrinter(file, "UTF-8")) {
            printer.print("è");
        }
        assertEquals("è", read(file));
    }

    private static String read(final File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
