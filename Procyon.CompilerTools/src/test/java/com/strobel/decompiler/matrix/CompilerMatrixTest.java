package com.strobel.decompiler.matrix;

import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.DecompilerEngine;
import com.strobel.decompiler.TestEngine;
import com.strobel.decompiler.PlainTextOutput;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Compiles each {@linkplain MatrixCase case} with each {@linkplain MatrixCompiler compiler}, with and
 * without debug information, decompiles the class, compiles the result with the same compiler and
 * checks that it behaves as the original does.
 *
 * <p>Run it with the {@code compilerMatrixTest} task. A new failure fails the build, and so does a
 * {@linkplain KnownFailures known failure} which passes.</p>
 */
@RunWith(Parameterized.class)
public class CompilerMatrixTest {
    private static final String[] DEBUG_OPTIONS = { "-g", "-g:none" };
    private static final long TIME_LIMIT_SECONDS = 30;
    private static final DecompilerEngine ENGINE = DecompilerEngine.valueOf(System.getProperty("compilerMatrix.engine", TestEngine.selected().name()));
    private static final String FAILURE_FILE = ENGINE == DecompilerEngine.MODERN ?
        "modern-known-failures.txt" : "known-failures.txt";
    private static final KnownFailures KNOWN_FAILURES = KnownFailures.load("/matrix/" + FAILURE_FILE);

    /** A check which failed, named as in the list of known failures. */
    private static final class CheckFailure extends Exception {
        private static final long serialVersionUID = 1L;

        final String check;

        CheckFailure(final String check, final String message) {
            super(message);
            this.check = check;
        }
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final MatrixCase testCase;
    private final MatrixCompiler compiler;
    private final String debug;

    public CompilerMatrixTest(final MatrixCase testCase,
                              final MatrixCompiler compiler,
                              final String debug) {
        this.testCase = testCase;
        this.compiler = compiler;
        this.debug = debug;
    }

    @Parameterized.Parameters(name = "{0} {1} {2}")
    public static List<Object[]> combinations() {
        final List<Object[]> combinations = new ArrayList<>();
        // A regular expression which the names of the combinations to run contain, for local runs.
        final Pattern filter = Pattern.compile(System.getProperty("compilerMatrix.filter", ""));

        final List<MatrixCase> cases = ENGINE == DecompilerEngine.MODERN &&
            !Boolean.parseBoolean(System.getProperty("compilerMatrix.includeUnpromoted", "true")) ? MatrixCase.modernEnabled() : MatrixCase.all();
        for (final MatrixCase testCase : cases) {
            for (final MatrixCompiler compiler : MatrixCompiler.all()) {
                if (compiler.release >= testCase.release) {
                    for (final String debug : DEBUG_OPTIONS) {
                        final String name = testCase.name + " " + compiler.id() + " " + debug;

                        if (filter.matcher(name).find()) {
                            combinations.add(new Object[] { testCase, compiler, debug });
                        }
                    }
                }
            }
        }

        return combinations;
    }

    /** Catches the entries of the list which cover nothing, and so would never be noticed. */
    @BeforeClass
    public static void knownFailuresCoverCombinations() {
        for (final KnownFailures.Entry entry : KNOWN_FAILURES.entries) {
            assertTrue(FAILURE_FILE + " covers no combination: " + entry.testCase + " " + entry.check,
                       coversCombination(entry));
        }
    }

