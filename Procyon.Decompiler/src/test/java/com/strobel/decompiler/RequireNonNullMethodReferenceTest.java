package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Newer compilers check the receiver of a bound method reference with {@code Objects.requireNonNull}, where
 * older ones call {@code getClass}.  The check is not part of the source, and keeping it would leave the
 * initializer of an interface constant as a static block, which an interface cannot have.
 */
public class RequireNonNullMethodReferenceTest extends RoundTripSupport {
    /** An interface whose constant is {@code Function.identity()::apply}, compiled by javac 17 for Java 8. */
    @Test
    public void dropsTheNullCheckOfTheReceiver() throws Exception {
        final File classes = folder.newFolder("compiled");
        final File copy = new File(classes, "Sample.class");

        Files.copy(getClass().getResourceAsStream("/class/requirenonnull/Sample.class"), copy.toPath());

        final String code = decompile(copy.getAbsolutePath());

        assertTrue(code, code.contains("Sample NOP = Function.identity()::apply;"));
        assertFalse(code, code.contains("requireNonNull"));
        assertFalse(code, code.contains("static {"));
    }
}
