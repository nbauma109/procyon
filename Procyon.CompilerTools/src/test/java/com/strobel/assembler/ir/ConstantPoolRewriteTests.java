package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.Buffer;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** A constant pool read from a class file has to be written back byte for byte. */
public class ConstantPoolRewriteTests {
    /** The magic number and the two version numbers come before the constant pool. */
    private static final int HEADER_LENGTH = 8;

    @Test
    public void poolsOfTheClassLibraryAreWrittenBack() throws IOException {
        final File library = new File(System.getProperty("java.home"), "lib/rt.jar");

        // Later class libraries are not packaged as an archive.
        assumeTrue(library.isFile());

        final List<String> failures = new ArrayList<>();
        int checked = 0;

        try (final JarFile jar = new JarFile(library)) {
            int index = 0;

            for (final Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                final JarEntry entry = entries.nextElement();

                if (entry.getName().endsWith(".class") && index++ % 16 == 0) {
                    try (final InputStream stream = jar.getInputStream(entry)) {
                        if (!isWrittenBack(read(stream))) {
                            failures.add(entry.getName());
                        }
                    }

                    checked++;
                }
            }
        }

        assertTrue(String.valueOf(checked), checked > 500);
        assertTrue(failures.size() + " pools differ: " + failures, failures.isEmpty());
    }

    private static boolean isWrittenBack(final byte[] classFile) {
        final Buffer source = new Buffer(classFile);

        source.position(HEADER_LENGTH);

        final ConstantPool pool = ConstantPool.read(source);
        final Buffer target = new Buffer(0);

        pool.write(target);

        final List<ConstantPool.Entry> entries = new ArrayList<>();

        for (int i = 1, count = unsignedShort(classFile, HEADER_LENGTH); i < count; i++) {
            final ConstantPool.Entry entry = pool.get(i);

            assertSame(entry, pool.get(i, entry.getTag()));
            assertNotNull(entry.toString());
            entries.add(entry);

            // The two slots of a long or a double hold a single entry.
            i += entry.size() - 1;
        }

        int length = 2;

        for (final ConstantPool.Entry entry : entries) {
            length += entry.byteLength();
        }

        final byte[] expected = Arrays.copyOfRange(classFile, HEADER_LENGTH, source.position());
        final byte[] written = Arrays.copyOf(target.array(), target.position());

        return length == expected.length && Arrays.equals(expected, written);
    }

    private static int unsignedShort(final byte[] bytes, final int offset) {
        return (bytes[offset] & 0xff) << 8 | bytes[offset + 1] & 0xff;
    }

    private static byte[] read(final InputStream stream) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[4096];

        for (int count = stream.read(buffer); count >= 0; count = stream.read(buffer)) {
            bytes.write(buffer, 0, count);
        }

        return bytes.toByteArray();
    }
}
