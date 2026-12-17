package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * Compiled by javac 9 or later, an anonymous class of a static initializer is not marked static, so that its
 * constructor looked as if it took an enclosing instance, and the first argument of the superclass constructor
 * was dropped from {@code new Num(1) { ... }}.
 */
public class AnonymousClassArgumentTest extends RoundTripSupport {
    /** The samples of the classes, compiled by javac 17 for Java 8: static initializers, an instance method and a static method. */
    @Test
    public void keepsTheArgumentsOfTheSuperclassConstructor() throws Exception {
        final File classes = folder.newFolder("compiled");

        for (final String name : new String[] { "Sample", "Sample$1", "Sample$2", "Sample$3", "Sample$4", "Sample$Num" }) {
            Files.copy(
                getClass().getResourceAsStream("/class/anonymousargument/" + name + ".class"),
                new File(classes, name + ".class").toPath()
            );
        }

        final String code = decompile(new File(classes, "Sample.class").getAbsolutePath());

        // The initializers of a static field and of a static block.
        assertTrue(code, code.contains("B = new Num(2) {"));
        assertTrue(code, code.contains("A = new Num(1) {"));
        // The enclosing instance of a class created in an instance method stays out of the arguments.
        assertTrue(code, code.contains("return new Num(n) {"));
        assertTrue(code, code.contains("return new Num(10) {"));
    }
}
