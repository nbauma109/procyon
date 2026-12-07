package com.strobel.decompiler;

import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Compiles and runs single-file Java programs in a temporary folder. */
final class JavaSamples {
    private final TemporaryFolder folder;

    JavaSamples(final TemporaryFolder folder) {
        this.folder = folder;
    }

    String resource(final String path) throws IOException {
        try (final InputStream stream = JavaSamples.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(path, stream);
            return new String(readFully(stream), StandardCharsets.UTF_8);
        }
    }

    File compile(final String name, final String source, final String debugOption) throws IOException {
        return compile(name, source, debugOption, null);
    }

    /** Compiles a program which may use the classes found in a folder. */
    File compile(final String name, final String source, final String debugOption, final File library)
        throws IOException {

        final File directory = folder.newFolder();
        final File file = new File(directory, name + ".java");
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        final ByteArrayOutputStream errors = new ByteArrayOutputStream();

        assertNotNull("A Java development kit is required.", compiler);
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));

        final int status = compiler.run(
            null, null, errors,
            debugOption, "-encoding", "UTF-8", "-source", "8", "-target", "8",
            "-classpath", library != null ? library.getPath() : directory.getPath(),
            "-d", directory.getPath(), file.getPath()
        );

        assertEquals(new String(errors.toByteArray()) + source, 0, status);
        return directory;
    }

    /** Runs the {@code main} method of a class with assertions enabled, and returns what it prints. */
    String run(final File classes, final String name) throws IOException, InterruptedException {
        final File log = folder.newFile();
        final Process process = new ProcessBuilder(
            new File(System.getProperty("java.home"), "bin/java").getPath(),
            "-ea", "-cp", classes.getPath(), name
        ).redirectErrorStream(true).redirectOutput(log).start();

        if (!process.waitFor(1, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            fail(name + " did not terminate.");
        }

        final String output = new String(Files.readAllBytes(log.toPath()));

        assertEquals(output, 0, process.exitValue());
        return output;
    }

    private static byte[] readFully(final InputStream stream) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[4096];

        for (int read = stream.read(buffer); read >= 0; read = stream.read(buffer)) {
            bytes.write(buffer, 0, read);
        }

        return bytes.toByteArray();
    }
}
