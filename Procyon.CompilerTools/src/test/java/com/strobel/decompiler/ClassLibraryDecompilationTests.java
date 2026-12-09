package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Decompiles a sample spread over the whole class library, whose classes combine far more constructs
 * than handwritten samples do.
 */
public class ClassLibraryDecompilationTests {
    /** One top-level class in this many is decompiled. */
    private static final int SAMPLING_INTERVAL = 6;

    @Test
    public void everySampledClassCanBeDecompiled() throws IOException {
        final File library = new File(System.getProperty("java.home"), "lib/rt.jar");

        // Later class libraries are not packaged as an archive.
        assumeTrue(library.isFile());

        final List<String> classes = topLevelClasses(library);
        final List<String> failures = new ArrayList<>();

        for (int i = 0; i < classes.size(); i += SAMPLING_INTERVAL) {
            final String failure = decompile(classes.get(i));

            if (failure != null) {
                failures.add(classes.get(i) + ": " + failure);
            }
        }

        assertTrue(failures.size() + " classes could not be decompiled:\n" + String.join("\n", failures),
                   failures.isEmpty());
    }

    private static List<String> topLevelClasses(final File library) throws IOException {
        final List<String> names = new ArrayList<>();

        try (final JarFile jar = new JarFile(library)) {
            for (final Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                final String name = entries.nextElement().getName();

                if (name.startsWith("java/") && name.endsWith(".class") && name.indexOf('$') < 0) {
                    names.add(name.substring(0, name.length() - ".class".length()));
                }
            }
        }

        Collections.sort(names);
        return names;
    }

    private static String decompile(final String internalName) {
        final DecompilerSettings settings = new DecompilerSettings();
        final PlainTextOutput output = new PlainTextOutput();

        settings.setTypeLoader(new InputTypeLoader());

        try {
            Decompiler.decompile(internalName, output, settings);
        }
        catch (final RuntimeException | StackOverflowError | AssertionError e) {
            return e.toString();
        }

        final String text = output.toString();

        if (text.contains("!!! ERROR")) {
            return "the class could not be loaded";
        }

        return text.contains("could not be decompiled") ? "a method could not be decompiled" : null;
    }
}
