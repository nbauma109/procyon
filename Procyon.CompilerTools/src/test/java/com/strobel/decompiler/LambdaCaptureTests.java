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

/** Lambdas have to refer to what they capture, whether or not the variables kept their names. */
@RunWith(Parameterized.class)
public class LambdaCaptureTests extends DecompilerTest {
    @Parameterized.Parameters(name = "{0}")
    public static List<String> debugOptions() {
        return Arrays.asList("-g", "-g:none");
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String debugOption;

    public LambdaCaptureTests(final String debugOption) {
        this.debugOption = debugOption;
    }

    @Test
    public void decompiledLambdasUseTheCapturedVariables() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile("LambdaCaptures", java.resource("LambdaCaptures.java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, "LambdaCaptures.class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile("LambdaCaptures", output.toString(), debugOption);

        assertEquals(output.toString(), java.run(original, "LambdaCaptures"), java.run(recompiled, "LambdaCaptures"));
    }
}