    private static boolean coversCombination(final KnownFailures.Entry entry) {
        for (final MatrixCase testCase : MatrixCase.all()) {
            for (final MatrixCompiler compiler : MatrixCompiler.all()) {
                for (final String debug : DEBUG_OPTIONS) {
                    if (compiler.release >= testCase.release && entry.covers(testCase.name, compiler.id(), debug)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    @Test
    public void roundTrips() throws Exception {
        final String unavailable = compiler.unavailability();

        if (unavailable != null) {
            keepOutcome("skipped", "");
            Assume.assumeTrue(compiler.id() + " skipped: " + unavailable, false);
        }

        final KnownFailures.Entry known = KNOWN_FAILURES.find(testCase.name, compiler.id(), debug);

        try {
            check();
        }
        catch (final CheckFailure failure) {
            if (known == null || !known.check.equals(failure.check)) {
                keepOutcome("fail", failure.check);
                fail("New failure; " + FAILURE_FILE + " line: " + name() + " " + failure.check + "\n" +
                     failure.getMessage());
            }

            keepOutcome("known", failure.check);
            Assume.assumeTrue("Known failure (" + known.check + "): " + known.reason, false);
        }

        keepOutcome("pass", "");

        if (known != null) {
            fail("Passes now, so remove it from " + FAILURE_FILE + ": " + known.testCase + " " + known.check +
                 " # " + known.reason);
        }
    }

    private String name() {
        return testCase.name + " " + compiler.id() + " " + debug;
    }

    /** Keeps what happened, for the report which compares a pull request with its base branch. */
    private void keepOutcome(final String outcome, final String check) throws IOException {
        final String results = System.getProperty("compilerMatrix.results");

        if (results != null) {
            final String line = name() + "\t" + outcome + "\t" + check + "\n";

            Files.write(new File(results).toPath(), line.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    private void check() throws Exception {
        final File original = compile("original", testCase.source, null);
        final Object expected = within("original", () -> run(original));
        final String decompiled = within("decompile", () -> decompile(original));
        final File recompiled = compile("recompiled", decompiled, "compile");
        final Object actual;

        try {
            actual = within("behaviour", () -> run(recompiled));
        }
        catch (final InvocationTargetException | LinkageError e) {
            final Throwable cause = e instanceof InvocationTargetException ? e.getCause() : e;

            throw new CheckFailure("behaviour", "The recompiled class threw " + cause + "\n" + decompiled);
        }

        if (!expected.equals(actual)) {
            throw new CheckFailure("behaviour", "Expected <" + expected + "> but was <" + actual + ">\n" + decompiled);
        }

        // Without debug information the names of the original source are lost.
        if (testCase.pretty && "-g".equals(debug)) {
            checkPretty(decompiled);
        }
    }

    private void checkPretty(final String decompiled) throws CheckFailure {
        final String expected = MatrixCase.normalize(testCase.source);
        final String actual = MatrixCase.normalize(decompiled);

        if (!expected.equals(actual)) {
            try {
                assertEquals("The decompiled source differs from the original", expected, actual);
            }
            catch (final AssertionError e) {
                throw new CheckFailure("pretty", e.getMessage());
            }
        }
    }

    private File compile(final String name, final String source, final String check) throws Exception {
        final File sources = folder.newFolder(name + "-java");
        final File classes = folder.newFolder(name);
        final File file = new File(sources, testCase.name + ".java");

        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final String errors = compiler.compile(file, classes, debug);

        if (errors != null) {
            // Without a check, the source which fails is one of the matrix, and no known failure.
            if (check == null) {
                fail("The source of the case does not compile: " + errors);
            }
            throw new CheckFailure(check, errors + source);
        }

        return classes;
    }

    private String decompile(final File classes) throws CheckFailure {
        final PlainTextOutput output = new PlainTextOutput();

        final DecompilerSettings settings = TestEngine.settings();
        settings.setEngine(ENGINE);

        try {
            Decompiler.decompile(new File(classes, testCase.name + ".class").getAbsolutePath(),
                                 output,
                                 settings);
        }
        catch (final RuntimeException | StackOverflowError e) {
            throw new CheckFailure("decompile", e.toString());
        }

        return output.toString();
    }

    /** Fails the check, rather than the whole matrix hanging, if the action does not end. */
    private static <T> T within(final String check, final Callable<T> action) throws Exception {
        final FutureTask<T> task = new FutureTask<>(action);
        final Thread thread = new Thread(task, "compiler-matrix-" + check);

        thread.setDaemon(true);
        thread.start();

        try {
            return task.get(TIME_LIMIT_SECONDS, TimeUnit.SECONDS);
        }
        catch (final TimeoutException e) {
            thread.interrupt();
            throw new CheckFailure(check, "Did not finish within " + TIME_LIMIT_SECONDS + " seconds");
        }
        catch (final ExecutionException e) {
            if (e.getCause() instanceof Error) {
                throw (Error) e.getCause();
            }
            throw (Exception) e.getCause();
        }
    }

    private Object run(final File classes) throws IOException, ReflectiveOperationException {
        try (URLClassLoader loader = new URLClassLoader(new URL[] { classes.toURI().toURL() }, null)) {
            return loader.loadClass(testCase.name).getMethod("run").invoke(null);
        }
    }
}
