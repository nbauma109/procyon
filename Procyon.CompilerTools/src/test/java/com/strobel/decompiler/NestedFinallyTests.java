package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Every {@code finally} block of nested {@code try} statements has to run once. */
@RunWith(Parameterized.class)
public class NestedFinallyTests extends DecompilerTest {
    private static final String NAME = "NestedFinallySample";

    @Parameterized.Parameters(name = "{0}")
    public static List<String> debugOptions() {
        return Arrays.asList("-g", "-g:none");
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String debugOption;

    public NestedFinallyTests(final String debugOption) {
        this.debugOption = debugOption;
    }

    @Test
    public void decompiledProgramRunsEachFinallyBlockOnce() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(NAME, output.toString(), debugOption);

        assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
    }
}
