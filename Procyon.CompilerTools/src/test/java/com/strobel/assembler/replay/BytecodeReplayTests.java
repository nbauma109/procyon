package com.strobel.assembler.replay;

import com.strobel.assembler.metadata.JarTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class BytecodeReplayTests {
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
        assertTrue("Expected at least 40 regenerated methods: " + report.count, report.count >= 40);
    }

    @Test
    public void regeneratesRuntimeArchiveMethods() throws IOException, ReflectiveOperationException {
        final File runtimeArchive = new File(System.getProperty("java.home"), "lib/rt.jar");
        assumeTrue("This Java runtime does not use a runtime archive", runtimeArchive.isFile());
        final ReplayReport report = replayArchive(runtimeArchive);
        assertTrue("Expected at least 500 verified runtime methods: " + report.count, report.count >= 500);
    }

    @Test
    public void regeneratesConfiguredArchiveMethods() throws IOException, ReflectiveOperationException {
        final String archives = System.getenv("PROCYON_REPLAY_JARS");
        assumeTrue("No additional replay archives configured", archives != null && !archives.trim().isEmpty());
        for (final String archive : archives.split(Pattern.quote(File.pathSeparator))) {
            final ReplayReport report = replayArchive(new File(archive));
            assertTrue("No eligible methods in " + archive, report.count > 0);
        }
    }

    private static ReplayReport replayArchive(final File archive) throws IOException, ReflectiveOperationException {
        try (final JarFile jar = new JarFile(archive)) {
            final ReplayReport report = new ReplayReport();
            final JarTypeLoader loader = new JarTypeLoader(jar);
            final Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                final String entry = entries.nextElement().getName();
                if (entry.endsWith(".class") && !entry.startsWith("META-INF/") && !entry.equals("module-info.class")) {
                    replayArchiveClass(loader, entry, report);
                }
            }
            report.print(archive.getName());
            return report;
        }
    }

    private static void replayArchiveClass(final JarTypeLoader loader, final String entry,
                                           final ReplayReport report) throws ReflectiveOperationException {
        final MetadataSystem metadata = new MetadataSystem(loader);
        final TypeDefinition type = metadata.lookupType(entry.substring(0, entry.length() - 6)).resolve();
        replayClass(type, null, report);
    }

    private static void replayClass(final TypeDefinition owner, final Class<?> runtimeOwner,
                                    final ReplayReport report) throws ReflectiveOperationException {
        for (final MethodDefinition source : owner.getDeclaredMethods()) {
            final String reason = BytecodeReplay.unsupportedReason(source);
            if (reason != null) {
                report.skip(reason);
                continue;
            }
            if (runtimeOwner != null && !source.isPublic()) {
                report.skip("not public");
                continue;
            }
            final Method generated = BytecodeReplay.regenerate(source);
            report.count++;
            if (runtimeOwner != null) {
                final Method original = runtimeOwner.getMethod(source.getName(), generated.getParameterTypes());
                compareResults(original, generated, report);
            }
        }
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

    private static final class ReplayReport {
        private int count;
        private int comparisons;
        private final Map<String, Integer> unsupported = new TreeMap<>();

        private void skip(final String reason) {
            unsupported.merge(reason, 1, Integer::sum);
        }

        private void print(final String corpus) {
            System.out.println(corpus + ": " + count + " verified methods, " + comparisons + " behavioral comparisons");
            System.out.println("Unsupported methods by reason: " + unsupported);
        }
    }
}
