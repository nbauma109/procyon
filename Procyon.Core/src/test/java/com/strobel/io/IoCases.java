package com.strobel.io;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.util.Arrays;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class IoCases {
    private IoCases() {}

    public static class AnsiTests {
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
            // An index outside the palette is refused like an unknown name.
            assertEquals(";;GREEN", new Ansi(";256;GREEN").toString());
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

    public static class PathHelperTests {
        @Rule
        public final TemporaryFolder temporaryFolder = new TemporaryFolder();

        @Test
        public void combinesRelativeAndRootedComponents() {
            final String separator = String.valueOf(PathHelper.DirectorySeparator);
            final String rooted = separator + "root";
            assertEquals("", PathHelper.combine((String[]) null));
            assertEquals("", PathHelper.combine(new String[0]));
            assertEquals("", PathHelper.combine(new String[]{null, ""}));
            assertEquals("", PathHelper.combine(null, null));
            assertEquals("leaf", PathHelper.combine(null, "leaf"));
            assertEquals("leaf", PathHelper.combine("leaf", null));
            assertEquals("leaf", PathHelper.combine("", "leaf"));
            assertEquals("leaf", PathHelper.combine("leaf", ""));
            assertEquals("base" + separator + "leaf", PathHelper.combine("base", "leaf"));
            assertEquals("base" + separator + "leaf", PathHelper.combine("base" + separator, "leaf"));
            assertEquals(rooted, PathHelper.combine("base", rooted));
            assertEquals("a" + separator + "b" + separator + "c", PathHelper.combine("a", "b", "c"));
            assertEquals(rooted + separator + "leaf",
                PathHelper.combine(new String[]{"ignored", null, rooted, "", "leaf"}));
            assertEquals("a" + separator + "b" + separator + "c",
                PathHelper.combine(new String[]{"a", "b", "", "c"}));
        }

        @Test
        public void extractsNamesAndExtensions() {
            final String separator = String.valueOf(PathHelper.DirectorySeparator);
            final String directory = "parent" + separator + "child";
            final String path = directory + separator + "archive.tar.gz";
            assertEquals(directory, PathHelper.getDirectoryName(path));
            assertEquals("", PathHelper.getDirectoryName("leaf"));
            assertEquals("", PathHelper.getDirectoryName(null));
            assertEquals("archive.tar.gz", PathHelper.getFileName(path));
            assertEquals("archive.tar", PathHelper.getFileNameWithoutExtension(path));
            assertEquals("name", PathHelper.getFileNameWithoutExtension("name"));
            assertEquals("", PathHelper.getFileNameWithoutExtension(".hidden"));
            assertEquals("", PathHelper.getFileName(directory + separator));
            assertEquals("", PathHelper.getFileName(null));
            assertEquals("", PathHelper.getFileNameWithoutExtension(null));
            assertEquals("leaf", PathHelper.getFileName("parent" + PathHelper.AlternateDirectorySeparator + "leaf"));
        }

        @Test
        public void recognizesRootsAndCanonicalizesPaths() throws IOException {
            assertFalse(PathHelper.isPathRooted(null));
            assertFalse(PathHelper.isPathRooted(""));
            assertFalse(PathHelper.isPathRooted("relative"));
            assertTrue(PathHelper.isPathRooted(String.valueOf(PathHelper.DirectorySeparator)));
            assertTrue(PathHelper.isPathRooted(String.valueOf(PathHelper.AlternateDirectorySeparator)));
            final File directory = temporaryFolder.newFolder("parent");
            final File child = new File(directory, "child");
            final String separator = String.valueOf(PathHelper.DirectorySeparator);
            assertEquals(child.getCanonicalPath(), PathHelper.getFullPath(
                directory.getPath() + separator + "." + separator + "child"));
            assertEquals(directory.getCanonicalPath(), PathHelper.getFullPath(
                child.getPath() + separator + ".."));
            assertEquals(child.getCanonicalPath(), PathHelper.getFullPath(
                directory.getPath() + separator + separator + "child   "));
            assertEquals("", PathHelper.getFullPath(null));
            assertEquals("", PathHelper.getFullPath(""));
            assertEquals(new File(System.getProperty("java.io.tmpdir")).getCanonicalPath(), PathHelper.getTempPath());
        }

        @Test
        public void rejectsInvalidAndOversizedPaths() {
            for (final char invalid : PathHelper.getInvalidPathCharacters()) {
                final String bad = "bad" + invalid + "name";
                assertThrows(IllegalArgumentException.class, () -> PathHelper.combine("base", bad));
                assertThrows(IllegalArgumentException.class, () -> PathHelper.getFileName(bad));
            }
            final char[] oversized = new char[300];
            Arrays.fill(oversized, 'a');
            final String oversizedPath = new String(oversized);
            assertThrows(IllegalArgumentException.class, () -> PathHelper.getFullPath(oversizedPath));
            assertThrows(IllegalArgumentException.class, () -> PathHelper.getFullPath("   "));
            final char[] original = PathHelper.getInvalidPathCharacters();
            original[0] = 'a';
            assertNotEquals('a', PathHelper.getInvalidPathCharacters()[0]);
            assertTrue(new String(PathHelper.getInvalidFileNameCharacters()).contains("?"));
        }
    }
}
