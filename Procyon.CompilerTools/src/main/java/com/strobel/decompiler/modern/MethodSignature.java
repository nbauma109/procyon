package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.MethodNode;
import java.util.ArrayList;
import java.util.List;

/** A deliberately bounded JVM Signature parser for concrete parameterized method types.
 * Type variables/formal parameters still require a type system; never silently erase them.
 */
final class MethodSignature {
    final List<String> parameters = new ArrayList<>();
    String returnType;
    private final String signature;
    private final JavaTypeNames names;
    private int index;

    private MethodSignature(final String signature, final JavaTypeNames names) {
        this.signature = signature;
        this.names = names;
    }

    static MethodSignature parse(final MethodNode method, final JavaTypeNames names) {
        final MethodSignature result = new MethodSignature(method.signature, names);
        result.expect('(');
        for (final Type parameter : Type.getArgumentTypes(method.desc))
            result.parameters.add(result.checkedType(parameter));
        result.expect(')');
        result.returnType = result.checkedType(Type.getReturnType(method.desc));
        // The Exceptions attribute supplies erased throws. Type-variable throws
        // are not representable by this parser and must fail explicitly.
        while (result.index < result.signature.length()) {
            result.expect('^');
            final Parsed type = result.type();
            if (type.erasure.getSort() != Type.OBJECT || (method.exceptions == null || !method.exceptions.contains(type.erasure.getInternalName())))
                throw result.unsupported();
        }
        return result;
    }

    private String checkedType(final Type expected) {
        final Parsed parsed = type();
        if (!expected.equals(parsed.erasure)) throw unsupported();
        return parsed.source;
    }

    private static final class Parsed {
        final Type erasure;
        final String source;
        Parsed(final Type erasure, final String source) {
            this.erasure = erasure;
            this.source = source;
        }
    }

    private Parsed type() {
        final char c = next();
        if (c == '[') {
            final Parsed element = type();
            if (Type.VOID_TYPE.equals(element.erasure)) throw unsupported();
            return new Parsed(Type.getType("[" + element.erasure.getDescriptor()), element.source + "[]");
        }
        if ("VZBCSIJFD".indexOf(c) >= 0) {
            final Type type = Type.getType(String.valueOf(c));
            return new Parsed(type, names.javaType(type));
        }
        if (c != 'L') throw unsupported();
        final int start = index;
        while (index < signature.length() && ";<.".indexOf(signature.charAt(index)) < 0) index++;
        if (index == start) throw unsupported();
        final Type erased = Type.getObjectType(signature.substring(start, index));
        final StringBuilder source = new StringBuilder(names.javaType(erased));
        if (peek('<')) {
            index++;
            source.append('<');
            boolean first = true;
            while (!peek('>')) {
                if (!first) source.append(", ");
                first = false;
                if (peek('*')) { index++; source.append('?'); continue; }
                if (peek('+')) { index++; source.append("? extends "); }
                else if (peek('-')) { index++; source.append("? super "); }
                final Parsed argument = type();
                if (argument.erasure.getSort() != Type.OBJECT && argument.erasure.getSort() != Type.ARRAY)
                    throw unsupported();
                source.append(argument.source);
            }
            if (first) throw unsupported();
            index++;
            source.append('>');
        }
        // Qualified type arguments on owners of non-static inner classes require
        // independent nested-type/generic resolution.
        expect(';');
        return new Parsed(erased, source.toString());
    }

    private boolean peek(final char c) { return index < signature.length() && signature.charAt(index) == c; }
    private char next() { if (index >= signature.length()) throw unsupported(); return signature.charAt(index++); }
    private void expect(final char c) { if (next() != c) throw unsupported(); }
    private UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported method signature: " + signature);
    }
}
