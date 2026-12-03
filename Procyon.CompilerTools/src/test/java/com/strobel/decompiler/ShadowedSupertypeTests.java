package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.*;

/** A type parameter may hide the name of a supertype, which then has to stay qualified. */
public class ShadowedSupertypeTests extends DecompilerTest {
    private static final String NAME = "ShadowedSupertypes";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void supertypesHiddenByTypeParametersStayQualified() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), "-g");
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(NAME, output.toString(), "-g");

        assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
    }
}
