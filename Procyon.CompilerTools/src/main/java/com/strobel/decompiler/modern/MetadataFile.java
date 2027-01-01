/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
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
