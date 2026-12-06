package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.ClasspathTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.JarTypeLoader;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import static org.junit.Assert.*;

/** The behaviour described by the "Decompiler API" page of the Procyon wiki. */
public class WikiDecompilerApiTests {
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

        Decompiler.decompile("java/lang/Runnable", output);

        assertTrue(output.toString(), output.toString().contains("interface Runnable"));
    }

    @Test
    public void writesToAStream() throws IOException {
        final File target = folder.newFile("Runnable.java");

        try (final OutputStream stream = Files.newOutputStream(target.toPath());
             final Writer writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8)) {

            Decompiler.decompile("java/lang/Runnable", new PlainTextOutput(writer), DecompilerSettings.javaDefaults());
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

        Decompiler.decompile("wiki/api/Missing", output);

        assertTrue(output.toString(), output.toString().contains("Failed to load class wiki/api/Missing"));
    }

    private static boolean loads(final ITypeLoader loader, final String name) {
        return loader.tryLoadType(name, new Buffer());
    }
}
