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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A lambda or method reference has no type of its own: where the local which held it is inlined into a place expecting
 * no functional interface, the interface has to be stated by a cast.
 */
public class FunctionAsObjectTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void statesTheInterfaceOfAFunctionUsedAsAnObject() throws IOException {
        final File source = folder.newFile("Sample.java");

        Files.write(
            source.toPath(),
            Arrays.asList(
                "import java.util.ArrayList;",
                "import java.util.List;",
                "import java.util.function.Function;",
                "import java.util.function.Supplier;",
                "public class Sample {",
                "    Object field;",
                "    static String id(String s) { return s; }",
                "    Sample() {}",
                "    Sample(Object o) {}",
                "    void use(Object o) {}",
                "    void all(Object... values) {}",
                "    <T> void generic(T value) {}",
                "    void references() { Function<String, String> f = Sample::id; use(f); }",
                "    void bound(String s) { Supplier<String> f = s::trim; use(f); }",
                "    void constructors() { Supplier<Sample> f = Sample::new; use(f); }",
                "    void arrays() { Function<Integer, String[]> f = String[]::new; use(f); }",
                "    void lambdas() { Function<String, Integer> f = s -> s.length(); use(f); }",
                "    void runnable() { Runnable r = () -> {}; use(r); }",
                "    void argumentOfConstructor() { Function<String, String> f = Sample::id; new Sample(f); }",
                "    void variableArity() { Function<String, String> f = Sample::id; all(f, f.andThen(f)); }",
                "    void inferred() { Function<String, String> f = Sample::id; generic(f); }",
                "    void assigned() { Function<String, String> f = Sample::id; field = f; }",
                "    Object returned() { Function<String, String> f = Sample::id; return f; }",
                "    void stored(Object[] a) { Function<String, String> f = Sample::id; a[0] = f; }",
                "    Object[] listed() { Function<String, String> f = Sample::id; return new Object[] { f }; }",
                "    Object chosen(boolean b, Object o) { Function<String, String> f = Sample::id; return b ? f : o; }",
                "    void cast() { use((Object) (Function<String, String>) Sample::id); }",
                "    void added(List<Object> list) { Function<String, String> f = Sample::id; list.add(f); }",
                "    void typed(List<Function<String, String>> list) { list.add(Sample::id); }",
                "    class Inner {",
                "        Inner() { this(Sample::id); }",
                "        Inner(Function<String, String> f) {}",
                "    }",
                "    class Taking {",
                "        Taking(Object o) {}",
                "    }",
                "    void inner() { Function<String, String> f = Sample::id; new Taking(f); new Inner(Sample::id); }",
                "    static final Object CONSTANT = (Function<String, String>) Sample::id;",
                "    static class Box<T> {",
                "        Box(T t) {}",
                "        void put(T t) {}",
                "    }",
                "    static <T> Box<T> box(T t) { return new Box<T>(t); }",
                "    void kept() { Object o = (Function<String, String>) Sample::id; use(o); use(o); }",
                "    void raw(List list, Box raw) { Function<String, String> f = Sample::id; list.add(f); raw.put(f); }",
                "    void parameterized(Box<Object> box) { Function<String, String> f = Sample::id; box.put(f); new Box<Object>(f); }",
                "    Supplier<Object> nested() { return () -> (Function<String, String>) Sample::id; }",
                "    boolean same(Object o) { Function<String, String> f = Sample::id; return o == f; }",
                "    boolean instance() { Object f = (Function<String, String>) Sample::id; return f instanceof Function; }",
                "    void locked() { Function<String, String> f = Sample::id; synchronized (f) { use(null); } }",
                "    void element() { Object[][] a = new Object[1][]; a[0] = new Object[] { (Runnable) () -> {} }; use(a); }",
                "    void text() { Function<String, String> f = Sample::id; use(\"\" + f); }",
                "    void either(boolean b) { use(b ? (Function<String, String>) Sample::id : null); }",
                "    interface Constants { Object SHARED = (Function<String, String>) Sample::id; }",
                "}"
            ),
            StandardCharsets.UTF_8
        );

        final File classes = folder.newFolder("classes");

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g:none", "-d", classes.getPath(), source.getPath()
        ));

        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(new File(classes, "Sample.class").getCanonicalPath(), output, defaultSettings());

        final String text = output.toString();

        assertTrue(text, text.contains("this.use((Function<String, String>)Sample::id);"));
        assertTrue(text, text.contains("this(Sample::id);"));
        assertTrue(text, text.contains("new Taking((Function<String, String>)Sample::id)"));
        assertRecompiles(text);
    }

    private void assertRecompiles(final String text) throws IOException {
        final File directory = folder.newFolder("again");
        final File source = new File(directory, "Sample.java");

        Files.write(source.toPath(), text.getBytes(StandardCharsets.UTF_8));

        final ByteArrayOutputStream errors = new ByteArrayOutputStream();

        // Compile first: the message has to hold what the compiler then said.
        final int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", directory.getPath(), source.getPath());

        assertEquals(text + new String(errors.toByteArray(), StandardCharsets.UTF_8), 0, status);
    }
}
