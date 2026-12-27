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
    /** A class compiled by javac 17 for Java 17 which calls {@code Set.of} and {@code List.of}, with scalars, an array and null. */
    @Test
    public void castsNoArgumentToTheObjectOfAMethodWhichIsNotFound() throws Exception {
        final File classes = folder.newFolder("compiled");
        final File copy = new File(classes, "Sample.class");

        Files.copy(getClass().getResourceAsStream("/class/unresolvedmethod/Sample.class"), copy.toPath());

        final String code = decompile(copy.getAbsolutePath());

        assertTrue(code, code.contains("Set.of(\"+\", \"-\", \"*\", \"/\")"));
        assertTrue(code, code.contains("List.of(\"\")"));
        // What could be spread over the elements of a variable arity parameter keeps its cast.
        assertTrue(code, code.contains("List.of((Object)array)"));
        assertTrue(code, code.contains("List.of((Object)null)"));
        assertFalse(code, code.contains("(Object)\"") || code.contains("(Object)Integer") || code.contains("(Object)3"));
    }

    /** The cast to Object selects an overload of a class which is not found, as it may have one for a narrower type. */
    @Test
    public void keepsTheCastToObjectForAClassWhichIsNotFound() throws Exception {
        final File compiled = compile(
            "compiled",
            "-g",
            "public class Sample {\n" +
            "    public static String run() { return Lib.choose((Object) \"x\") + Lib.choose(\"x\"); }\n" +
            "}\n" +
            "class Lib {\n" +
            "    static String choose(Object value) { return \"object\"; }\n" +
            "    static String choose(String value) { return \"string\"; }\n" +
            "}\n"
        );
        final File alone = new File(folder.newFolder("alone"), "Sample.class");

        Files.copy(new File(compiled, "Sample.class").toPath(), alone.toPath());

        final String code = decompile(alone.getAbsolutePath());

        assertTrue(code, code.contains("Lib.choose((Object)\"x\")"));
    }

    /** A class compiled by javac 21 for Java 17 which passes {@code List.of()} where a list of decimals is expected. */
    @Test
    public void castsTheResultOfAFactoryWhichIsNotFoundThroughItsRawType() throws Exception {
        final File copy = new File(folder.newFolder("compiled"), "Sample.class");

        Files.copy(getClass().getResourceAsStream("/class/newerfactory/Sample.class"), copy.toPath());

        final String code = decompile(copy.getAbsolutePath());

        assertTrue(code, code.contains("(List<BigDecimal>)(List)List.of()"));
    }
}
