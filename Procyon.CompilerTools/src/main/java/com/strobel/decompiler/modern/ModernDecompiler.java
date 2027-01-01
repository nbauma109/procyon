/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.ITypeLoader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/** The independent modern Java decompilation entry point. */
public final class ModernDecompiler {
    private ModernDecompiler() {}

    public static final class Result {
        public final String internalName;
        public final String source;

        private Result(final String internalName, final String source) {
            this.internalName = internalName;
            this.source = source;
        }
    }

    @FunctionalInterface
    public interface ClassBytes {
        byte[] load(String internalName) throws IOException;
    }

    public static Result decompile(final byte[] bytes) {
        try {
            return decompile(bytes, name -> null);
        }
        catch (final IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static Result decompile(final byte[] bytes, final ClassBytes resolver) throws IOException {
        final MetadataFile file = new MetadataFile(bytes);
        return new Result(file.type.name, new JavaSourceEmitter().emit(file, resolver));
    }

    public static Result decompile(final String name, final ITypeLoader loader) throws IOException {
        final ClassBytes resolver = internalName -> load(internalName, loader);
        final Path path = Paths.get(name);
        if (Files.isRegularFile(path)) {
            final byte[] bytes = Files.readAllBytes(path);
            final String rootName = new MetadataFile(bytes).type.name;
            final String packagePrefix = rootName.substring(0, rootName.lastIndexOf('/') + 1);
            final Path directory = path.toAbsolutePath().getParent();
            return decompile(bytes, internalName -> {
                if (internalName.startsWith(packagePrefix)) {
                    final String localName = internalName.substring(packagePrefix.length());
                    if (localName.indexOf('/') < 0 && localName.indexOf('\\') < 0) {
                        final Path sibling = directory.resolve(localName + ".class");
                        if (Files.isRegularFile(sibling)) return Files.readAllBytes(sibling);
                    }
                }
                return resolver.load(internalName);
            });
        }
        final String internalName = name.replace('.', '/');
        final byte[] bytes = resolver.load(internalName);
        if (bytes != null) return decompile(bytes, resolver);
        throw new IOException("Failed to load class " + name);
    }

    private static byte[] load(final String internalName, final ITypeLoader loader) throws IOException {
        if (loader != null) {
            final Buffer buffer = new Buffer();
            if (loader.tryLoadType(internalName, buffer))
                return Arrays.copyOf(buffer.array(), buffer.size());
        }
        else {
            final ClassLoader context = Thread.currentThread().getContextClassLoader();
            try (InputStream input = context == null ? ClassLoader.getSystemResourceAsStream(internalName + ".class") :
                context.getResourceAsStream(internalName + ".class")) {
                if (input != null) return read(input);
            }
        }
        return null;
    }

    /** The immediate enclosing member owner, if declared in the class file. */
    public static String memberOwner(final byte[] bytes) {
        final org.objectweb.asm.tree.ClassNode type = new MetadataFile(bytes).type;
        for (final org.objectweb.asm.tree.InnerClassNode inner : type.innerClasses)
            if (type.name.equals(inner.name) && inner.innerName != null) return inner.outerName;
        return null;
    }

    public static byte[] read(final InputStream input) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }
}
