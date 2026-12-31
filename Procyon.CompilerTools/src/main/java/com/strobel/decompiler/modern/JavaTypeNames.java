package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InnerClassNode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.objectweb.asm.Opcodes.ACC_STATIC;

/** Source names are recovered from InnerClasses, never by splitting binary names on '$'. */
final class JavaTypeNames {
    private final Map<String, InnerClassNode> members = new HashMap<>();

    void add(final ClassNode type) {
        for (final InnerClassNode inner : type.innerClasses) {
            final InnerClassNode previous = members.putIfAbsent(inner.name, inner);
            if (previous != null && (!java.util.Objects.equals(previous.outerName, inner.outerName) ||
                !java.util.Objects.equals(previous.innerName, inner.innerName) || previous.access != inner.access))
                throw unsupported("inconsistent inner class metadata", inner.name);
        }
    }

    InnerClassNode member(final String name) { return members.get(name); }

    String javaType(final Type type) {
        switch (type.getSort()) {
            case Type.ARRAY:
                final StringBuilder array = new StringBuilder(javaType(type.getElementType()));
                for (int i = 0; i < type.getDimensions(); i++) array.append("[]");
                return array.toString();
            case Type.OBJECT:
                return objectName(type.getInternalName(), new HashSet<String>());
            default:
                return JavaSourceEmitter.javaType(type);
        }
    }

    private String objectName(final String name, final Set<String> seen) {
        if (!seen.add(name)) throw unsupported("cyclic inner class metadata", name);
        final InnerClassNode member = members.get(name);
        if (member == null) return JavaSourceEmitter.javaType(Type.getObjectType(name));
        if (member.outerName == null || member.innerName == null)
            throw unsupported("local or anonymous type reference", name);
        JavaSourceEmitter.identifier(member.innerName);
        return objectName(member.outerName, seen) + "." + member.innerName;
    }

    String constructionType(final Type type) {
        final InnerClassNode member = members.get(type.getInternalName());
        if (member != null && (member.access & ACC_STATIC) == 0)
            throw unsupported("non-static member construction", member.name);
        return javaType(type);
    }

    private static UnsupportedOperationException unsupported(final String feature, final String name) {
        return new UnsupportedOperationException("Modern engine: unsupported " + feature + ": " + name);
    }
}
