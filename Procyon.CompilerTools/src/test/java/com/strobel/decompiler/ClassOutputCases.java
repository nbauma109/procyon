package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.collections.ImmutableList;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.languages.Language;
import com.strobel.decompiler.languages.Languages;
import com.strobel.reflection.Type;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized.Parameters;
import org.junit.runners.Parameterized;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ClassOutputCases {
    private ClassOutputCases() {}

    /**
     * Every language has to render classes of the class library, which exercise far more constructs than
     * handwritten samples, and colouring the output must not change its text.
     */
    @RunWith(Parameterized.class)
    public static class JdkClassOutputTests {
        private static final Pattern ESCAPE_SEQUENCE = Pattern.compile("\u001b\\[[0-9;]*m");

        private static final String[] CLASSES = {
            "java/lang/String", "java/lang/Integer", "java/lang/Character", "java/lang/Class", "java/lang/Thread",
            "java/lang/Math", "java/lang/Enum", "java/lang/ProcessBuilder", "java/util/ArrayList",
            "java/util/HashMap", "java/util/TreeMap", "java/util/Arrays", "java/util/Collections",
            "java/util/Formatter", "java/util/Scanner", "java/util/PriorityQueue", "java/util/EnumMap",
            "java/util/concurrent/ConcurrentHashMap", "java/util/concurrent/ThreadPoolExecutor",
            "java/util/concurrent/TimeUnit", "java/util/regex/Pattern", "java/util/stream/Collectors",
            "java/io/ObjectInputStream", "java/math/BigInteger", "java/net/URI", "java/text/DecimalFormat",
            "java/nio/charset/CharsetDecoder", "java/time/format/DateTimeFormatterBuilder",
            "java/lang/Deprecated", "java/lang/annotation/RetentionPolicy", "java/lang/Comparable"
        };

        @Parameterized.Parameters(name = "{0}")
        public static List<Object[]> classes() {
            final List<Object[]> parameters = new ArrayList<>();

            for (final String name : CLASSES) {
                parameters.add(new Object[] { name });
            }

            return parameters;
        }

        private final String internalName;

        public JdkClassOutputTests(final String internalName) {
            this.internalName = internalName;
        }

        @Test
        public void rendersJavaSource() {
            final String text = assertSameText(Languages.java(), DecompilerSettings.legacyDefaults());
            final DecompilerSettings verbose = DecompilerSettings.legacyDefaults();

            verbose.setForceExplicitImports(true);
            verbose.setForceExplicitTypeArguments(true);
            verbose.setForceFullyQualifiedReferences(true);
            verbose.setRetainRedundantCasts(true);
            verbose.setShowSyntheticMembers(true);
            verbose.setFlattenSwitchBlocks(true);
            verbose.setShowDebugLineNumbers(true);
            verbose.setIncludeLineNumbersInBytecode(true);
            verbose.setSimplifyMemberReferences(true);
            verbose.setMergeVariables(true);

            final String simpleName = internalName.substring(internalName.lastIndexOf('/') + 1);

            assertTrue(text, text.contains(simpleName));
            assertTrue(assertSameText(Languages.java(), verbose).contains(simpleName));
        }

        @Test
        public void rendersBytecode() {
            final DecompilerSettings settings = DecompilerSettings.legacyDefaults();

            settings.setIncludeLineNumbersInBytecode(true);

            assertTrue(assertSameText(Languages.bytecode(), settings).contains(internalName.replace('/', '.')));
        }

        @Test
        public void rendersTheOptimizedSyntaxTree() {
            assertSameText(Languages.bytecodeAst(), DecompilerSettings.legacyDefaults());
        }

        private String assertSameText(final Language language, final DecompilerSettings settings) {
            final String plain = render(language, settings, new PlainTextOutput());
            final String coloured = render(language, settings, new AnsiTextOutput());

            assertFalse(plain, plain.contains("could not be decompiled"));
            assertFalse(plain, plain.contains("!!! ERROR"));
            // A syntax tree which fails to build is rendered as a stack trace.
            assertFalse(plain, plain.contains("at com.strobel."));
            assertEquals(plain, ESCAPE_SEQUENCE.matcher(coloured).replaceAll(""));
            return plain;
        }

        private String render(final Language language, final DecompilerSettings settings, final ITextOutput output) {
            settings.setLanguage(language);
            settings.setTypeLoader(new InputTypeLoader());
            Decompiler.decompile(internalName, output, settings);
            return output.toString();
        }
    }

    /**
     * Decompiles a sample spread over the whole class library, whose classes combine far more constructs
     * than handwritten samples do.
     */
    public static class ClassLibraryDecompilationTests {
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
            final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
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

    /**
     * Decompiles the compiled classes of the other modules, which exercise most of the language constructs which
     * the compiler emits, and expects each class back as a well-formed declaration with every method decompiled.
     */
    @RunWith(Parameterized.class)
    public static class OwnClassesDecompilationTests extends DecompilerTest {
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
}
