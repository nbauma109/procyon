package com.strobel.decompiler.matrix;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The defects which are known, listed in {@code /matrix/known-failures.txt}. Each line holds a case,
 * the compilers, the debug options and the check which fails, then {@code #} and the reason. A range
 * such as {@code ecj-8..25} stands for every release between its ends.
 */
final class KnownFailures {
    private static final Pattern RANGE = Pattern.compile("(.*-)(\\d+)\\.\\.(\\d+)");

    static final class Entry {
        final String testCase;
        private final Pattern compilers;
        private final Pattern debug;
        final String check;
        final String reason;

        private Entry(final String line) {
            final int comment = line.indexOf('#');
            final String[] fields = line.substring(0, Math.max(comment, 0)).trim().split("\\s+");

            if (fields.length != 4) {
                throw new IllegalStateException("Expected 'case compilers debug check # reason': " + line);
            }

            testCase = fields[0];
            compilers = globs(fields[1]);
            debug = globs(fields[2]);
            check = fields[3];
            reason = line.substring(comment + 1).trim();
        }

        /** Turns a comma separated list of names, in which {@code *} stands for anything, into a pattern. */
        private static Pattern globs(final String list) {
            final StringBuilder pattern = new StringBuilder();

            for (final String glob : list.split(",")) {
                for (final String name : expand(glob)) {
                    if (pattern.length() > 0) {
                        pattern.append('|');
                    }
                    pattern.append(Pattern.quote(name).replace("*", "\\E.*\\Q"));
                }
            }

            return Pattern.compile(pattern.toString());
        }

        private static List<String> expand(final String glob) {
            final Matcher range = RANGE.matcher(glob);
            final List<String> names = new ArrayList<>();

            if (range.matches()) {
                for (int release = Integer.parseInt(range.group(2)); release <= Integer.parseInt(range.group(3)); release++) {
                    names.add(range.group(1) + release);
                }
            }
            else {
                names.add(glob);
            }

            return names;
        }

        boolean covers(final String name, final String compiler, final String debugOption) {
            return testCase.equals(name) &&
                   compilers.matcher(compiler).matches() &&
                   debug.matcher(debugOption).matches();
        }
    }

    final List<Entry> entries = new ArrayList<>();

    static KnownFailures load(final String resource) {
        final KnownFailures failures = new KnownFailures();

        try (InputStream stream = KnownFailures.class.getResourceAsStream(resource);
             BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {

            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.trim().isEmpty() && !line.startsWith("#")) {
                    failures.entries.add(new Entry(line));
                }
            }
        }
        catch (final IOException e) {
            throw new IllegalStateException("Could not read the known failures", e);
        }

        return failures;
    }

    Entry find(final String testCase, final String compiler, final String debug) {
        for (final Entry entry : entries) {
            if (entry.covers(testCase, compiler, debug)) {
                return entry;
            }
        }

        return null;
    }
}
