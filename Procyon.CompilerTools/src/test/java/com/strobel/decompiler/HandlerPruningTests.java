package com.strobel.decompiler;

import org.junit.Test;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.URL;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Exception handler pruning, on methods of published libraries. */
public class HandlerPruningTests {
    private static final String LEGACY_MANAGER = "org/eclipse/aether/internal/impl/LegacyTrackingFileManager";
    private static final String NAMED_LOCK_MANAGER = "org/eclipse/aether/internal/impl/NamedLocksTrackingFileManager";

    private static String decompileMethod(final String internalName, final String signature) {
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(internalName, output, DecompilerTest.defaultSettings());

        final String code = output.toString().replace("\r\n", "\n");
        final int start = code.indexOf("    " + signature);

        assertTrue(code, start >= 0);

        return code.substring(start, code.indexOf("\n    }\n", start) + 7);
    }

    /** The catch-all handler of the finally block also covers the catch block, which has to be trimmed. */
    @Test
    public void testReturnsInsideTryCatchFinallyInSynchronizedBlock() throws Exception {
        final URL fixture = getClass().getClassLoader().getResource("fixtures/maven-resolver-1.0.3/TrackingFileManager.class");
        assertNotNull(fixture);

        assertEquals(
            "    public Properties read(final File file) {\n" +
            "        synchronized (this.getLock(file)) {\n" +
            "            FileLock lock = null;\n" +
            "            FileInputStream stream = null;\n" +
            "            try {\n" +
            "                if (!file.exists()) {\n" +
            "                    return null;\n" +
            "                }\n" +
            "                stream = new FileInputStream(file);\n" +
            "                lock = this.lock(stream.getChannel(), Math.max(1L, file.length()), true);\n" +
            "                final Properties props = new Properties();\n" +
            "                props.load(stream);\n" +
            "                return props;\n" +
            "            } catch (final IOException e) {\n" +
            "                this.logger.warn(\"Failed to read tracking file \" + file, (Throwable)e);\n" +
            "            } finally {\n" +
            "                this.release(lock, file);\n" +
            "                this.close(stream, file);\n" +
            "            }\n" +
            "        }\n" +
            "        return null;\n" +
            "    }\n",
            decompileMethod(new File(fixture.toURI()).getCanonicalPath(), "public Properties read(")
        );
    }

    /** The lock and channel are closed before unlinking, even though the resource body is empty. */
    @Test
    public void testEmptyTryWithTwoResourcesInsideSynchronizedBlock() {
        final String method = decompileMethod(LEGACY_MANAGER, "public boolean delete(final Path ");
        assertTrue(method, method.contains("synchronized (mutex(path))"));
        assertTrue(method, method.contains("try (final FileChannel fileChannel = FileChannel.open(path, StandardOpenOption.WRITE);"));
        assertTrue(method, method.contains("final FileLock unused = this.fileLock(fileChannel, false)) {}\n" +
                                           "                    Files.delete(path);\n" +
                                           "                    return true;"));
        assertTrue(method, method.contains("catch (final NoSuchFileException "));
        assertTrue(method, method.contains("catch (final IOException "));
    }

    @Test
    public void testReturnInsideTwoResourcesAndSynchronizedBlock() {
        final String method = decompileMethod(LEGACY_MANAGER, "public Properties read(final Path ");
        assertTrue(method, method.contains("synchronized (mutex(path))"));
        assertTrue(method, method.contains("try (final FileChannel fileChannel = FileChannel.open(path, StandardOpenOption.READ);"));
        assertTrue(method, method.contains("final FileLock unused = this.fileLock(fileChannel, true)) {"));
        assertTrue(method, method.contains("props.load(Channels.newInputStream(fileChannel));\n" +
                                           "                    return props;"));
        assertTrue(method, method.contains("catch (final NoSuchFileException "));
        assertTrue(method, method.contains("catch (final IOException "));
        assertTrue(method, method.contains("return null;"));
    }

    @Test
    public void testUpdateInsideTwoResourcesAndSynchronizedBlock() {
        final String method = decompileMethod(LEGACY_MANAGER, "public Properties update(final Path ");
        assertTrue(method, method.contains("synchronized (mutex(path))"));
        assertTrue(method, method.contains("try (final FileChannel fileChannel = FileChannel.open(path,"));
        assertTrue(method, method.contains("final FileLock unused = this.fileLock(fileChannel, false)) {"));
        assertTrue(method, method.contains("for (final Map.Entry<String, String> update : updates.entrySet())"));
        assertTrue(method, method.contains("fileChannel.truncate(written);\n" +
                                           "                return props;"));
    }

    /** The lock is unlocked in the inner finally, then closed by the outer resource. */
    @Test
    public void testReturnAndCatchReturnWithNamedLock() {
        final String method = decompileMethod(NAMED_LOCK_MANAGER, "public Properties read(final Path ");
        assertNamedLockCleanup(method, "namedLock");
        assertTrue(method, method.contains("try (final InputStream in = Files.newInputStream(path,"));
        assertTrue(method, method.contains("return props;"));
        assertTrue(method, method.contains("catch (final NoSuchFileException "));
        assertTrue(method, method.contains("return null;"));
        assertTrue(method, method.contains("catch (final IOException "));
    }

