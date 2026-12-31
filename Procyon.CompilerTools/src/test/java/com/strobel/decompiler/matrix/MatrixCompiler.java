package com.strobel.decompiler.matrix;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A compiler and the Java release which it targets. Three families are covered: the compiler of the
 * running JDK with {@code --release}, the compilers of other installed JDKs, whose code generation
 * differs from release to release, and the Eclipse compiler.
 */
final class MatrixCompiler {
    static final int OLDEST_RELEASE = 8;
    static final int NEWEST_RELEASE = 25;

    /** The releases whose own compiler is used when a JDK of that release is installed. */
    private static final int[] NATIVE_RELEASES = { 8, 11, 17, 21 };

    private enum Family { JAVAC, JDK, ECJ }

    private final Family family;
    final int release;

    private MatrixCompiler(final Family family, final int release) {
        this.family = family;
        this.release = release;
    }

    static List<MatrixCompiler> all() {
        final List<MatrixCompiler> compilers = new ArrayList<>();

        for (int release = OLDEST_RELEASE; release <= NEWEST_RELEASE; release++) {
            compilers.add(new MatrixCompiler(Family.JAVAC, release));
        }

        for (final int release : NATIVE_RELEASES) {
            compilers.add(new MatrixCompiler(Family.JDK, release));
        }

        for (int release = OLDEST_RELEASE; release <= NEWEST_RELEASE; release++) {
            compilers.add(new MatrixCompiler(Family.ECJ, release));
        }

        return compilers;
    }

    @Override
    public String toString() {
        return id();
    }

    String id() {
        switch (family) {
            case JAVAC:
                return "javac-release-" + release;
            case JDK:
                return "javac-jdk-" + release;
            default:
                return "ecj-" + release;
        }
    }

    static int runtimeRelease() {
        final String version = System.getProperty("java.specification.version");

        return Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
    }

    /** Returns why this compiler cannot be used here, or {@code null} if it can. */
    String unavailability() {
        if (release > runtimeRelease()) {
            return "classes of release " + release + " cannot be run by this Java " + runtimeRelease() +
                   "; set -PcompilerMatrixJava to a newer JDK";
        }

        switch (family) {
            case JAVAC:
                if (ToolProvider.getSystemJavaCompiler() == null) {
                    return "the running Java installation has no compiler";
                }
                return runtimeRelease() < 9 ? "javac --release needs a JDK 9 or later" : null;

            case JDK:
                return javacOfJdk() == null
                       ? "no JDK " + release + " found; set JAVA_HOME_" + release + "_X64 to its directory"
                       : null;

            default:
                return ecjUnavailability();
        }
    }

    private static String ecjUnavailability() {
        final String jar = System.getProperty("compilerMatrix.ecj");

        if (jar == null || !new File(jar).isFile()) {
            return "the ECJ archive is not set in the system property compilerMatrix.ecj";
        }

        return runtimeRelease() < 17 ? "ECJ needs a Java 17 or later runtime" : null;
    }

    private File javacOfJdk() {
        for (final String suffix : new String[] { "_X64", "_arm64", "" }) {
            final String home = System.getenv("JAVA_HOME_" + release + suffix);

            if (home != null) {
                final File javac = new File(new File(home, "bin"), "javac");

                if (javac.canExecute()) {
                    return javac;
                }
            }
        }

        return null;
    }

    /** Compiles the source file into the directory, and returns the diagnostics if that failed. */
    String compile(final File source, final File classes, final String debug) throws IOException, InterruptedException {
        final List<String> arguments = new ArrayList<>(Arrays.asList(
            debug, "-nowarn", "-encoding", "UTF-8", "-d", classes.getPath()
        ));

        if (family != Family.JDK) {
            arguments.add("--release");
            arguments.add(Integer.toString(release));
        }

        if (family == Family.JAVAC) {
            // Targeting an old release is what is tested, so it is no reason for a warning.
            arguments.add("-Xlint:-options");
        }

        if (family == Family.ECJ) {
            arguments.add("-proc:none");
        }

        arguments.add(source.getPath());

        switch (family) {
            case JAVAC:
                return compileInProcess(arguments);
            case JDK:
                return compileInChildProcess(arguments, classes);
            default:
                return Ecj.compile(arguments);
        }
    }

    private static String compileInProcess(final List<String> arguments) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        final int status = compiler.run(null, output, output, arguments.toArray(new String[0]));

        return status == 0 ? null : output.toString("UTF-8");
    }

    private String compileInChildProcess(final List<String> arguments, final File classes)
        throws IOException, InterruptedException {

        final List<String> command = new ArrayList<>();

        command.add(javacOfJdk().getPath());
        command.add("-J-Xmx256m");
        command.addAll(arguments);

        final File log = new File(classes.getParentFile(), classes.getName() + ".log");
        final Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start();

        if (!process.waitFor(2, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            return "the compiler did not finish in time";
        }

        return process.exitValue() == 0
               ? null
               : new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * The Eclipse compiler is loaded from its own archive, so that nothing else depends on it. Its
     * implementation of {@code javax.tools} exits the virtual machine, so its batch compiler is called.
     */
    private static final class Ecj {
        private static final Method COMPILE = load();

        private static Method load() {
            try {
                // Never closed: the compiler loads more of its classes for as long as it is used.
                final URLClassLoader loader = new URLClassLoader(
                    new URL[] { new File(System.getProperty("compilerMatrix.ecj")).toURI().toURL() }
                );
                final Class<?> progress = loader.loadClass("org.eclipse.jdt.core.compiler.CompilationProgress");

                return loader.loadClass("org.eclipse.jdt.core.compiler.batch.BatchCompiler")
                             .getMethod("compile", String[].class, PrintWriter.class, PrintWriter.class, progress);
            }
            catch (final IOException | ReflectiveOperationException e) {
                throw new IllegalStateException("Could not load ECJ", e);
            }
        }

        static String compile(final List<String> arguments) {
            final StringWriter output = new StringWriter();

            try (PrintWriter writer = new PrintWriter(output)) {
                final Object succeeded = COMPILE.invoke(
                    null, arguments.toArray(new String[0]), writer, writer, null
                );

                return Boolean.TRUE.equals(succeeded) ? null : output.toString();
            }
            catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Could not run ECJ", e);
            }
        }
    }
}
