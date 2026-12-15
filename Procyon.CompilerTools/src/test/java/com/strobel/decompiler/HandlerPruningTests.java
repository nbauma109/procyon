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


    private static String decompileManualClose(final String signature) {
        return decompileMethod(ManualClose.class.getName().replace('.', '/'), signature);
    }

    /** Several returns, each directly preceded by its own guarded close, are not merged into one resource block. */
    @Test
    public void testReturnsOfLocalsKeepSuppressionSemantics() {
        final String method = decompileManualClose("static int returnsLocalOrNull(");
        assertTrue(method, method.contains("return local;"));
        assertTrue(method, method.contains("return 0;"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    @Test
    public void testLoopControlFlowInsideResourceBody() {
        final String method = decompileManualClose("static int breaksOut(");
        assertTrue(method, method.contains("try (final Closeable resource = open(input))"));
        assertFalse(method, method.contains("resource.close()"));
    }

    @Test
    public void testLambdaInsideResourceBody() {
        final String method = decompileManualClose("static Runnable capturesInLambda(");
        assertTrue(method, method.contains("try (final Closeable resource = open(input))"));
        assertTrue(method, method.contains("() -> System.out.println(input)"));
        assertFalse(method, method.contains("resource.close()"));
    }

    @Test
    public void testReturnedNullAfterManualClose() {
        final String method = decompileManualClose("static Object returnsNull(");
        assertTrue(method, method.contains("return null;"));
        assertTrue(method, method.contains(".addSuppressed("));
    }

    /** Cleanup that cannot be proven equivalent to try-with-resources stays explicit, with its suppression handler. */
    @Test
    public void testUnprovableManualCleanupStaysExplicit() {
        for (final String signature : new String[] {
            "static int fallsThrough(",
            "static int returnsInsideFinally(",
            "static int withFinally(",
            "static int loopControlBeforeReturn(",
            "static int lambdaBeforeReturn(",
            "static int returnInsideNestedFinally(",
            "static int returnAfterOtherStatement(",
            "static void onlyThrows(",
            "static int returnInsideFinallyInIf("
        }) {
            final String method = decompileManualClose(signature);
            assertFalse(method, method.contains("try ("));
            assertTrue(method, method.contains(".addSuppressed("));
        }
    }

    @Test
    public void testReturnedParameterAndArgumentAfterManualClose() {
        for (final String signature : new String[] {"static boolean returnsParameter(", "static Closeable returnsArgument("}) {
            final String method = decompileManualClose(signature);
            assertTrue(method, method.contains(".close()") || method.contains("try ("));
        }
    }

    @Test
    public void testNestedManualResourcesKeepSuppressionSemantics() {
        final String method = decompileManualClose("static void twoResources(");
        assertTrue(method, method.contains("second.close();"));
        assertTrue(method, method.contains("first.close();"));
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

        static int returnsLocalOrNull(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                final int local = input.hashCode();
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return local;
                }
                if (local > 0) {
                    if (resource != null) {
                        resource.close();
                    }
                    return 0;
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

        static int fallsThrough(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return 1;
                }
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
            return 2;
        }

        static int breaksOut(final Closeable input, final int count) throws IOException {
            final Closeable resource = open(input);
            try {
                for (int i = 0; i < count; i++) {
                    if (i == 3) {
                        break;
                    }
                    if (i == 5) {
                        continue;
                    }
                }
                if (resource != null) {
                    resource.close();
                }
                return 1;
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

        static Runnable capturesInLambda(final Closeable input) throws IOException {
            final Closeable resource = open(input);
            try {
                final Runnable r = () -> System.out.println(input);
                if (resource != null) {
                    resource.close();
                }
                return r;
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

        static int returnsInsideFinally(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                try {
                    if (success) {
                        throw new IOException();
                    }
                }
                finally {
                    if (resource != null) {
                        resource.close();
                    }
                    return 1;
                }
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

        static void twoResources(final Closeable input, final boolean success) throws IOException {
            final Closeable first = open(input);
            try {
                final Closeable second = open(first);
                try {
                    if (success) {
                        if (second != null) {
                            second.close();
                        }
                        if (first != null) {
                            first.close();
                        }
                        return;
                    }
                    throw new IOException();
                }
                catch (Throwable t) {
                    if (second != null) {
                        try {
                            second.close();
                        }
                        catch (Throwable suppressed) {
                            t.addSuppressed(suppressed);
                        }
                    }
                    throw t;
                }
            }
            catch (Throwable t) {
                if (first != null) {
                    try {
                        first.close();
                    }
                    catch (Throwable suppressed) {
                        t.addSuppressed(suppressed);
                    }
                }
                throw t;
            }
        }

        static int withFinally(final Closeable input, final boolean success) throws IOException {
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
            finally {
                input.hashCode();
            }
        }

        static int loopControlBeforeReturn(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                for (int i = 0; i < input.hashCode(); i++) {
                    if (i == 3) {
                        break;
                    }
                    if (i == 5) {
                        continue;
                    }
                }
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

        static int lambdaBeforeReturn(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                final Runnable r = () -> System.out.println(input);
                r.run();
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

        static int returnInsideNestedFinally(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {

                try {
                    if (success) {
                        if (resource != null) {
                            resource.close();
                        }
                        return 1;
                    }
                }
                finally {
                    input.hashCode();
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

        static Object returnsNull(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {

                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return null;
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

        static int returnAfterOtherStatement(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    input.hashCode();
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

        static boolean returnsParameter(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return success;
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

        static Closeable returnsArgument(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    if (resource != null) {
                        resource.close();
                    }
                    return input;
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

        static void onlyThrows(final Closeable input) throws IOException {
            final Closeable resource = open(input);
            try {
                input.hashCode();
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

        static int returnInsideFinallyInIf(final Closeable input, final boolean success) throws IOException {
            final Closeable resource = open(input);
            try {
                if (success) {
                    try {
                        input.hashCode();
                    }
                    finally {
                        if (resource != null) {
                            resource.close();
                        }
                        return 1;
                    }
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


    private static final class FinallyCopies {
        static int sink;

        static int incrementsLocal(final boolean first, final boolean second) {
            int count = 0;
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                sink++;
                return 3;
            }
            finally {
                count++;
                sink += count;
            }
        }

        static int branchesInFinally(final boolean first, final boolean second) {
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                sink++;
                return 3;
            }
            finally {
                if (sink > 5) {
                    sink = 0;
                }
            }
        }

        static int lambdaInFinally(final boolean first, final boolean second) {
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                sink++;
                return 3;
            }
            finally {
                final Runnable r = () -> sink++;
                r.run();
            }
        }

        static int localsInFinally(final boolean first, final boolean second) {
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                sink++;
                return 3;
            }
            finally {
                final int local = sink;
                sink = local + 1;
            }
        }

        static int localsAndBranchInFinally(final boolean first, final boolean second) {
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                return 3;
            }
            finally {
                final int local = sink;
                if (local > 2) {
                    sink = local - 1;
                }
            }
        }

        static int plainFinally(final boolean first, final boolean second) {
            try {
                if (first) {
                    return 1;
                }
                if (second) {
                    return 2;
                }
                sink++;
                return 3;
            }
            finally {
                sink += 2;
            }
        }
    }

    /** Finally code copied before each early return is folded back into one finally block. */
    @Test
    public void testFinallyCopiesBeforeEarlyReturnsAreRemoved() {
        final String[][] cases = {
            {"static int incrementsLocal(", "++count;"},
            {"static int branchesInFinally(", "if (FinallyCopies.sink > 5)"},
            {"static int lambdaInFinally(", "final Runnable r = () -> ++FinallyCopies.sink;"},
            {"static int plainFinally(", "FinallyCopies.sink += 2;"},
            {"static int localsInFinally(", "final int local = FinallyCopies.sink;"},
            {"static int localsAndBranchInFinally(", "final int local = FinallyCopies.sink;"}
        };

        for (final String[] c : cases) {
            final String method = decompileMethod(FinallyCopies.class.getName().replace('.', '/'), c[0]);
            assertTrue(method, method.contains("} finally {"));
            assertEquals(method, method.indexOf(c[1]), method.lastIndexOf(c[1]));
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
