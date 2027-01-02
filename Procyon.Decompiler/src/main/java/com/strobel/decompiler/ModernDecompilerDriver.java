/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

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
                    final byte[] bytes = ModernDecompiler.read(input);
                    if (coveredBySelectedOwner(bytes, jar, options)) continue;
                    write(ModernDecompiler.decompile(bytes, internalName -> load(jar, internalName)), options);
                }
                catch (final IOException | RuntimeException e) {
                    System.err.println(path + "!" + name + ": " + e.getMessage());
                    success = false;
                }
            }
        }
        return success;
    }

    private static byte[] load(final JarFile jar, final String internalName) throws IOException {
        final JarEntry entry = jar.getJarEntry(internalName + ".class");
        if (entry == null) return null;
        try (InputStream input = jar.getInputStream(entry)) {
            return ModernDecompiler.read(input);
        }
    }

    private static boolean coveredBySelectedOwner(final byte[] bytes, final JarFile jar,
                                                  final CommandLineOptions options) throws IOException {
        String owner = ModernDecompiler.memberOwner(bytes);
        final java.util.Set<String> seen = new java.util.HashSet<>();
        while (owner != null && seen.add(owner)) {
            final byte[] enclosing = load(jar, owner);
            if (enclosing == null) return false;
            if (matches(owner, options)) return true;
            owner = ModernDecompiler.memberOwner(enclosing);
        }
        return false;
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
