/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's new engine, a Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM 9.11.1 replaces the legacy Mono.Cecil-derived metadata reader on the modern path.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

/** JVM implementation of the modern pipeline's metadata-file boundary. */
final class MetadataFile {
    final ClassNode type;

    MetadataFile(final byte[] bytes) {
        type = new ClassNode();
        new ClassReader(bytes).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
