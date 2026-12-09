package com.strobel.io;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;

import static org.junit.Assert.*;

public class AnsiTests {
    @Test
    public void descriptionsOfStandardColoursCanBeParsedAgain() {
        for (final Ansi.Attribute attribute : Ansi.Attribute.values()) {
            for (final Ansi.Color foreground : Ansi.Color.values()) {
                for (final Ansi.Color background : Ansi.Color.values()) {
                    final String text = new Ansi(attribute, foreground, background).toString();

                    assertEquals(attribute.name() + ';' + foreground.name() + ';' + background.name(), text);
                    assertEquals(text, new Ansi(text).toString());
                }
            }
        }
    }

    @Test
    public void omittedPartsStayOmitted() {
        assertEquals("", new Ansi((Ansi.Attribute) null, (Ansi.Color) null, null).toString());
        assertEquals("BRIGHT", new Ansi("BRIGHT").toString());
        assertEquals(";RED", new Ansi(";RED").toString());
        assertEquals(";;BLUE", new Ansi(";;BLUE").toString());
        assertEquals("DIM;;CYAN", new Ansi("DIM;;CYAN").toString());
    }

    @Test
    public void descriptionsOfExtendedColoursCanBeParsedAgain() {
        final String text = new Ansi(Ansi.Attribute.NORMAL, new Ansi.AnsiColor(33), new Ansi.AnsiColor(249)).toString();

        assertEquals("NORMAL;33;249", text);
        assertEquals(text, new Ansi(text).toString());
        assertEquals(";;141", new Ansi((Ansi.Attribute) null, null, new Ansi.AnsiColor(141)).toString());
    }

    @Test
    public void unknownNamesAreIgnored() {
        assertEquals(";;GREEN", new Ansi("LOUD;MAUVE;GREEN").toString());
        assertEquals("BLINK", new Ansi("BLINK;;MAUVE").toString());
    }

    @Test
    public void coloursAreStandardOrIndexed() {
        for (final Ansi.Color colour : Ansi.Color.values()) {
            final Ansi.AnsiColor standard = Ansi.AnsiColor.forStandardColor(colour);

            assertTrue(standard.isStandardColor());
            assertEquals(colour, standard.getStandardColor());
            assertEquals(-1, standard.getColorIndex());
        }

        assertNull(Ansi.AnsiColor.forStandardColor(null));

        final Ansi.AnsiColor indexed = new Ansi.AnsiColor(200);

        assertFalse(indexed.isStandardColor());
        assertNull(indexed.getStandardColor());
        assertEquals(200, indexed.getColorIndex());
    }

    @Test
    public void printingOnlyDecoratesTheMessage() throws UnsupportedEncodingException {
        final Ansi ansi = new Ansi(Ansi.Attribute.UNDERLINE, Ansi.Color.YELLOW, Ansi.Color.BLACK);
        final String message = ansi.colorize("message");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final PrintStream stream = new PrintStream(bytes, true, "UTF-8");

        assertEquals(Ansi.SUPPORTED ? "\u001b[4;33;40mmessage\u001b[m" : "message", message);

        ansi.print(stream, "message");
        ansi.println(stream, "message");
        ansi.format(stream, "mes%s", "sage");

        assertEquals(message + message + System.lineSeparator() + message, bytes.toString("UTF-8"));
    }

    @Test
    public void theStandardStreamsReceiveTheSameText() throws UnsupportedEncodingException {
        final Ansi ansi = new Ansi(Ansi.Attribute.NORMAL, Ansi.Color.WHITE, null);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();

        try (final Redirection ignored = new Redirection(new PrintStream(out, true, "UTF-8"),
                                                         new PrintStream(err, true, "UTF-8"))) {
            ansi.out("a");
            ansi.outLine("b");
            ansi.outFormat("%s", 1);
            ansi.err("a");
            ansi.errLine("b");
            ansi.errFormat("%s", 1);
        }

        assertEquals(ansi.colorize("a") + ansi.colorize("b") + System.lineSeparator() + ansi.colorize("1"),
                     out.toString("UTF-8"));
        assertEquals(ansi.colorize("a") + ansi.colorize("b" + System.lineSeparator()) + ansi.colorize("1"),
                     err.toString("UTF-8"));
    }

    /** Replaces the standard streams until closed. */
    private static final class Redirection implements AutoCloseable {
        private final PrintStream originalOut = System.out;
        private final PrintStream originalErr = System.err;

        Redirection(final PrintStream out, final PrintStream err) {
            System.setOut(out);
            System.setErr(err);
        }

        @Override
        public void close() {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }
}
