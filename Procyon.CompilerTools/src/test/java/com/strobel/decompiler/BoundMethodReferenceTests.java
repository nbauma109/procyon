package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.*;

public class BoundMethodReferenceTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void decompilesBoundReferencesPassedToAnOverload() throws IOException {
        final File source = folder.newFile("Iter.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.function.Consumer;",
                "import java.util.function.IntConsumer;",
                "public interface Iter {",
                "    void each(IntConsumer c);",
                "    default void each(Consumer<? super Integer> a) {",
                "        if (a instanceof IntConsumer) {",
                "            each((IntConsumer) a);",
                "        }",
                "        else {",
                "            java.util.Objects.requireNonNull(a);",
                "            each((IntConsumer) a::accept);",
                "        }",
                "    }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Iter.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertTrue(text, text.contains("::accept"));
        assertRecompiles("Iter", text);
    }

    @Test
    public void keepsTheCastWhichSelectsAnOverloadOfAGenericResult() throws IOException {
        final File source = folder.newFile("Example.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.function.Supplier;",
                "public class Example {",
                "    static Object value() { return \"x\"; }",
                "    static <T> T make(Supplier<T> supplier) { return supplier.get(); }",
                "    static String pick(String text) { return \"S\" + text; }",
                "    static String pick(Integer number) { return \"I\" + number; }",
                "    public static String run() { return pick((String) make(Example::value)); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("example");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Example.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertFalse(text, text.contains(".<String>make"));
        assertRecompiles("Example", text);
    }

    @Test
    public void keepsTheCastWhichSelectsAnOverloadOfAGenericLambdaResult() throws IOException {
        final File source = folder.newFile("Lambdas.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.function.Supplier;",
                "public class Lambdas {",
                "    static Object value() { return \"x\"; }",
                "    static <T> T make(Supplier<T> supplier) { return supplier.get(); }",
                "    static String pick(String text) { return \"S\" + text; }",
                "    static String pick(Integer number) { return \"I\" + number; }",
                "    public static String run() { return pick((String) make(() -> value())); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("lambdas");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Lambdas.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Lambdas", text);
    }

    @Test
    public void keepsTheCastWhichSelectsAnOverloadOfAMultiStatementLambdaResult() throws IOException {
        final File source = folder.newFile("Blocks.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.function.Supplier;",
                "public class Blocks {",
                "    static int calls;",
                "    static Object value() { return \"x\"; }",
                "    static void sideEffect() { calls++; }",
                "    static <T> T make(Supplier<T> supplier) { return supplier.get(); }",
                "    static String pick(String text) { return \"S\" + text; }",
                "    static String pick(Integer number) { return \"I\" + number; }",
                "    public static String run() { return pick((String) make(() -> { sideEffect(); return value(); })); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("blocks");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Blocks.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Blocks", text);
    }

    @Test
    public void castsAMethodReferenceBetweenInterfacesWhichInheritTheirFunction() throws IOException {
        final File source = folder.newFile("Inherited.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Inherited {",
                "    interface Sink { void accept(String text); }",
                "    interface Sub extends Sink { }",
                "    interface Printer { void print(String text); }",
                "    static void emit(String text) { }",
                "    static void emit(Integer number) { }",
                "    static void pick(Sub sink) { }",
                "    static void pick(Printer printer) { }",
                "    public static void run() { pick((Sub) Inherited::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("inherited-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Inherited.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Inherited", text);
    }

    @Test
    public void keepsTheCastOfAGenericResultWhoseOtherArgumentsFixItsType() throws IOException {
        final File source = folder.newFile("Arguments.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.function.Supplier;",
                "public class Arguments {",
                "    static <T> T make(T[] values, Supplier<T> supplier) { return supplier.get(); }",
                "    static String pick(String text) { return \"S\" + text; }",
                "    static String pick(Integer number) { return \"I\" + number; }",
                "    public static String run() { return pick((String) make(new Object[0], () -> \"ok\")); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("arguments-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Arguments.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Arguments", text);
    }

    @Test
    public void castsAMethodReferenceToAnInterfaceWhoseFunctionIsNamedLikeAnObjectMethod() throws IOException {
        final File source = folder.newFile("Named.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Named {",
                "    interface Same { boolean equals(String text); }",
                "    interface Check { boolean test(String text); }",
                "    static boolean same(String text) { return true; }",
                "    static boolean same(Integer number) { return true; }",
                "    static void pick(Same same) { }",
                "    static void pick(Check check) { }",
                "    public static void run() { pick((Same) Named::same); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("named-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Named.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Named", text);
    }

    @Test
    public void findsTheFunctionOfAnInterfaceWhichOverridesAnInheritedOneWithADefault() throws IOException {
        final File source = folder.newFile("Defaults.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Defaults {",
                "    interface Base { void reset(); }",
                "    interface A extends Base { default void reset() { } void accept(String text); }",
                "    interface B { void accept(String text); }",
                "    static void emit(String text) { }",
                "    static void emit(Integer number) { }",
                "    static void pick(A a) { }",
                "    static void pick(B b) { }",
                "    public static void run() { pick((A) Defaults::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("defaults-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Defaults.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Defaults", text);
    }

    @Test
    public void castsAMethodReferenceWhichFitsAFunctionReturningNothingAndOneReturningAValue() throws IOException {
        final File source = folder.newFile("Results.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Results {",
                "    interface Void1 { void accept(String text); }",
                "    interface Result1 { String accept(String text); }",
                "    static String emit(String text) { return text; }",
                "    static String emit(Integer number) { return \"n\"; }",
                "    static void pick(Void1 action) { }",
                "    static void pick(Result1 function) { }",
                "    public static void run() { pick((Void1) Results::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("results-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Results.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Results", text);
    }

    @Test
    public void doesNotCastToAnInterfaceWithTwoAbstractMethodsOfTheSameName() throws IOException {
        final File source = folder.newFile("Several.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Several {",
                "    interface Two { void accept(String text); void accept(Integer number); }",
                "    interface Printer { void print(String text); }",
                "    static void emit(String text) { }",
                "    static void emit(Integer number) { }",
                "    static void pick(Two two) { }",
                "    static void pick(Printer printer) { }",
                "    public static void run() { pick((Printer) Several::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("several-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Several.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        // Two has two functions, so it is no target of a method reference: nothing competes with Printer.
        assertFalse(text, text.contains("(Printer)"));
        assertRecompiles("Several", text);
    }

    @Test
    public void keepsAnAbstractRedeclarationOfADefaultAsTheFunction() throws IOException {
        final File source = folder.newFile("Redeclared.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Redeclared {",
                "    interface Base { default void accept(String text) { } }",
                "    interface A extends Base { void accept(String text); }",
                "    interface B { void accept(String text); }",
                "    static void emit(String text) { }",
                "    static void emit(Integer number) { }",
                "    static void pick(A a) { }",
                "    static void pick(B b) { }",
                "    public static void run() { pick((A) Redeclared::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("redeclared-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Redeclared.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Redeclared", text);
    }

    @Test
    public void findsTheMostDerivedDeclarationAcrossSeveralPathsOfSuperinterfaces() throws IOException {
        final File source = folder.newFile("Paths.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "public class Paths {",
                "    interface Root { void reset(); }",
                "    interface DefaultReset extends Root { default void reset() { } }",
                "    interface Pass extends Root { }",
                "    interface A extends DefaultReset, Pass { void accept(String text); }",
                "    interface B { void accept(String text); }",
                "    static void emit(String text) { }",
                "    static void emit(Integer number) { }",
                "    static void pick(A a) { }",
                "    static void pick(B b) { }",
                "    public static void run() { pick((A) Paths::emit); }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("paths-classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Paths.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertFalse(text, text.contains("could not be decompiled"));
        assertRecompiles("Paths", text);
    }

    private void assertRecompiles(final String name, final String text) throws IOException {
        final File directory = folder.newFolder("again-" + name);
        final File source = new File(directory, name + ".java");

        Files.write(source.toPath(), text.getBytes(StandardCharsets.UTF_8));

        final ByteArrayOutputStream errors = new ByteArrayOutputStream();

        // Compile first: the message has to hold what the compiler then said.
        final int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", directory.getPath(), source.getPath());

        assertEquals(text + new String(errors.toByteArray(), StandardCharsets.UTF_8), 0, status);
    }
}
