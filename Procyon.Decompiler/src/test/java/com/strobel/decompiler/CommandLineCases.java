package com.strobel.decompiler;

import com.beust.jcommander.JCommander;
import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.decompiler.languages.LineNumberPosition;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class CommandLineCases {
    private CommandLineCases() {}

    /** What a program sets on the options is what the decompiler reads from them afterwards. */
    public static class CommandLineOptionAccessorTests {
        @Test
        public void everyOptionReadsBackWhatWasSet() throws ReflectiveOperationException {
            final List<String> failures = new ArrayList<>();
            int checked = 0;

            for (final Method setter : CommandLineOptions.class.getDeclaredMethods()) {
                final Class<?>[] parameters = setter.getParameterTypes();

                if (!Modifier.isPublic(setter.getModifiers()) || !setter.getName().startsWith("set") ||
                    parameters.length != 1 || parameters[0] == String.class && setter.getName().equals("setCompilerTargetOverride")) {
                    continue;
                }

                final Method getter = getterFor(setter);

                if (getter == null) {
                    failures.add(setter.getName() + " has no getter");
                    continue;
                }

                for (final Object value : valuesOf(parameters[0])) {
                    final CommandLineOptions options = new CommandLineOptions();

                    setter.invoke(options, value);

                    if (!value.equals(getter.invoke(options))) {
                        failures.add(setter.getName() + '(' + value + ')');
                    }

                    checked++;
                }
            }

            assertTrue(String.valueOf(checked), checked > 40);
            assertTrue(failures.toString(), failures.isEmpty());
        }

        @Test
        public void readsTheCompilerTargetByNameOrValue() {
            final CommandLineOptions options = new CommandLineOptions();

            assertNull(options.getCompilerTargetOverride());

            options.setCompilerTargetOverride("1.8");
            assertSame(CompilerTarget.JDK1_8, options.getCompilerTargetOverride());

            options.setCompilerTargetOverride(CompilerTarget.JDK11);
            assertSame(CompilerTarget.JDK11, options.getCompilerTargetOverride());

            options.setCompilerTargetOverride("not a target");
            assertNull(options.getCompilerTargetOverride());

            options.setCompilerTargetOverride((CompilerTarget) null);
            assertNull(options.getCompilerTargetOverride());
        }

        private static Method getterFor(final Method setter) {
            final String property = setter.getName().substring(3);

            for (final String prefix : new String[] { "get", "is" }) {
                try {
                    return CommandLineOptions.class.getMethod(prefix + property);
                }
                catch (final NoSuchMethodException ignored) {
                    // The property uses the other prefix.
                }
            }

            return null;
        }

        private static Object[] valuesOf(final Class<?> type) {
            if (type == boolean.class) {
                return new Object[] { true, false };
            }
            if (type == int.class) {
                return new Object[] { 3, 0 };
            }
            if (type == String.class) {
                return new Object[] { "value" };
            }
            if (type == CompilerTarget.class) {
                return new Object[] { CompilerTarget.JDK1_7 };
            }

            throw new AssertionError(type);
        }
    }

    public static class CommandLineOptionsTest {
        @Test
        public void parsesPositionalInputs() {
            final CommandLineOptions options = new CommandLineOptions();
            JCommander.newBuilder().addObject(options).build()
                      .parse("java.lang.String", "--suppress-banner", "example.jar");

            assertEquals(Arrays.asList("java.lang.String", "example.jar"), options.getInputs());
            assertTrue(options.getSuppressBanner());
        }

        @Test
        public void leavesInputsEmptyWithoutPositionalArguments() {
            final CommandLineOptions options = new CommandLineOptions();
            JCommander.newBuilder().addObject(options).build().parse("--version");

            assertTrue(options.getInputs().isEmpty());
            assertTrue(options.getPrintVersion());
        }
    }

    public static class LineNumberFormatterTests {
        private static final String NEWLINE = System.lineSeparator();

        @Test
        public void preservesSourceWithoutPositions() throws Exception {
            final String source = "first" + NEWLINE + "second" + NEWLINE;
            assertEquals(source, new InMemoryLineNumberFormatter(source, Collections.emptyList(),
                EnumSet.noneOf(LineNumberOption.class)).reformatFile());
        }

        @Test
        public void addsLeadingCommentsWithoutStretching() throws Exception {
            final String result = new InMemoryLineNumberFormatter("first\nsecond\nthird",
                Collections.singletonList(new LineNumberPosition(7, 2, 1)),
                EnumSet.of(LineNumberOption.LEADING_COMMENTS)).reformatFile();
            assertTrue(result.contains("/*7*/second"));
            assertEquals(3, result.split("\\R").length);
        }

        @Test
        public void stretchesSourceToOriginalLineNumber() throws Exception {
            final String result = new InMemoryLineNumberFormatter("first\nsecond",
                Collections.singletonList(new LineNumberPosition(5, 2, 1)),
                EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
            final String[] lines = result.split("\\R");
            assertEquals(5, lines.length);
            assertEquals("second", lines[4]);
        }

        @Test
        public void removesBlankLinesWhenCompressingSource() throws Exception {
            final String result = new InMemoryLineNumberFormatter("first\n\n\nsecond",
                Collections.singletonList(new LineNumberPosition(2, 4, 1)),
                EnumSet.of(LineNumberOption.STRETCHED)).reformatFile();
            assertEquals("first" + NEWLINE + "second" + NEWLINE, result);
        }

        @Test
        public void separatesMultipleOriginalPositionsOnOneLine() throws Exception {
            final String result = new InMemoryLineNumberFormatter("a(); b();",
                Arrays.asList(new LineNumberPosition(1, 1, 1), new LineNumberPosition(2, 1, 6)),
                EnumSet.of(LineNumberOption.LEADING_COMMENTS)).reformatFile();
            assertTrue(result.contains("/*1*/a();"));
            assertTrue(result.contains("/*2*/     b();"));
        }
    }

    /** The command lines of the "Java Decompiler" page of the Procyon wiki. */
    public static class WikiCommandLineTest {
        @Rule
        public final TemporaryFolder folder = new TemporaryFolder();

        private File classFile;

        @Before
        public void compileSample() throws IOException {
            final File source = folder.newFile("Greeter.java");

            Files.write(
                source.toPath(),
                Collections.singletonList("public class Greeter { public String greet() { return \"hello\"; } }"),
                StandardCharsets.UTF_8
            );

            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, source.getPath()));
            classFile = new File(folder.getRoot(), "Greeter.class");
        }

        @Test
        public void showsTheUsageWithoutArguments() throws UnsupportedEncodingException {
            assertPrints("--raw-bytecode");
            assertPrints("--raw-bytecode", "-?");
        }

        @Test
        public void decompilesAClassToTheConsole() throws UnsupportedEncodingException {
            assertPrints("public static int parseInt", "java.lang.Integer");
            assertPrints("return \"hello\";", classFile.getAbsolutePath());
        }

        @Test
        public void printsRawBytecode() throws UnsupportedEncodingException {
            assertPrints("areturn", "-r", classFile.getAbsolutePath());
        }

        @Test
        public void printsTheBytecodeAst() throws UnsupportedEncodingException {
            assertPrints("ldc:String(\"hello\")", "-b", classFile.getAbsolutePath());
            assertPrints("ldc", "-b", "-u", classFile.getAbsolutePath());
        }

        @Test
        public void decompilesAWholeJarToADirectory() throws IOException {
            final File jar = folder.newFile("greeter.jar");

            try (final JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
                out.putNextEntry(new JarEntry("Greeter.class"));
                out.write(Files.readAllBytes(classFile.toPath()));
            }

            final File target = folder.newFolder("out");

            DecompilerDriver.main("-leg", "-jar", jar.getAbsolutePath(), "-o", target.getAbsolutePath());

            final String written = new String(Files.readAllBytes(new File(target, "Greeter.java").toPath()), StandardCharsets.UTF_8);

            assertTrue(written, written.contains("return \"hello\";"));
        }

        private static void assertPrints(final String expected, final String... arguments) throws UnsupportedEncodingException {
            final PrintStream console = System.out;
            final ByteArrayOutputStream printed = new ByteArrayOutputStream();

            try (final PrintStream capture = new PrintStream(printed, true, "UTF-8")) {
                System.setOut(capture);
                DecompilerDriver.main(java.util.stream.Stream.concat(java.util.stream.Stream.of("-leg"), java.util.Arrays.stream(arguments)).toArray(String[]::new));
            }
            finally {
                System.setOut(console);
            }

            final String text = new String(printed.toByteArray(), StandardCharsets.UTF_8);

            assertTrue(text, text.contains(expected));
        }
    }
}
