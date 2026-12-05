package com.strobel.decompiler;

import org.junit.Ignore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.*;

/** Defects which the differential tests found and which are not fixed yet. */
public class OpenDefectTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    @Ignore("The finally block is repeated before a return of the catch clause, so it runs twice.")
    public void finallyRunsOnceAroundNestedFinally() throws IOException, InterruptedException {
        assertBehavesLikeTheOriginal("NestedFinallySample");
    }

    @Test
    @Ignore("A local variable merged from two loops takes the name of a later lambda parameter.")
    public void lambdaParametersDoNotRepeatLocalNames() throws IOException, InterruptedException {
        assertBehavesLikeTheOriginal("LambdaNameSample");
    }

    private void assertBehavesLikeTheOriginal(final String name) throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(name, java.resource(name + ".java.txt"), "-g");
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, name + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(name, output.toString(), "-g");

        assertEquals(output.toString(), java.run(original, name), java.run(recompiled, name));
    }
}
