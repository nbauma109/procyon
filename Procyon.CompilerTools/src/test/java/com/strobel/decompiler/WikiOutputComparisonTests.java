package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * The programs of the "Decompiler Output Comparison" page of the Procyon wiki: each one is
 * compiled, decompiled, recompiled and run, and has to behave like the original.
 */
@RunWith(Parameterized.class)
public class WikiOutputComparisonTests extends DecompilerTest {
    @Parameterized.Parameters(name = "{0} {1}")
    public static List<Object[]> samples() {
        final String[] names = {
            "LambdasAndMethodReferences",
            "AnnotationDeclarations",
            "LastIndexOf",
            "GenericCompare",
            "AssertStatements",
            "EnumSwitches",
            "StringSwitches",
            "AnonymousLocalTypes",
            "NamedLocalTypes",
            "EnhancedForLoops",
            "StringConcatenation",
            "ArrayCreation",
            "InnerClassRelations",
            "EnumWithAbstractMethod"
        };
        final List<Object[]> parameters = new ArrayList<>();

        for (final String name : names) {
            parameters.add(new Object[] { name, "-g" });
            parameters.add(new Object[] { name, "-g:none" });
        }

        return parameters;
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String name;
    private final String debugOption;

    public WikiOutputComparisonTests(final String name, final String debugOption) {
        this.name = name;
        this.debugOption = debugOption;
    }

    @Test
    public void decompiledSampleBehavesLikeTheOriginal() throws IOException, InterruptedException {
        final JavaSamples java = new JavaSamples(folder);
        final File original = java.compile(name, java.resource("wiki/" + name + ".java.txt"), debugOption);
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(original, name + ".class").getCanonicalPath(), output, defaultSettings());

        final File recompiled = java.compile(name, output.toString(), debugOption);
        final String expected = java.run(original, name);

        assertFalse(expected.isEmpty());
        assertEquals(output.toString(), expected, java.run(recompiled, name));
    }
}
