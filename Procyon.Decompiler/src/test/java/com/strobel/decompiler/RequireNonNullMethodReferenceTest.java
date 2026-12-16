package com.strobel.decompiler;

import java.io.File;
import java.nio.charset.StandardCharsets;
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

    /** A static call of another name, or of another class, in the same place is not a null check. */
    @Test
    public void keepsWhatIsNotTheNullCheck() throws Exception {
        final byte[] original = readResource("/class/requirenonnull/Sample.class");

        assertTrue(decompile(write("renamed", rewrite(original, "requireNonNull", "requireNonNul1"))).contains("requireNonNul1"));
        assertTrue(decompile(write("moved", rewrite(original, "java/util/Objects", "java/util/Objecte"))).contains("Objecte"));
    }

    /** Neither is a call of an instance method other than getClass. */
    @Test
    public void keepsTheCallOfAnotherInstanceMethod() throws Exception {
        final File classes = compile("older", "-g",
            "import java.util.function.*;\n" +
            "public interface Sample { Sample NOP = Function.identity()::apply; void accept(Object t); }\n");

        final byte[] original = Files.readAllBytes(new File(classes, "Sample.class").toPath());

        assertTrue(decompile(write("other", rewrite(original, "getClass", "hashCode"))).contains("hashCode"));
    }

    private static byte[] readResource(final String name) throws Exception {
        try (java.io.InputStream stream = RequireNonNullMethodReferenceTest.class.getResourceAsStream(name)) {
            return org.apache.commons.io.IOUtils.toByteArray(stream);
        }
    }

    private static byte[] rewrite(final byte[] bytes, final String from, final String to) {
        return new String(bytes, StandardCharsets.ISO_8859_1).replace(from, to).getBytes(StandardCharsets.ISO_8859_1);
    }

    private String write(final String folderName, final byte[] bytes) throws Exception {
        final File file = new File(folder.newFolder(folderName), "Sample.class");

        Files.write(file.toPath(), bytes);

        return file.getAbsolutePath();
    }
}
