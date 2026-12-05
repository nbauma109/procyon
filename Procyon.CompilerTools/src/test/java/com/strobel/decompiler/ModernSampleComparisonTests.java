package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * The sample programs as a Java 11 compiler builds them: decompiled and recompiled, they have to
 * behave like the program compiled from the original source.
 */
@RunWith(Parameterized.class)
public class ModernSampleComparisonTests {
    @Parameterized.Parameters(name = "{0}")
    public static List<Object[]> samples() {
        final String[] names = {
            "wiki/AnnotationDeclarations", "wiki/AnonymousLocalTypes", "wiki/ArrayCreation",
            "wiki/AssertStatements", "wiki/EnhancedForLoops", "wiki/EnumSwitches",
            "wiki/EnumWithAbstractMethod", "wiki/GenericCompare", "wiki/InnerClassRelations",
            "wiki/LambdasAndMethodReferences", "wiki/LastIndexOf", "wiki/NamedLocalTypes",
            "wiki/StringConcatenation", "wiki/StringSwitches", "LambdaCaptures",
            "OverloadedGenericResults", "ShadowedSupertypes", "ControlFlowSamples",
            "NestedFinallySample", "GenericSamples"
        };
        final List<Object[]> parameters = new ArrayList<>();

        for (final String name : names) {
            parameters.add(new Object[] { name });
        }

        return parameters;
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String source;
    private final String name;

    public ModernSampleComparisonTests(final String source) {
        this.source = source;
        this.name = source.substring(source.lastIndexOf('/') + 1);
    }

    @Test
    public void decompiledSampleBehavesLikeTheOriginal() throws IOException, InterruptedException, URISyntaxException {
        final JavaSamples java = new JavaSamples(folder);
        final URL modern = getClass().getClassLoader().getResource("modern/samples/" + name + '/' + name + ".class");

        assertNotNull(name, modern);

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(modern.toURI()).getCanonicalPath(), output, new DecompilerSettings());

        final File original = java.compile(name, java.resource(source + ".java.txt"), "-g");
        final File recompiled = java.compile(name, output.toString(), "-g");

        assertEquals(output.toString(), java.run(original, name), java.run(recompiled, name));
    }
}
