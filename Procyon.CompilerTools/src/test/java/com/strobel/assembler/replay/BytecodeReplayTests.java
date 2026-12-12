package com.strobel.assembler.replay;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OperandType;
import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.JarTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class BytecodeReplayTests {
    /** One class in this many is replayed from an archive. */
    private static final int SAMPLING_INTERVAL = 4;
    private static final String MISSING_DEPENDENCY = "missing dependency";
    private static final int RUNTIME_LIMIT = 4000;
    /** Replayed classes are never unloaded, so fewer methods are taken from each configured archive. */
    private static final int CONFIGURED_LIMIT = 500;

    private static final Class<?>[] STANDARD_LIBRARY_TYPES = {
        Integer.class, Long.class, Short.class, Byte.class, Character.class,
        Float.class, Double.class, Math.class
    };

    @Test
    public void regeneratesStandardLibraryMethods() throws ReflectiveOperationException {
        final MetadataSystem metadata = new MetadataSystem();
        final ReplayReport report = new ReplayReport();
        for (final Class<?> owner : STANDARD_LIBRARY_TYPES) {
            replayClass(metadata.lookupType(owner.getName().replace('.', '/')).resolve(), owner, report);
        }
        report.print("Standard library");
        report.assertNoFailure();
        assertTrue("Expected at least 40 regenerated methods: " + report.count, report.count >= 40);
    }

    @Test
    public void regeneratesRuntimeArchiveMethods() throws IOException, ReflectiveOperationException {
        final File runtimeArchive = new File(System.getProperty("java.home"), "lib/rt.jar");
        assumeTrue("This Java runtime does not use a runtime archive", runtimeArchive.isFile());
        final ReplayReport report = replayArchive(runtimeArchive, RUNTIME_LIMIT);
        assertTrue("Expected at least 500 verified runtime methods: " + report.count, report.count >= 500);
    }

    @Test
    public void regeneratesConfiguredArchiveMethods() throws IOException, ReflectiveOperationException {
        final String archives = System.getenv("PROCYON_REPLAY_JARS");
        assumeTrue("No additional replay archives configured", archives != null && !archives.trim().isEmpty());
        final String[] paths = archives.split(Pattern.quote(File.pathSeparator));
        // A list made of separators only names nothing, and must not pass for a replay.
        assertTrue("No archive path in " + archives, paths.length > 0);
        for (final String archive : paths) {
            final ReplayReport report = replayArchive(new File(archive), CONFIGURED_LIMIT);
            assertTrue("No eligible methods in " + archive, report.count > 0);
        }
    }

    private static ReplayReport replayArchive(final File archive, final int limit)
        throws IOException, ReflectiveOperationException {

        try (final JarFile jar = new JarFile(archive)) {
            final ReplayReport report = new ReplayReport();
            final JarTypeLoader loader = new JarTypeLoader(jar);
            final Enumeration<JarEntry> entries = jar.entries();
            // The sample is taken among the classes: other entries of an archive must not use up its turns.
            int index = 0;
            while (entries.hasMoreElements() && report.count < limit) {
                final String entry = entries.nextElement().getName();
                final boolean isClass = entry.endsWith(".class") && !entry.startsWith("META-INF/") &&
                                        !entry.equals("module-info.class");
                if (isClass && index++ % SAMPLING_INTERVAL == 0) {
                    replayArchiveClass(loader, entry, report);
                }
            }
            report.print(archive.getName());
            report.assertNoFailure();
            return report;
        }
    }

    private static void replayArchiveClass(final JarTypeLoader loader, final String entry,
                                           final ReplayReport report) throws ReflectiveOperationException {
        // A name of one letter, such as I, must not be read as a primitive.
        final TypeDefinition type = new ClassOnlyMetadataSystem(loader).lookupClass(entry.substring(0, entry.length() - 6));
        replayClass(type, null, report);
    }

    private static void replayClass(final TypeDefinition owner, final Class<?> runtimeOwner,
                                    final ReplayReport report) throws ReflectiveOperationException {
        for (final MethodDefinition source : owner.getDeclaredMethods()) {
            final String reason;
            try {
                reason = BytecodeReplay.unsupportedReason(source);
            }
            catch (final LinkageError | TypeNotPresentException e) {
                report.skip(MISSING_DEPENDENCY);
                continue;
            }
            catch (final StackOverflowError e) {
                final StackTraceElement[] trace = e.getStackTrace();
                report.failures.add(source.getFullName() + ' ' + source.getErasedSignature() + ": overflow in " +
                                    trace[0] + " " + trace[trace.length / 2]);
                continue;
            }
            if (reason != null) {
                report.skip(reason);
                continue;
            }
            if (runtimeOwner != null && !source.isPublic()) {
                report.skip("not public");
                continue;
            }
            try {
                final Method generated = BytecodeReplay.regenerate(source);
                report.count++;
                // A method making calls may be replaced by an intrinsic of the virtual machine.
                if (runtimeOwner != null && source.isStatic() && takesAndReturnsPrimitives(generated) &&
                    !makesCalls(source)) {

                    final Method original = runtimeOwner.getMethod(source.getName(), generated.getParameterTypes());
                    compareResults(original, generated, report);
                }
            }
            catch (final RuntimeException | LinkageError | AssertionError | NoSuchMethodException | StackOverflowError e) {
                if (isMissingClass(e)) {
                    report.skip(MISSING_DEPENDENCY);
                }
                else {
                    report.failures.add(source.getFullName() + ' ' + source.getErasedSignature() + ": " + describe(e));
                }
            }
        }
    }

    /** An archive may refer to classes of libraries which it does not come with. */
    private static boolean isMissingClass(final Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof NoClassDefFoundError || cause instanceof ClassNotFoundException ||
                cause instanceof TypeNotPresentException) {

                return true;
            }
        }
        return false;
    }

    private static boolean makesCalls(final MethodDefinition method) {
        for (final Instruction instruction : method.getBody().getInstructions()) {
            if (instruction.getOpCode().getOperandType() == OperandType.MethodReference) {
                return true;
            }
        }
        return false;
    }

    private static String describe(final Throwable failure) {
        final StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            final String message = String.valueOf(cause);
            text.append(message, 0, Math.min(message.length(), 300)).append(" / ");
        }
        return text.toString();
    }

    private static boolean takesAndReturnsPrimitives(final Method method) {
        for (final Class<?> parameter : method.getParameterTypes()) {
            if (!parameter.isPrimitive()) {
                return false;
            }
        }
        return method.getReturnType().isPrimitive() && method.getReturnType() != void.class;
    }

    private static void compareResults(final Method original, final Method generated, final ReplayReport report)
        throws ReflectiveOperationException {
        final long[] samples = {0, 1, -1, 127, -128, Integer.MIN_VALUE, Integer.MAX_VALUE, 0x123456789ABCDEFL};
        for (int sample = 0; sample < samples.length; sample++) {
            final Class<?>[] parameters = original.getParameterTypes();
            final Object[] arguments = new Object[parameters.length];
            for (int i = 0; i < arguments.length; i++) {
                arguments[i] = argument(parameters[i], samples[(sample + i * 3) % samples.length]);
            }
            assertEquals(original + " " + Arrays.toString(arguments),
                         invoke(original, arguments), invoke(generated, arguments));
            report.comparisons++;
        }
    }

    private static Object invoke(final Method method, final Object[] arguments) throws ReflectiveOperationException {
        try {
            return method.invoke(null, arguments);
        }
        catch (final InvocationTargetException e) {
            return e.getCause().getClass();
        }
    }

    private static Object argument(final Class<?> type, final long value) {
        if (type == boolean.class) {
            return (value & 1) != 0;
        }
        if (type == byte.class) {
            return (byte) value;
        }
        if (type == short.class) {
            return (short) value;
        }
        if (type == char.class) {
            return (char) value;
        }
        if (type == int.class) {
            return (int) value;
        }
        if (type == long.class) {
            return value;
        }
        if (type == float.class) {
            return (float) value;
        }
        return (double) value;
    }

    private static final class ClassOnlyMetadataSystem extends MetadataSystem {
        private ClassOnlyMetadataSystem(final ITypeLoader loader) {
            super(loader);
        }

        private TypeDefinition lookupClass(final String internalName) {
            return resolveType(internalName, false);
        }
    }

    private static final class ReplayReport {
        private int count;
        private int comparisons;
        private final List<String> failures = new ArrayList<>();
        private final Map<String, Integer> unsupported = new TreeMap<>();

        private void assertNoFailure() {
            assertTrue(failures.size() + " methods could not be replayed:\n" +
                       String.join("\n", failures.subList(0, Math.min(25, failures.size()))), failures.isEmpty());
        }

        private void skip(final String reason) {
            unsupported.merge(reason, 1, Integer::sum);
        }

        private void print(final String corpus) {
            System.out.println(corpus + ": " + count + " verified methods, " + comparisons + " behavioral comparisons");
            System.out.println("Unsupported methods by reason: " + unsupported);
        }
    }
}
