package com.strobel.decompiler;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ModernBytecodeCases {
    private ModernBytecodeCases() {}

    /** Decompiles class files which only compilers newer than the one running the tests produce. */
    public static class ModernBytecodeTests {
        private static final String RESOURCES = "Java11Resources";

        private static final String EXPECTED =
            "open a;read a;close a;open b;open c;read bread c;close c;close b;line one;open d;read d;close d;finally;" +
            "open d;read d;close d;caught body suppressed 1;finally;nothing;open e;open f0;read f0;close f0;open f1;" +
            "close f1;open f2;read f2;close f2;close e;opened 1;opened 2;2;n=7 c=x l=1099511627776 o=null d=3.5.";

        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        @Test
        public void resourcesOfJava11ClassesBehaveAsBefore() throws Exception {
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("modern/java11/" + RESOURCES + ".class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile(RESOURCES, source, "-g");

            assertEquals(source, EXPECTED, java.run(recompiled, RESOURCES).trim());
        }

        @Test
        public void concatenationsWithoutRecipesBehaveAsBefore() throws Exception {
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("modern/concat/PlainConcat.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("PlainConcat", source, "-g");

            assertEquals(source, "a1b|23|null", java.run(recompiled, "PlainConcat").trim());
        }

        @Test
        public void concatenatedCharactersKeepTheirTypeOfTheCallSite() throws Exception {
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("modern/concat/CharConcat.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("CharConcat", source, "-g");

            // A character passed as an int is a number, and an int passed as a char is a letter.
            assertEquals(source, "65|B|C67", java.run(recompiled, "CharConcat").trim());
        }

        @Test
        public void concatenatedConstantsAndNarrowTypesKeepTheirTypeOfTheCallSite() throws Exception {
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("modern/concat/MixedConcat.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("MixedConcat", source, "-g");

            assertEquals(
                source,
                "aA23true6641.52.5otx21.52.5nullAz65B66667AtrueytrueqB66B\n12ctrue34Cfalse",
                java.run(recompiled, "MixedConcat").trim().replace("\r\n", "\n")
            );
        }

        @Test
        public void charactersKeepTheirTypeOfTheCallSiteInRecipes() throws Exception {
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("modern/concat/RecipeConcat.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("RecipeConcat", source, "-g");

            assertEquals(source, "65|B|C67", java.run(recompiled, "RecipeConcat").trim());
        }

        @Test
        public void variablesAndLambdaParametersNamedLikeAFieldAreRenamed() throws Exception {
            // In Collide2$1$1 a local variable, a lambda parameter, a parameter and a local variable together, and
            // a parameter beside a taken replacement name, and a catch parameter are all named "value", like the field of the class around
            // it (the class file was patched to give them that name: see the sources next to it).
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("shadow/Collide2.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("Collide2", source, "-g");

            assertEquals(source, "9,9,16,16,8", java.run(recompiled, "Collide2").trim());
        }

        @Test
        public void aParameterNamedLikeAFieldOfTheEnclosingClassDoesNotCaptureIt() throws Exception {
            // In Collide$1$1 a parameter is named "value", like the field of the anonymous class around it
            // which the method reads (the class file was patched to give it that name).
            final JavaSamples java = new JavaSamples(folder);
            final String source = decompile("shadow/Collide.class", DecompilerSettings.legacyDefaults());
            final File recompiled = java.compile("Collide", source, "-g");

            assertEquals(source, "8", java.run(recompiled, "Collide").trim());
        }

        @Test
        public void java17ConstructsCanBeDecompiled() throws URISyntaxException, IOException {
            for (final String name : new String[] {
                "Java17Features", "Java17Features$Point", "Java17Features$Shape", "Java17Features$Square",
                "Java17Features$Color", "Java17Features$Greeter"
            }) {
                final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
                final String source = decompile("modern/java17/" + name + ".class", settings);

                assertFalse(source, source.contains("could not be decompiled"));
            }

            final String source = decompile("modern/java17/Java17Features.class", DecompilerSettings.legacyDefaults());

            assertTrue(source, source.contains("record Point(int x, int y)"));
            assertTrue(source, source.contains("enum Color"));
            assertTrue(source, source.contains("sealed interface Shape"));
            assertTrue(source, source.contains("\"uno\""));
        }

        private static String decompile(final String resource, final DecompilerSettings settings)
            throws URISyntaxException, IOException {

            final URL url = ModernBytecodeTests.class.getClassLoader().getResource(resource);

            assertNotNull(resource, url);

            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(url.toURI()).getCanonicalPath(), output, settings);
            return output.toString();
        }
    }

    /**
     * The sample programs as a Java 11 compiler builds them: decompiled and recompiled, they have to
     * behave like the program compiled from the original source.
     */
    @RunWith(Parameterized.class)
    public static class ModernSampleComparisonTests {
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

            Decompiler.decompile(new File(modern.toURI()).getCanonicalPath(), output, DecompilerSettings.legacyDefaults());

            final File original = java.compile(name, java.resource(source + ".java.txt"), "-g");
            final File recompiled = java.compile(name, output.toString(), "-g");

            assertEquals(output.toString(), java.run(original, name), java.run(recompiled, name));
        }
    }

    public static class HistoricalBytecodeTests extends DecompilerTest {
        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        @Test
        public void reconstructsLegacyFinallySubroutines() throws IOException {
            final String source = new JavaSamples(folder).resource("historical/jserv-1.0b3/Lock.expected.java.txt");
            final String expected = normalize("package org.apache.java.lang;\n" + source);
            final String java8Expected = expected
                .replace("final long n =", "final long n2 =")
                .replace("= n - System.currentTimeMillis()", "= n2 - System.currentTimeMillis()")
                .replace("timeoutMillis", "n");

            final PlainTextOutput output = new PlainTextOutput();
            Decompiler.decompile("org/apache/java/lang/Lock", output, defaultSettings());

            final String actual = normalize(output.toString());
            if (!java8Expected.equals(actual)) {
                assertEquals(expected, actual);
            }
        }

        private static String normalize(final String source) {
            return WHITESPACE.matcher(source.trim()).replaceAll(" ");
        }
    }
}
