package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.*;

/** Variables inferred as an intersection of types have to be declared with one which can be written. */
public class IntersectionVariableTests extends DecompilerTest {
    private static final String NAME = "IntersectionSample";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void variablesOfIntersectionTypesCompileWithoutDebugInformation()
        throws IOException, InterruptedException {

        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), "-g:none");
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(NAME, output.toString(), "-g:none");

        assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
    }
}
