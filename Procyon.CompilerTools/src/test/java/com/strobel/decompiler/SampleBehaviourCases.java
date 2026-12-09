package com.strobel.decompiler;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class SampleBehaviourCases {
    private SampleBehaviourCases() {}

    /** A program of intricate control flow has to behave the same once decompiled and recompiled. */
    @RunWith(Parameterized.class)
    public static class ControlFlowSampleTests extends DecompilerTest {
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

    /** A program full of generic types and methods has to behave the same once decompiled and recompiled. */
    public static class GenericSampleTests extends DecompilerTest {
        private static final String NAME = "GenericSamples";

        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        @Test
        public void decompiledProgramBehavesLikeTheOriginal() throws IOException, InterruptedException {
            final JavaSamples java = new JavaSamples(folder);
            final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), "-g");
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

            final File recompiled = java.compile(NAME, output.toString(), "-g");

            assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
        }
    }

    /** A type parameter may hide the name of a supertype, which then has to stay qualified. */
    public static class ShadowedSupertypeTests extends DecompilerTest {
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

    /** Lambdas have to refer to what they capture, whether or not the variables kept their names. */
    @RunWith(Parameterized.class)
    public static class LambdaCaptureTests extends DecompilerTest {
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

    /** Every {@code finally} block of nested {@code try} statements has to run once. */
    @RunWith(Parameterized.class)
    public static class NestedFinallyTests extends DecompilerTest {
        private static final String NAME = "NestedFinallySample";

        @Parameterized.Parameters(name = "{0}")
        public static List<String> debugOptions() {
            return Arrays.asList("-g", "-g:none");
        }

        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        private final String debugOption;

        public NestedFinallyTests(final String debugOption) {
            this.debugOption = debugOption;
        }

        @Test
        public void decompiledProgramRunsEachFinallyBlockOnce() throws IOException, InterruptedException {
            final JavaSamples java = new JavaSamples(folder);
            final File original = java.compile(NAME, java.resource(NAME + ".java.txt"), debugOption);
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(new File(original, NAME + ".class").getCanonicalPath(), output, defaultSettings());

            final File recompiled = java.compile(NAME, output.toString(), debugOption);

            assertEquals(output.toString(), java.run(original, NAME), java.run(recompiled, NAME));
        }
    }

    /** Overloads which cannot take a call anyway have to leave its generic result to be inferred. */
    @RunWith(Parameterized.class)
    public static class OverloadedGenericResultTests extends DecompilerTest {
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

    /** Variables inferred as an intersection of types have to be declared with one which can be written. */
    public static class IntersectionVariableTests extends DecompilerTest {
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

    public static class ConditionalFieldAssignmentTests extends DecompilerTest {
        public static class Fixture {
            public int value;
            public int other;

            public boolean reverseGuard(final boolean guard, final int incoming) {
                if (!guard) {
                    value = incoming;
                    if (value == incoming) {
                        return true;
                    }
                }
                return false;
            }

            public boolean bothBranches(final boolean guard, final int incoming) {
                if (guard) {
                    value = incoming;
                    if (value == incoming) {
                        return true;
                    }
                }
                else {
                    other = incoming;
                    if (other == incoming) {
                        return true;
                    }
                }
                return false;
            }
        }

        @Test
        public void preservesAssignmentsBeforeFieldReads() {
            verifyOutput(
                Fixture.class,
                defaultSettings(),
                "public static class Fixture {\n" +
                "    public int value;\n" +
                "    public int other;\n" +
                "    public boolean reverseGuard(final boolean guard, final int incoming) {\n" +
                "        if (!guard) {\n" +
                "            this.value = incoming;\n" +
                "            if (this.value == incoming) {\n" +
                "                return true;\n" +
                "            }\n" +
                "        }\n" +
                "        return false;\n" +
                "    }\n" +
                "    public boolean bothBranches(final boolean guard, final int incoming) {\n" +
                "        if (guard) {\n" +
                "            this.value = incoming;\n" +
                "            if (this.value == incoming) {\n" +
                "                return true;\n" +
                "            }\n" +
                "        } else {\n" +
                "            this.other = incoming;\n" +
                "            if (this.other == incoming) {\n" +
                "                return true;\n" +
                "            }\n" +
                "        }\n" +
                "        return false;\n" +
                "    }\n" +
                "}\n"
            );
        }
    }
}
