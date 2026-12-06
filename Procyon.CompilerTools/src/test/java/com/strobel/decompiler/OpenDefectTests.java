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
    @Ignore("A local variable merged from two loops takes the name of a later lambda parameter.")
    public void lambdaParametersDoNotRepeatLocalNames() throws IOException, InterruptedException {
        assertBehavesLikeTheOriginal("LambdaNameSample", "-g");
    }

    @Test
    @Ignore("A variable of an inner class of a parameterized class loses the type arguments.")
    public void innerClassesKeepTheTypeArgumentsOfTheirOwner() throws IOException, InterruptedException {
        assertBehavesLikeTheOriginal("GenericInnerSample", "-g");
    }

    @Test
    @Ignore("Without debug information, casts name type variables which are not in scope.")
    public void typeVariablesOfCalleesAreNotNamed() throws IOException, InterruptedException {
        assertBehavesLikeTheOriginal("GenericSamples", "-g:none");
    }

    private void assertBehavesLikeTheOriginal(final String name, final String debugOption)
        throws IOException, InterruptedException {

        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(name, java.resource(name + ".java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, name + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(name, output.toString(), debugOption);

        assertEquals(output.toString(), java.run(original, name), java.run(recompiled, name));
    }
}
