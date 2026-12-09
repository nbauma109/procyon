package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;

import static org.junit.Assert.*;

/** Decompiles class files which only compilers newer than the one running the tests produce. */
public class ModernBytecodeTests {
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
        final String source = decompile("modern/java11/" + RESOURCES + ".class", new DecompilerSettings());
        final File recompiled = java.compile(RESOURCES, source, "-g");

        assertEquals(source, EXPECTED, java.run(recompiled, RESOURCES).trim());
    }

    @Test
    public void concatenationsWithoutRecipesBehaveAsBefore() throws Exception {
        final JavaSamples java = new JavaSamples(folder);
        final String source = decompile("modern/concat/PlainConcat.class", new DecompilerSettings());
        final File recompiled = java.compile("PlainConcat", source, "-g");

        assertEquals(source, "a1b|23|null", java.run(recompiled, "PlainConcat").trim());
    }

    @Test
    public void concatenatedCharactersKeepTheirTypeOfTheCallSite() throws Exception {
        final JavaSamples java = new JavaSamples(folder);
        final String source = decompile("modern/concat/CharConcat.class", new DecompilerSettings());
        final File recompiled = java.compile("CharConcat", source, "-g");

        // A character passed as an int is a number, and an int passed as a char is a letter.
        assertEquals(source, "65|B|C67", java.run(recompiled, "CharConcat").trim());
    }

    @Test
    public void aParameterNamedLikeAFieldOfTheEnclosingClassDoesNotCaptureIt() throws Exception {
        // In Collide$1$1 a parameter is named "value", like the field of the anonymous class around it
        // which the method reads (the class file was patched to give it that name).
        final JavaSamples java = new JavaSamples(folder);
        final String source = decompile("shadow/Collide.class", new DecompilerSettings());
        final File recompiled = java.compile("Collide", source, "-g");

        assertEquals(source, "8", java.run(recompiled, "Collide").trim());
    }

    @Test
    public void java17ConstructsCanBeDecompiled() throws URISyntaxException, IOException {
        for (final String name : new String[] {
            "Java17Features", "Java17Features$Point", "Java17Features$Shape", "Java17Features$Square",
            "Java17Features$Color", "Java17Features$Greeter"
        }) {
            final DecompilerSettings settings = new DecompilerSettings();
            final String source = decompile("modern/java17/" + name + ".class", settings);

            assertFalse(source, source.contains("could not be decompiled"));
        }

        final String source = decompile("modern/java17/Java17Features.class", new DecompilerSettings());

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
