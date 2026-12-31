package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.FieldNode;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.objectweb.asm.Opcodes.*;

/** Java lowering for the subset implemented by the new IL reader. */
final class JavaSourceEmitter {
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
        ("abstract assert boolean break byte case catch char class const continue default do double else enum " +
        "extends final finally float for goto if implements import instanceof int interface long native new package " +
        "private protected public return short static strictfp super switch synchronized this throw throws transient " +
        "try void volatile while true false null _ var yield record sealed permits").split(" ")));

    String emit(final MetadataFile metadata) {
        final ClassNode type = metadata.type;
        if (!"java/lang/Object".equals(type.superName) || !type.interfaces.isEmpty() ||
            type.signature != null || declaresNestedTypes(type) ||
            type.outerClass != null || type.nestHostClass != null ||
            !empty(type.nestMembers) || !empty(type.permittedSubclasses) ||
            !empty(type.recordComponents) || !empty(type.visibleAnnotations) ||
            !empty(type.invisibleAnnotations) || !empty(type.visibleTypeAnnotations) ||
            !empty(type.invisibleTypeAnnotations) || !empty(type.attrs) ||
            (type.access & ~(ACC_PUBLIC | ACC_FINAL | ACC_SUPER)) != 0)
            throw unsupported("class structure", type.name);

        final String[] names = type.name.split("/", -1);
        for (final String name : names) identifier(name);
        final String simpleName = names[names.length - 1];
        final StringBuilder out = new StringBuilder();
        if (names.length > 1)
            out.append("package ").append(type.name.substring(0, type.name.lastIndexOf('/')).replace('/', '.')).append(";\n\n");
        modifiers(out, type.access & ~ACC_SUPER);
        out.append("class ").append(simpleName).append(" {\n");
        for (final FieldNode field : type.fields) {
            if (field.signature != null || !empty(field.visibleAnnotations) ||
                !empty(field.invisibleAnnotations) || !empty(field.visibleTypeAnnotations) ||
                !empty(field.invisibleTypeAnnotations) || !empty(field.attrs) ||
                (field.access & ~(ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED | ACC_STATIC | ACC_FINAL | ACC_VOLATILE | ACC_TRANSIENT)) != 0 ||
                ((field.access & ACC_FINAL) != 0 && (field.value == null || (field.access & ACC_STATIC) == 0)))
                throw unsupported("field declaration", field.name);
            identifier(field.name);
            out.append("    ");
            modifiers(out, field.access);
            if ((field.access & ACC_VOLATILE) != 0) out.append("volatile ");
            if ((field.access & ACC_TRANSIENT) != 0) out.append("transient ");
            final Type fieldType = Type.getType(field.desc);
            out.append(javaType(fieldType)).append(' ').append(field.name);
            if (field.value != null) {
                if ((field.access & (ACC_STATIC | ACC_FINAL)) != (ACC_STATIC | ACC_FINAL))
                    throw unsupported("constant field flags", field.name);
                final ILFunction.Expression literal = ILReader.literal(field.value);
                out.append(" = ");
                if (Type.BOOLEAN_TYPE.equals(fieldType)) out.append(((Integer) field.value & 1) != 0);
                else if (StackType.of(fieldType) == StackType.I4 && !Type.INT_TYPE.equals(fieldType))
                    out.append('(').append(javaType(fieldType)).append(") ").append(literal.render());
                else if (fieldType.equals(literal.type())) out.append(literal.render());
                else throw unsupported("constant field type", field.name);
            }
            out.append(";\n");
        }
        boolean constructor = false;
        for (final MethodNode method : type.methods) {
            if (method.signature != null || !empty(method.exceptions) || !empty(method.visibleAnnotations) ||
                !empty(method.invisibleAnnotations) || !empty(method.visibleTypeAnnotations) ||
                !empty(method.invisibleTypeAnnotations) || method.visibleParameterAnnotations != null ||
                method.invisibleParameterAnnotations != null || !empty(method.attrs) ||
                (method.access & ~(ACC_PUBLIC | ACC_PROTECTED | ACC_PRIVATE | ACC_STATIC | ACC_FINAL |
                                   ACC_SYNCHRONIZED | ACC_STRICT)) != 0)
                throw unsupported("method declaration", method.name);
            final ILFunction function = new ILReader(type.name, method).read();
            if ("<clinit>".equals(method.name)) {
                // A source static initializer cannot contain a return statement.
                // Only accept the common single terminal return, not early exits
                // buried in branches. Preserve bytecode ordering within the block.
                if (function.body.isEmpty() ||
                    !(function.body.get(function.body.size() - 1) instanceof ILFunction.Return) ||
                    function.blocks.stream().filter(b -> b.statements.stream()
                        .anyMatch(st -> st instanceof ILFunction.Return)).count() != 1)
                    throw unsupported("static initializer exits", method.name);
                out.append("    static {\n");
                ILFunction.emitAll(function.locals, out, "        ");
                ILFunction.emitAll(function.body.subList(0, function.body.size() - 1), out, "        ");
                out.append("    }\n");
                continue;
            }
            out.append("    ");
            modifiers(out, method.access);
            if (function.constructor) {
                constructor = true;
                out.append(simpleName);
            }
            else {
                identifier(method.name);
                out.append(javaType(Type.getReturnType(method.desc))).append(' ').append(method.name);
            }
            out.append('(');
            final Type[] parameters = Type.getArgumentTypes(method.desc);
            for (int i = 0; i < parameters.length; i++) {
                if (i != 0) out.append(", ");
                out.append(javaType(parameters[i])).append(" p").append(i);
            }
            out.append(") {\n");
            ILFunction.emitAll(function.locals, out, "        ");
            ILFunction.emitAll(function.body, out, "        ");
            out.append("    }\n");
        }
        if (!constructor) throw unsupported("missing constructor", type.name);
        return out.append("}\n").toString();
    }

    private static boolean declaresNestedTypes(final ClassNode type) {
        for (final org.objectweb.asm.tree.InnerClassNode inner : type.innerClasses)
            if (type.name.equals(inner.name) || type.name.equals(inner.outerName)) return true;
        return false;
    }

    private static boolean empty(final java.util.Collection<?> values) {
        return values == null || values.isEmpty();
    }

    static void identifier(final String name) {
        if (name.isEmpty() || RESERVED.contains(name) || !Character.isJavaIdentifierStart(name.charAt(0)))
            throw unsupported("Java identifier", name);
        for (int i = 1; i < name.length(); i++)
            if (!Character.isJavaIdentifierPart(name.charAt(i)) || Character.isIdentifierIgnorable(name.charAt(i)))
                throw unsupported("Java identifier", name);
    }

    static String javaType(final Type type) {
        switch (type.getSort()) {
            case Type.VOID: case Type.BOOLEAN: case Type.BYTE: case Type.CHAR: case Type.SHORT: case Type.INT: case Type.LONG: case Type.FLOAT: case Type.DOUBLE:
                return type.getClassName();
            case Type.ARRAY:
                final StringBuilder array = new StringBuilder(javaType(type.getElementType()));
                for (int i = 0; i < type.getDimensions(); i++) array.append("[]");
                return array.toString();
            case Type.OBJECT:
                for (final String name : type.getInternalName().split("/", -1)) identifier(name);
                return type.getClassName();
            default: throw unsupported("Java type", type.toString());
        }
    }

    private static void modifiers(final StringBuilder out, final int access) {
        if ((access & ACC_PUBLIC) != 0) out.append("public ");
        if ((access & ACC_PROTECTED) != 0) out.append("protected ");
        if ((access & ACC_PRIVATE) != 0) out.append("private ");
        if ((access & ACC_STATIC) != 0) out.append("static ");
        if ((access & ACC_FINAL) != 0) out.append("final ");
        if ((access & ACC_SYNCHRONIZED) != 0) out.append("synchronized ");
        if ((access & ACC_STRICT) != 0) out.append("strictfp ");
    }

    private static UnsupportedOperationException unsupported(final String feature, final String name) {
        return new UnsupportedOperationException("Modern engine: unsupported " + feature + ": " + name);
    }
}
