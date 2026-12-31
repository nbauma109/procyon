package com.strobel.assembler.metadata;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;

/** The hidden name and ordinal of an enum constructor are recognized by its descriptor. */
public class EnumConstructorParameterTests {
    private static final String DESCRIPTOR = "(Ljava/lang/String;I)V";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void onlyALeadingNameAndOrdinalAreSynthetic() throws Exception {
        // Without the attributes which mark the hidden parameters, as in classes of the Eclipse compiler.
        final byte[] unsigned = replace(compileEnum(), "Signature", "Ignored");
        final byte[] compiled = contains(unsigned, "MethodParameters") ? replace(unsigned, "MethodParameters", "Ignored2") : unsigned;

        assertEquals("true,true,", syntheticParameters(compiled));

        // Constructors which no Java compiler writes, but which other tools may.
        assertEquals("false,", syntheticParameters(replace(compiled, DESCRIPTOR, "(I)V")));
        assertEquals("false,false,", syntheticParameters(replace(compiled, DESCRIPTOR, "(II)V")));
        assertEquals("false,false,", syntheticParameters(replace(compiled, DESCRIPTOR, "(Ljava/lang/String;J)V")));
    }

    private byte[] compileEnum() throws IOException {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeNotNull(compiler);

        final File source = new File(folder.getRoot(), "E.java");

        Files.write(source.toPath(), "public enum E { A }".getBytes(StandardCharsets.UTF_8));

        assertEquals(0, compiler.run(null, null, null, "-d", folder.getRoot().getPath(), source.getPath()));
        return Files.readAllBytes(new File(folder.getRoot(), "E.class").toPath());
    }

    private static String syntheticParameters(final byte[] bytes) {
        final TypeDefinition type = new MetadataSystem(new ArrayTypeLoader(bytes)).lookupType("E").resolve();
        final StringBuilder result = new StringBuilder();

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            if (method.isConstructor() && !method.isTypeInitializer()) {
                for (final ParameterDefinition parameter : method.getParameters()) {
                    result.append(parameter.isSynthetic()).append(',');
                }
            }
        }

        return result.toString();
    }

    private static boolean contains(final byte[] bytes, final String text) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(new String(utf8Entry(text), StandardCharsets.ISO_8859_1));
    }

    /** Replaces a UTF-8 entry of the constant pool. */
    private static byte[] replace(final byte[] bytes, final String text, final String replacement) {
        final byte[] entry = utf8Entry(text);

        for (int i = 0; i + entry.length <= bytes.length; i++) {
            if (Arrays.equals(entry, Arrays.copyOfRange(bytes, i, i + entry.length))) {
                final ByteArrayOutputStream result = new ByteArrayOutputStream();
                final byte[] newEntry = utf8Entry(replacement);

                result.write(bytes, 0, i);
                result.write(newEntry, 0, newEntry.length);
                result.write(bytes, i + entry.length, bytes.length - i - entry.length);
                return result.toByteArray();
            }
        }

        throw new AssertionError(text);
    }

    private static byte[] utf8Entry(final String text) {
        final byte[] value = text.getBytes(StandardCharsets.UTF_8);
        final byte[] entry = new byte[value.length + 3];

        entry[0] = 1;
        entry[2] = (byte) value.length;
        System.arraycopy(value, 0, entry, 3, value.length);
        return entry;
    }
}
