package com.strobel.decompiler;

import com.strobel.decompiler.modern.ModernDecompiler;
import com.strobel.Procyon;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/** CLI orchestration for the modern reader; never resolves a legacy TypeDefinition. */
final class ModernDecompilerDriver {
    private ModernDecompilerDriver() {}

    static boolean run(final List<String> inputs, final CommandLineOptions options) {
        boolean success = true;
        for (final String input : inputs) {
            try {
                if (input.endsWith(".jar")) {
                    if (!jar(input, options)) success = false;
                }
                else {
                    write(ModernDecompiler.decompile(input, null), options);
                }
            }
            catch (final IOException | RuntimeException e) {
                System.err.println(input + ": " + e.getMessage());
                success = false;
            }
        }
        return success;
    }

    private static boolean jar(final String path, final CommandLineOptions options) throws IOException {
        boolean success = true;
        try (JarFile jar = new JarFile(path)) {
            final Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                final JarEntry entry = entries.nextElement();
                final String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                if (!matches(name.substring(0, name.length() - 6), options)) continue;
                try (InputStream input = jar.getInputStream(entry)) {
                    write(ModernDecompiler.decompile(ModernDecompiler.read(input)), options);
                }
                catch (final IOException | RuntimeException e) {
                    System.err.println(path + "!" + name + ": " + e.getMessage());
                    success = false;
                }
            }
        }
        return success;
    }

    private static boolean matches(final String name, final CommandLineOptions options) {
        final Pattern filter = options.getClassFilter();
        return filter == null || filter.matcher(name.replace('/', '.')).matches();
    }

    private static void write(final ModernDecompiler.Result result, final CommandLineOptions options) throws IOException {
        if (!matches(result.internalName, options)) return;
        final String source = (options.getSuppressBanner() ? "" :
            "// Decompiled by Procyon v" + Procyon.version() + " (modern engine)\n\n") + result.source;
        final String directory = options.getOutputDirectory();
        if (directory == null || directory.isEmpty()) {
            System.out.print(source);
        }
        else {
            final Path root = Paths.get(directory).toAbsolutePath().normalize();
            final Path file = root.resolve(result.internalName + ".java").normalize();
            if (!file.startsWith(root)) throw new IOException("Invalid output path: " + file);
            Files.createDirectories(file.getParent());
            Files.write(file, source.getBytes(StandardCharsets.UTF_8));
        }
    }
}
