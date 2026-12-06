package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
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
    }
}
