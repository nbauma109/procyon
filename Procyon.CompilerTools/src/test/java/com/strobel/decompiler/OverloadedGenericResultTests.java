package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Overloads which cannot take a call anyway have to leave its generic result to be inferred. */
@RunWith(Parameterized.class)
public class OverloadedGenericResultTests extends DecompilerTest {
    private static final String NAME = "OverloadedGenericResults";
    private static final String HIDDEN = "HiddenOverloads";

    @Parameterized.Parameters(name = "{0}")
    public static List<String> debugOptions() {
        return Arrays.asList("-g", "-g:none");
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String debugOption;

    public OverloadedGenericResultTests(final String debugOption) {
        this.debugOption = debugOption;
    }

    @Test
    public void genericResultsKeepTheirTargetType() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(NAME, output.toString(), debugOption);

        assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
    }

    @Test
    public void inaccessibleOverloadsDoNotCallForACast() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(HIDDEN, java.resource(HIDDEN + ".java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, HIDDEN + ".class").getCanonicalPath(), output, defaultSettings());

        // Only the calling class is recompiled, against the class declaring the overloads.
        final File recompiled = java.compile(HIDDEN, output.toString(), debugOption, original);

        Files.copy(
            new File(original, HIDDEN + "Base.class").toPath(),
            new File(recompiled, HIDDEN + "Base.class").toPath()
        );

        assertEquals(output.toString(), java.run(original, HIDDEN), java.run(recompiled, HIDDEN));
    }
}
