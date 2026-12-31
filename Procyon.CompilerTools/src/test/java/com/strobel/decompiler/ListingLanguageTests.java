package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.languages.BytecodeOutputOptions;
import com.strobel.decompiler.languages.Language;
import com.strobel.decompiler.languages.Languages;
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

/** The listing languages have to render whatever the class library contains. */
public class ListingLanguageTests {
    /** One top-level class in this many is listed. */
    private static final int SAMPLING_INTERVAL = 40;

    @Test
    public void listsTheBytecodeOfSampledClasses() throws IOException {
        assertListed(Languages.bytecode(), BytecodeOutputOptions.createVerbose());
        assertListed(Languages.bytecode(), BytecodeOutputOptions.createDefault());
    }

    @Test
    public void listsTheSyntaxTreesOfSampledClasses() throws IOException {
        assertListed(Languages.bytecodeAstUnoptimized(), null);
        assertListed(Languages.bytecodeAst(), null);
    }

    /** Inferring the type arguments of {@code collect} meets bindings which cannot be reconciled. */
    @Test
    public void toleratesTypeArgumentsWhichCannotBeReconciled() {
        for (final Language language : new Language[] { Languages.java(), Languages.bytecodeAst() }) {
            assertNull(list("java/util/stream/ReferencePipeline", language, null));
        }
    }

    @Test
    public void listsTheSyntaxTreeBeforeEveryOptimizationStep() {
        final List<String> failures = new ArrayList<>();

        for (final Language language : Languages.debug()) {
            for (final String name : new String[] { "java/util/Optional", "java/util/BitSet" }) {
                final String failure = list(name, language, null);

                if (failure != null) {
                    failures.add(language.getName() + ", " + name + ": " + failure);
                }
            }
        }

        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private static void assertListed(final Language language, final BytecodeOutputOptions options) throws IOException {
        final File library = new File(System.getProperty("java.home"), "lib/rt.jar");

        // Later class libraries are not packaged as an archive.
        assumeTrue(library.isFile());

        final List<String> classes = topLevelClasses(library);
        final List<String> failures = new ArrayList<>();

        for (int i = 0; i < classes.size(); i += SAMPLING_INTERVAL) {
            final String failure = list(classes.get(i), language, options);

            if (failure != null) {
                failures.add(classes.get(i) + ": " + failure);
            }
        }

        assertTrue(failures.size() + " classes could not be listed:\n" + String.join("\n", failures),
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

    /** Returns what is wrong with the listing of a class, or null if it names every method without errors. */
    private static String list(final String internalName, final Language language, final BytecodeOutputOptions options) {
        final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
        final PlainTextOutput output = new PlainTextOutput();

        settings.setTypeLoader(new InputTypeLoader());
        settings.setLanguage(language);

        if (options != null) {
            settings.setBytecodeOutputOptions(options);
        }

        try {
            Decompiler.decompile(internalName, output, settings);
        }
        catch (final RuntimeException | StackOverflowError | AssertionError e) {
            return e.toString();
        }

        final String listing = output.toString();
        final int trace = listing.indexOf("at com.strobel.");

        if (trace >= 0) {
            return listing.substring(Math.max(0, trace - 600), Math.min(listing.length(), trace + 200));
        }

        final TypeReference reference = new MetadataSystem(new InputTypeLoader()).lookupType(internalName);
        final TypeDefinition type = reference.resolve();

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            // Constructors and initializers are named differently by each language.
            if (!method.isSynthetic() && !method.getName().startsWith("<") && !listing.contains(method.getName())) {
                return method.getName() + " is missing";
            }
        }

        return null;
    }
}
