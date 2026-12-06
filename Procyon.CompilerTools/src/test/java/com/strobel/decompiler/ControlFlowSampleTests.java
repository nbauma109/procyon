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

/** A program of intricate control flow has to behave the same once decompiled and recompiled. */
@RunWith(Parameterized.class)
public class ControlFlowSampleTests extends DecompilerTest {
    private static final String NAME = "ControlFlowSamples";

    @Parameterized.Parameters(name = "{0}")
    public static List<String> debugOptions() {
        return Arrays.asList("-g", "-g:none");
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String debugOption;

    public ControlFlowSampleTests(final String debugOption) {
        this.debugOption = debugOption;
    }

    @Test
    public void decompiledProgramBehavesLikeTheOriginal() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), debugOption);

        for (final boolean mergeVariables : new boolean[] { false, true }) {
            final DecompilerSettings settings = defaultSettings();

            settings.setMergeVariables(mergeVariables);
            settings.setFlattenSwitchBlocks(mergeVariables);
            settings.setSimplifyMemberReferences(mergeVariables);

            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, settings);

            final File recompiled = java.compile(NAME, output.toString(), debugOption);

            assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
        }
    }
}
