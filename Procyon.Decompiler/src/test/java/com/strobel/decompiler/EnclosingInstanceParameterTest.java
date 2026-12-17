package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * javac 18 and later keeps no field for the enclosing instance of an inner class which does not use it outside
 * of its constructors, so that nothing stores the first parameter of the constructors: it has to be removed
 * all the same, as the source of the call does not pass it.
 */
public class EnclosingInstanceParameterTest extends RoundTripSupport {
    /** An inner class which ignores the enclosing instance, one which reads it in its constructor, and a delegating constructor; compiled by javac 21. */
    @Test
    public void removesTheParameterWhichNothingStores() throws Exception {
        final File classes = folder.newFolder("compiled");

        for (final String name : new String[] { "Sample", "Sample$Building", "Sample$Derived", "Sample$Branch", "Sample$Uses" }) {
            Files.copy(
                getClass().getResourceAsStream("/class/enclosinginstance/" + name + ".class"),
                new File(classes, name + ".class").toPath()
            );
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        assertTrue(code, code.contains("public Building(final int left, final int height) {"));
        assertTrue(code, code.contains("public Uses(final int value) {"));
        assertTrue(code, code.contains("this.value = value + Sample.this.count;"));
        assertTrue(code, code.contains("this(value + more);"));
        assertTrue(code, code.contains("super(1, 2);"));
        assertTrue(code, code.contains("public Branch(final int value) {"));
        assertFalse(code, code.contains("(final Sample "));

        // It compiles again, and does what the original does.
        assertEquals(code, "1 2 8 12 2 7", run(compile("recompiled", "-g", code)));
    }
}
