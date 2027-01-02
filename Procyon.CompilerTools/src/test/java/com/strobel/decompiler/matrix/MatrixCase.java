package com.strobel.decompiler.matrix;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A source file of {@code /matrix/correctness} or {@code /matrix/pretty}. It declares a public class
 * of the same name, whose {@code public static String run()} reports what the class does. A
 * {@code // release: N} comment names the oldest release which the source can be compiled for.
 *
 * <p>The decompiled source of a "pretty" case has to match the original one as well.</p>
 */
final class MatrixCase {
    private static final String SUFFIX = ".java.txt";
    private static final Pattern RELEASE = Pattern.compile("(?m)^// release: (\\d+)$");

    final String name;
    final String source;
    final int release;
    final boolean pretty;

    private MatrixCase(final File file, final boolean pretty) throws IOException {
        this.name = file.getName().substring(0, file.getName().length() - SUFFIX.length());
        this.source = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        this.pretty = pretty;

        final Matcher matcher = RELEASE.matcher(source);

        this.release = matcher.find() ? Integer.parseInt(matcher.group(1)) : MatrixCompiler.OLDEST_RELEASE;
    }

    @Override
    public String toString() {
        return name;
    }

    static List<MatrixCase> all() {
        final List<MatrixCase> cases = new ArrayList<>();

        addCases(cases, "correctness", false);
        addCases(cases, "pretty", true);

        return cases;
    }

    /** The modern suite grows through an explicit allowlist, not a legacy failure baseline. */
    static List<MatrixCase> modernEnabled() {
        final List<MatrixCase> all = all();
        final java.util.Set<String> names = new java.util.LinkedHashSet<>();
        try (java.io.InputStream input = MatrixCase.class.getResourceAsStream("/matrix/modern-enabled.txt")) {
            if (input == null) throw new IllegalStateException("Missing modern-enabled.txt");
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(input, StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    final String name = line.trim();
                    if (!name.isEmpty() && !name.startsWith("#")) names.add(name);
                }
            }
        }
        catch (final IOException e) {
            throw new IllegalStateException("Could not read modern-enabled.txt", e);
        }
        final List<MatrixCase> enabled = new ArrayList<>();
        for (final MatrixCase testCase : all)
            if (names.remove(testCase.name)) enabled.add(testCase);
        if (!names.isEmpty() || enabled.isEmpty())
            throw new IllegalStateException("Unknown or empty modern matrix allowlist: " + names);
        return enabled;
    }

    private static void addCases(final List<MatrixCase> cases, final String directory, final boolean pretty) {
        final URL url = MatrixCase.class.getResource("/matrix/" + directory);

        if (url == null) {
            throw new IllegalStateException("No cases: /matrix/" + directory);
        }

        try {
            final File[] files = new File(url.toURI()).listFiles((parent, name) -> name.endsWith(SUFFIX));

            if (files == null || files.length == 0) {
                throw new IllegalStateException("No cases: " + url);
            }

            Arrays.sort(files);

            for (final File file : files) {
                cases.add(new MatrixCase(file, pretty));
            }
        }
        catch (final IOException | URISyntaxException e) {
            throw new IllegalStateException("Could not read the cases: " + url, e);
        }
    }

    /**
     * Drops what a decompiler cannot or need not reproduce: comments, imports, {@code final}
     * modifiers and layout. The result has one statement, or one brace, on each line.
     */
    static String normalize(final String code) {
        final StringBuilder joined = new StringBuilder();

        for (final String line : code.split("\\R")) {
            final String text = line.trim();

            if (!text.startsWith("//") && !text.startsWith("import ")) {
                joined.append(text).append(' ');
            }
        }

        return joined.toString()
                     .replaceAll("\\bfinal ", "")
                     .replaceAll("\\s+", " ")
                     .replaceAll(" ?([{};]) ?", "$1\n");
    }
}
