package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;

import static org.junit.Assert.assertEquals;

public class HistoricalBytecodeTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void reconstructsLegacyFinallySubroutines() throws IOException {
        final String source = new JavaSamples(folder).resource("historical/jserv-1.0b3/Lock.expected.java.txt");
        final String expected = normalize("package org.apache.java.lang;\n" + source);
        final String java8Expected = expected
            .replace("final long n =", "final long n2 =")
            .replace("= n - System.currentTimeMillis()", "= n2 - System.currentTimeMillis()")
            .replace("timeoutMillis", "n");

        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile("org/apache/java/lang/Lock", output, defaultSettings());

        final String actual = normalize(output.toString());
        if (!java8Expected.equals(actual)) {
            assertEquals(expected, actual);
        }
    }

    private static String normalize(final String source) {
        return WHITESPACE.matcher(source.trim()).replaceAll(" ");
    }
}