    /** The nested output stream must close before moving the collocated temporary file. */
    @Test
    public void testNestedResourcesForAtomicTrackingFileUpdate() {
        final String method = decompileMethod(NAMED_LOCK_MANAGER, "public Properties update(final Path ");
        assertNamedLockCleanup(method, "lock");
        assertTrue(method, method.contains("try (final PathProcessor.CollocatedTempFile tempFile = this.pathProcessor.newTempFile(path)) {"));
        assertTrue(method, method.contains("try (final OutputStream out = Files.newOutputStream(tempFile.getPath(),"));
        assertTrue(method, method.contains("props.store(out,"));
        assertTrue(method, method.contains("}\n                        tempFile.move();"));
        assertTrue(method, method.contains("return props;"));
    }

    @Test
    public void testPrimitiveReturnsWithNamedLock() {
        final String method = decompileMethod(NAMED_LOCK_MANAGER, "public boolean delete(final Path ");
        assertNamedLockCleanup(method, "lock");
        assertTrue(method, method.contains("return Files.deleteIfExists(path);"));
        assertTrue(method, method.contains("return false;"));
    }

    private static void assertNamedLockCleanup(final String method, final String lock) {
        assertTrue(method, method.contains("try (final NamedLock " + lock + " = this.namedLock(path)) {"));
        assertTrue(method, method.contains("} finally {\n                    " + lock + ".unlock();\n                }"));
        assertEquals(method, method.indexOf(lock + ".unlock();"), method.lastIndexOf(lock + ".unlock();"));
        assertFalse(method, method.contains(lock + ".close()"));
        assertFalse(method, method.contains("addSuppressed("));
        assertFalse(method, method.contains("catch (final Throwable"));
        assertTrue(method, method.contains("catch (final InterruptedException "));
    }

    /** An explicit close inside the catch's protected range may close twice if it throws. */
    @Test
    public void testExplicitCloseInProtectedRangeIsNotImplicitResourceCleanup() {
        final String method = decompileMethod(ManualClose.class.getName().replace('.', '/'), "static int read(");
        assertFalse(method, method.contains("try ("));
        assertTrue(method, method.contains("resource.close();"));
        assertNotEquals(method, method.indexOf("resource.close();"), method.lastIndexOf("resource.close();"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    @Test
    public void testReturnExpressionAfterExplicitCloseIsNotMovedBeforeClose() {
        final String method = decompileMethod(ManualClose.class.getName().replace('.', '/'), "static int readAfterClose(");
        assertFalse(method, method.contains("try ("));
        assertTrue(method, method.contains("resource.close();"));
        assertTrue(method, method.contains("return input.hashCode();"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    @Test
    public void testReturnWithoutExplicitCloseIsNotImplicitResourceCleanup() {
        final String method = decompileMethod(ManualClose.class.getName().replace('.', '/'), "static int readWithoutClose(");
        assertFalse(method, method.contains("try ("));
        assertTrue(method, method.contains("return 1;"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    @Test
    public void testVoidReturnWithExplicitCloseInsideProtectedRange() {
        final String method = decompileMethod(ManualClose.class.getName().replace('.', '/'), "static void closeAndReturn(");
        assertFalse(method, method.contains("try ("));
        assertTrue(method, method.contains("resource.close();"));
        assertTrue(method, method.contains("return;"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    private static final class ManualClose {
        static Closeable open(final Closeable input) {
            return input;
        }

        static int read(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return 1;
                }
                throw new IOException();
            }
            catch (Throwable t) {
                if (resource != null) {
                    try {
                        resource.close();
                    }
                    catch (Throwable suppressed) {
                        t.addSuppressed(suppressed);
                    }
                }
                throw t;
            }
        }

        static int readAfterClose(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return input.hashCode();
                }
                throw new IOException();
            }
            catch (Throwable t) {
                if (resource != null) {
                    try {
                        resource.close();
                    }
                    catch (Throwable suppressed) {
                        t.addSuppressed(suppressed);
                    }
                }
                throw t;
            }
        }

        static int readWithoutClose(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    return 1;
                }
                throw new IOException();
            }
            catch (Throwable t) {
                if (resource != null) {
                    try {
                        resource.close();
                    }
                    catch (Throwable suppressed) {
                        t.addSuppressed(suppressed);
                    }
                }
                throw t;
            }
        }

        static void closeAndReturn(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return;
                }
                throw new IOException();
            }
            catch (Throwable t) {
                if (resource != null) {
                    try {
                        resource.close();
                    }
                    catch (Throwable suppressed) {
                        t.addSuppressed(suppressed);
                    }
                }
                throw t;
            }
        }
    }

    /** A narrowing cast in a thrown conditional is required even if its condition proves the cast safe. */
    @Test
    public void testCheckedExceptionInConditionalThrowFromMultiCatch() {
        final String method = decompileMethod(LEGACY_MANAGER, "private FileLock fileLock(");
        assertTrue(method, method.contains("catch (final OverlappingFileLockException | IOException e)"));
        assertTrue(method, method.contains("throw (e instanceof IOException) ? ((IOException)e) : new IOException(e);"));
    }
}
