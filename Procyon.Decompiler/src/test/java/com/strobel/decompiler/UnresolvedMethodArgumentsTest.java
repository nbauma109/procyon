package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A decompiler which runs on Java 8 does not find {@code List.of} and {@code Set.of}, which javac 9 and later
 * compile calls of.  Casting each argument to the {@code Object} of the descriptor would not select any
 * overload, and it makes javac infer {@code Object} for the elements.
 */
public class UnresolvedMethodArgumentsTest extends RoundTripSupport {
    /** A class compiled by javac 17 for Java 17 which calls {@code Set.of} and {@code List.of}. */
    @Test
    public void castsNoArgumentToTheObjectOfAMethodWhichIsNotFound() throws Exception {
        final File classes = folder.newFolder("compiled");
        final File copy = new File(classes, "Sample.class");

        Files.copy(getClass().getResourceAsStream("/class/unresolvedmethod/Sample.class"), copy.toPath());

        final String code = decompile(copy.getAbsolutePath());

        assertTrue(code, code.contains("Set.of(\"+\", \"-\", \"*\", \"/\")"));
        assertTrue(code, code.contains("List.of(\"\")"));
        assertFalse(code, code.contains("(Object)"));
    }
}
