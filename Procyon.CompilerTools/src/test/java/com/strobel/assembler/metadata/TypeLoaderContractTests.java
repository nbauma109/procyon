package com.strobel.assembler.metadata;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.*;

public class TypeLoaderContractTests {
    private static final String INTERNAL_NAME = "com/strobel/assembler/metadata/TypeLoaderContractTests";
    private static final String ALIAS = "example/Alias";

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void arrayLoaderCopiesInputAndReturnsCompleteClassBytes() throws IOException {
        final byte[] original = classBytes();
        final byte[] input = original.clone();
        final ArrayTypeLoader loader = new ArrayTypeLoader(input);
        Arrays.fill(input, (byte) 0);
        assertEquals(INTERNAL_NAME, loader.getClassNameFromArray());
        final Buffer buffer = new Buffer();
        assertFalse(loader.tryLoadType(ALIAS, buffer));
        assertTrue(loader.tryLoadType(INTERNAL_NAME, buffer));
        assertClassBytes(original, buffer);
        assertTrue(loader.tryLoadType(INTERNAL_NAME, buffer));
        assertClassBytes(original, buffer);
    }

    @Test
    public void arrayLoaderRejectsMalformedHeaderAndCachesFailure() {
        final ArrayTypeLoader loader = new ArrayTypeLoader(new byte[8]);
        final Buffer buffer = new Buffer();
        assertFalse(loader.tryLoadType(INTERNAL_NAME, buffer));
        assertFalse(loader.tryLoadType(INTERNAL_NAME, buffer));
        assertThrows(IllegalStateException.class, loader::getClassNameFromArray);
        assertThrows(IllegalStateException.class,
                     new ArrayTypeLoader(new byte[1])::getClassNameFromArray);
    }

    @Test
    public void compositeLoaderResetsFailedAttemptsAndStopsAtSuccess() throws IOException {
        final byte[] bytes = classBytes();
        final ITypeLoader failed = (name, buffer) -> {
            buffer.writeInt(123);
            return false;
        };
        final ITypeLoader delegate = new ArrayTypeLoader(bytes);
        final ITypeLoader successful = (name, buffer) -> {
            assertEquals("The buffer is reset before the next loader starts.", 0, buffer.position());
            return delegate.tryLoadType(name, buffer);
        };
        final ITypeLoader unexpected = (name, buffer) -> {
            fail("A successful loader must terminate the search.");
            return false;
        };
        final ITypeLoader[] loaders = {failed, successful, unexpected};
        final CompositeTypeLoader composite = new CompositeTypeLoader(loaders);
        loaders[1] = unexpected;
        final Buffer buffer = new Buffer();
        assertTrue(composite.tryLoadType(INTERNAL_NAME, buffer));
        assertClassBytes(bytes, buffer);
        assertFalse(new CompositeTypeLoader(failed, successful).tryLoadType(ALIAS, buffer));
        assertEquals(0, buffer.position());
    }

    @Test
    public void classpathLoaderReplacesPreviouslyLoadedBytes() {
        final ClasspathTypeLoader loader = new ClasspathTypeLoader();
        final Buffer buffer = new Buffer();
        assertTrue(loader.tryLoadType("java/lang/Object", buffer));
        final byte[] expected = Arrays.copyOf(buffer.array(), buffer.size());
        // Spoil the contents: a loader which only rewinds must not pass.
        buffer.array()[0] = 0;
        buffer.position(4);
        assertTrue(loader.tryLoadType("java/lang/Object", buffer));
        assertClassBytes(expected, buffer);
        assertFalse(loader.tryLoadType(ALIAS, buffer));
    }

    @Test
    public void archiveLoaderResolvesActualNameAfterLoadingAlias() throws IOException {
        final byte[] bytes = classBytes();
        final File archive = temporaryFolder.newFile("classes.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(archive.toPath()))) {
            output.putNextEntry(new JarEntry(ALIAS + ".class"));
            output.write(bytes);
            output.closeEntry();
        }
        try (JarFile file = new JarFile(archive)) {
            final JarTypeLoader loader = new JarTypeLoader(file);
            final Buffer buffer = new Buffer();
            assertFalse(loader.tryLoadType(INTERNAL_NAME, buffer));
            assertTrue(loader.tryLoadType(ALIAS, buffer));
            assertClassBytes(bytes, buffer);
            assertTrue(loader.tryLoadType(INTERNAL_NAME, buffer));
            assertClassBytes(bytes, buffer);
        }
    }

    @Test
    public void archiveLoaderRewindsABufferWhichIsNotAClassFile() throws IOException {
        final File archive = temporaryFolder.newFile("broken.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(archive.toPath()))) {
            output.putNextEntry(new JarEntry(INTERNAL_NAME + ".class"));
            output.write(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 });
            output.closeEntry();
        }
        try (JarFile file = new JarFile(archive)) {
            final Buffer buffer = new Buffer();

            assertTrue(new JarTypeLoader(file).tryLoadType(INTERNAL_NAME, buffer));
            assertEquals(0, buffer.position());
        }
    }

    private static byte[] classBytes() throws IOException {
        try (InputStream input = TypeLoaderContractTests.class.getResourceAsStream("/" + INTERNAL_NAME + ".class");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            assertNotNull(input);
            final byte[] chunk = new byte[4096];
            int count;
            while ((count = input.read(chunk)) != -1) {
                output.write(chunk, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static void assertClassBytes(final byte[] expected, final Buffer buffer) {
        assertEquals(0, buffer.position());
        assertEquals(expected.length, buffer.size());
        assertArrayEquals(expected, Arrays.copyOf(buffer.array(), buffer.size()));
    }
}
