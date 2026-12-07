package com.strobel.io;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

public class PathHelperTests {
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
