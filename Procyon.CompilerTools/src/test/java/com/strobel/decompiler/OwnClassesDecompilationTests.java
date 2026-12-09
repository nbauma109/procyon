package com.strobel.decompiler;

import com.strobel.collections.ImmutableList;
import com.strobel.core.StringUtilities;
import com.strobel.reflection.Type;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * Decompiles the compiled classes of the other modules, which exercise most of the language constructs which
 * the compiler emits, and expects each class back as a well-formed declaration with every method decompiled.
 */
@RunWith(Parameterized.class)
public class OwnClassesDecompilationTests extends DecompilerTest {
    private final Class<?> anchor;
    private final String packagePath;

    public OwnClassesDecompilationTests(final String packagePath, final Class<?> anchor) {
        this.packagePath = packagePath;
        this.anchor = anchor;
    }

    @Parameters(name = "{0}")
    public static Collection<Object[]> packages() {
        return Arrays.asList(
            new Object[][]{
                {"com/strobel/collections", ImmutableList.class},
                {"com/strobel/collections/concurrent", ImmutableList.class},
                {"com/strobel/core", StringUtilities.class},
                {"com/strobel/io", StringUtilities.class},
                {"com/strobel/componentmodel", StringUtilities.class},
                {"com/strobel/compilerservices", StringUtilities.class},
                {"com/strobel/util", Type.class},
                {"com/strobel/reflection", Type.class},
                {"com/strobel/reflection/emit", Type.class},
                {"com/strobel/assembler/metadata", Decompiler.class},
                {"com/strobel/assembler/ir", Decompiler.class},
                {"com/strobel/assembler/flowanalysis", Decompiler.class},
                {"com/strobel/decompiler/patterns", Decompiler.class}
            }
        );
    }

    private static List<String> classesIn(final Class<?> anchor, final String packagePath) throws Exception {
        final Path location = Paths.get(anchor.getProtectionDomain().getCodeSource().getLocation().toURI());
        final List<String> names = new ArrayList<>();

        if (Files.isDirectory(location)) {
            try (Stream<Path> files = Files.walk(location.resolve(packagePath))) {
                for (final Path file : files.collect(Collectors.toList())) {
                    names.add(location.relativize(file).toString().replace(File.separatorChar, '/'));
                }
            }
        }
        else {
            try (JarFile jar = new JarFile(location.toFile())) {
                for (final JarEntry entry : Collections.list(jar.entries())) {
                    names.add(entry.getName());
                }
            }
        }

        final List<String> classes = new ArrayList<>();

        for (final String name : names) {
            final String simpleName = name.substring(name.lastIndexOf('/') + 1);

            if (name.startsWith(packagePath + "/") &&
                name.endsWith(".class") &&
                simpleName.indexOf('$') < 0 &&
                !simpleName.equals("package-info.class")) {

                classes.add(name.substring(0, name.length() - ".class".length()));
            }
        }

        Collections.sort(classes);
        return classes;
    }

    private static List<String> decompileAll(final List<String> classes) {
        final List<String> problems = new ArrayList<>();

        for (final String internalName : classes) {
            final String name = internalName.substring(internalName.lastIndexOf('/') + 1);

            try {
                final PlainTextOutput output = new PlainTextOutput();

                Decompiler.decompile(internalName, output, defaultSettings());

                final String text = output.toString();

                if (text.contains("Failed to load class")) {
                    problems.add(internalName + ": the class could not be loaded");
                }

                if (!text.contains(name)) {
                    problems.add(internalName + ": the declaration is missing");
                }

                if (text.contains("This method could not be decompiled")) {
                    problems.add(internalName + ": a method could not be decompiled");
                }
            }
            catch (final Throwable t) {
                problems.add(internalName + ": " + t);
            }
        }

        return problems;
    }

    @Test
    public void decompilesEveryClassOfThePackage() throws Exception {
        final List<String> classes = classesIn(anchor, packagePath);

        assertFalse(classes.isEmpty());
        assertEquals(new ArrayList<String>(), decompileAll(classes));
    }
}
