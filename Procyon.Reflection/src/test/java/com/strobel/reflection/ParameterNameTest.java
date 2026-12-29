package com.strobel.reflection;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;

/**
 * Parameter names recorded by {@code javac -parameters}.
 */
public class ParameterNameTest {
    // Each test compiles a class of its own name, as types are cached by name across class loaders.
    private static final String SOURCE =
        "public class NAME {\n" +
        "    public NAME(int first) {}\n" +
        "    public void named(int alpha, String beta) {}\n" +
        "    public class Inner { public Inner(int depth) {} }\n" +
        "}\n";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void reportsRecordedNames() throws Exception {
        try (URLClassLoader loader = compile("Recorded", "-parameters")) {
            final Type<?> type = Type.of(loader.loadClass("Recorded"));

            assertEquals("alpha", type.getMethod("named").getParameters().get(0).getName());
            assertEquals("beta", type.getMethod("named").getParameters().get(1).getName());
            assertEquals("first", type.getConstructors().get(0).getParameters().get(0).getName());

            final ParameterList inner = Type.of(loader.loadClass("Recorded$Inner")).getConstructors().get(0).getParameters();

            assertEquals("depth", inner.get(inner.size() - 1).getName());
        }
    }

    @Test
    public void numbersParametersWhoseNamesAreNotRecorded() throws Exception {
        try (URLClassLoader loader = compile("Unrecorded", "-g:none")) {
            final Type<?> type = Type.of(loader.loadClass("Unrecorded"));

            assertEquals("p1", type.getMethod("named").getParameters().get(1).getName());
            assertEquals("p0", type.getConstructors().get(0).getParameters().get(0).getName());
        }
    }

    private URLClassLoader compile(final String name, final String option) throws Exception {
        final File source = new File(folder.newFolder(), name + ".java");
        final File classes = folder.newFolder();

        Files.write(source.toPath(), SOURCE.replace("NAME", name).getBytes(StandardCharsets.UTF_8));

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(
            null, null, null, option, "-d", classes.getPath(), source.getPath()
        ));

        return new URLClassLoader(new URL[] { classes.toURI().toURL() });
    }
}
