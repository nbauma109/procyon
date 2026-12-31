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

    public static Result decompile(final byte[] bytes) {
        final MetadataFile file = new MetadataFile(bytes);
        return new Result(file.type.name, new JavaSourceEmitter().emit(file));
    }

    public static Result decompile(final String name, final ITypeLoader loader) throws IOException {
        final Path path = Paths.get(name);
        if (Files.isRegularFile(path)) return decompile(Files.readAllBytes(path));
        final String internalName = name.replace('.', '/');
        if (loader != null) {
            final Buffer buffer = new Buffer();
            if (loader.tryLoadType(internalName, buffer))
                return decompile(Arrays.copyOf(buffer.array(), buffer.size()));
        }
        else {
            final ClassLoader context = Thread.currentThread().getContextClassLoader();
            try (InputStream input = context == null ? ClassLoader.getSystemResourceAsStream(internalName + ".class") :
                context.getResourceAsStream(internalName + ".class")) {
                if (input != null) return decompile(read(input));
            }
        }
        throw new IOException("Failed to load class " + name);
    }

    public static byte[] read(final InputStream input) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }
}
