package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.ClasspathTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.JarTypeLoader;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class WikiCases {
    private WikiCases() {}

    /** The behaviour described by the "Decompiler API" page of the Procyon wiki. */
    public static class WikiDecompilerApiTests {
        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        private File classes;
        private File outerFile;

        @Before
        public void compileSample() throws IOException {
            classes = new JavaSamples(folder).compile(
                "Outer",
                "package wiki.api;\n" +
                "public class Outer {\n" +
                "    public static class Inner { public int one() { return 1; } }\n" +
                "}\n" +
                "class Sibling { }\n",
                "-g"
            );
            outerFile = new File(classes, "wiki/api/Outer.class");
        }

        @Test
        public void decompilesATypeOfTheClassPathWithDefaultSettings() {
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile("java/lang/Runnable", output, DecompilerSettings.legacyDefaults());

            assertTrue(output.toString(), output.toString().contains("interface Runnable"));
        }

        @Test
        public void writesToAStream() throws IOException {
            final File target = folder.newFile("Runnable.java");

            try (final OutputStream stream = Files.newOutputStream(target.toPath());
                 final Writer writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8)) {

                Decompiler.decompile("java/lang/Runnable", new PlainTextOutput(writer), DecompilerSettings.legacyDefaults());
            }

            final String written = new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8);

            assertTrue(written, written.contains("void run();"));
        }

        @Test
        public void inputTypeLoaderAcceptsPathsDescriptorsAndDottedNames() {
            final InputTypeLoader loader = new InputTypeLoader();

            assertTrue(loads(loader, outerFile.getAbsolutePath()));
            assertTrue(loads(loader, "java/lang/String"));
            assertTrue(loads(loader, "java.lang.String"));
            assertTrue(loads(loader, "java.util.Map.Entry"));
        }

        @Test
        public void inputTypeLoaderRemembersWhereItFoundAPackage() {
            final InputTypeLoader loader = new InputTypeLoader();

            assertFalse(loads(loader, "wiki/api/Sibling"));
            assertTrue(loads(loader, outerFile.getAbsolutePath()));
            assertTrue(loads(loader, "wiki/api/Sibling"));
            assertTrue(loads(loader, "wiki.api.Outer.Inner"));
        }

        @Test
        public void inputTypeLoaderFailsForAMissingRootedPath() {
            assertFalse(loads(new InputTypeLoader(), new File(classes, "Missing.class").getAbsolutePath()));
        }

        @Test
        public void arrayTypeLoaderLoadsOnlyTheTypeItHolds() throws IOException {
            final ITypeLoader loader = new ArrayTypeLoader(Files.readAllBytes(outerFile.toPath()));

            assertTrue(loads(loader, "wiki/api/Outer"));
            assertFalse(loads(loader, "wiki/api/Sibling"));
        }

        @Test
        public void jarTypeLoaderLoadsFromAJar() throws IOException {
            final File jar = folder.newFile("sample.jar");

            try (final JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
                out.putNextEntry(new JarEntry("wiki/api/Outer.class"));
                out.write(Files.readAllBytes(outerFile.toPath()));
            }

            try (final JarFile file = new JarFile(jar)) {
                final ITypeLoader loader = new JarTypeLoader(file);

                assertTrue(loads(loader, "wiki/api/Outer"));
                assertFalse(loads(loader, "wiki/api/Sibling"));
            }
        }

        @Test
        public void compositeTypeLoaderTriesEachLoader() throws IOException {
            final ITypeLoader loader = new CompositeTypeLoader(
                new ArrayTypeLoader(Files.readAllBytes(outerFile.toPath())),
                new ClasspathTypeLoader()
            );

            assertTrue(loads(loader, "wiki/api/Outer"));
            assertTrue(loads(loader, "java/lang/String"));
            assertFalse(loads(loader, "wiki/api/Sibling"));
        }

        @Test
        public void reportsAClassWhichCannotBeLoaded() {
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile("wiki/api/Missing", output, DecompilerSettings.legacyDefaults());

            assertTrue(output.toString(), output.toString().contains("Failed to load class wiki/api/Missing"));
        }

        private static boolean loads(final ITypeLoader loader, final String name) {
            return loader.tryLoadType(name, new Buffer());
        }
    }

    /**
     * The programs of the "Decompiler Output Comparison" page of the Procyon wiki: each one is
     * compiled, decompiled, recompiled and run, and has to behave like the original.
     */
    @RunWith(Parameterized.class)
    public static class WikiOutputComparisonTests extends DecompilerTest {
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
}
