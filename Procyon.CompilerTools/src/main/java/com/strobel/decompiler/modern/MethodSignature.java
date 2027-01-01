/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.ClassNode;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

/** A bounded JVM Signature parser for parameterized method types and record
 * declarations. Class formals with independently recoverable erasures are
 * supported; arbitrary method formals and nested owner type arguments are not.
 */
final class MethodSignature {
    final List<String> parameters = new ArrayList<>();
    String returnType;
    private final String signature;
    private final JavaTypeNames names;
    private int index;
    private final Map<String, Type> variables;

    private MethodSignature(final String signature, final JavaTypeNames names, final Map<String, Type> variables) {
        this.signature = signature;
        this.names = names;
        this.variables = variables;
    }

    static MethodSignature parse(final MethodNode method, final JavaTypeNames names) {
        return parse(method, names, Collections.emptyMap());
    }

    static MethodSignature parse(final MethodNode method, final JavaTypeNames names, final Map<String, Type> variables) {
        final MethodSignature result = new MethodSignature(method.signature, names, variables);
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

    static final class ClassSignature {
        final Map<String, Type> variables = new LinkedHashMap<>();
        final List<String> interfaces = new ArrayList<>();
        String formals = "";
    }

    /** Parse record class signatures, including an F-bound referring to the
     * type variable currently being declared. Erasures must match descriptors. */
    static ClassSignature parseClass(final ClassNode type, final JavaTypeNames names) {
        final ClassSignature declaration = new ClassSignature();
        if (type.signature == null) {
            for (final String iface : type.interfaces)
                declaration.interfaces.add(names.javaType(Type.getObjectType(iface)));
            return declaration;
        }
        final MethodSignature parser = new MethodSignature(type.signature, names, declaration.variables);
        if (parser.peek('<')) {
            parser.index++;
            final List<String> formals = new ArrayList<>();
            while (!parser.peek('>')) {
                final int start = parser.index;
                while (parser.index < parser.signature.length() && !parser.peek(':')) parser.index++;
                if (start == parser.index) throw parser.unsupported();
                final String variable = parser.signature.substring(start, parser.index);
                JavaSourceEmitter.identifier(variable);
                parser.expect(':');
                if (parser.peek(':')) parser.index++;
                // The first bound determines erasure. Register it before
                // parsing its type arguments to permit self-referential bounds.
                final Type erasure = parser.boundErasure();
                if (declaration.variables.putIfAbsent(variable, erasure) != null) throw parser.unsupported();
                final List<String> bounds = new ArrayList<>();
                bounds.add(parser.checkedType(erasure));
                while (parser.peek(':')) {
                    parser.index++;
                    bounds.add(parser.type().source);
                }
                formals.add(variable + (bounds.size() == 1 && "java.lang.Object".equals(bounds.get(0)) ?
                    "" : " extends " + String.join(" & ", bounds)));
            }
            parser.expect('>');
            if (formals.isEmpty()) throw parser.unsupported();
            declaration.formals = "<" + String.join(", ", formals) + ">";
        }
        if (!parser.checkedType(Type.getObjectType(type.superName)).equals(names.javaType(Type.getObjectType(type.superName))))
            throw parser.unsupported();
        for (final String iface : type.interfaces)
            declaration.interfaces.add(parser.checkedType(Type.getObjectType(iface)));
        if (parser.index != parser.signature.length()) throw parser.unsupported();
        return declaration;
    }

    private Type boundErasure() {
        if (peek('L')) {
            int end = index + 1;
            while (end < signature.length() && ";<.".indexOf(signature.charAt(end)) < 0) end++;
            if (end == index + 1) throw unsupported();
            return Type.getObjectType(signature.substring(index + 1, end));
        }
        if (peek('T')) {
            final int end = signature.indexOf(';', index + 1);
            final Type type = end < 0 ? null : variables.get(signature.substring(index + 1, end));
            if (type != null) return type;
        }
        throw unsupported();
    }

    static String fieldType(final String signature, final Type descriptor, final JavaTypeNames names,
                            final Map<String, Type> variables) {
        if (signature == null) return names.javaType(descriptor);
        final MethodSignature parser = new MethodSignature(signature, names, variables);
        final String result = parser.checkedType(descriptor);
        if (parser.index != signature.length()) throw parser.unsupported();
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
        if (c == 'T') {
            final int end = signature.indexOf(';', index);
            if (end < 0) throw unsupported();
            final String variable = signature.substring(index, end);
            index = end + 1;
            final Type erased = variables.get(variable);
            if (erased == null) throw unsupported();
            return new Parsed(erased, variable);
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
