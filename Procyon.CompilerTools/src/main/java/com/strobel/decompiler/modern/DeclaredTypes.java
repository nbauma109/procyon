/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.TypePath;
import org.objectweb.asm.TypeReference;
import org.objectweb.asm.tree.*;
import java.util.*;

/** Declaration types of a class, field or method: generic signatures checked
 * against their erasures, with the type annotations placed on them. Every
 * annotation must find its place, otherwise the declaration is rejected. */
final class DeclaredTypes {
    private static final class Node {
        Type erasure;
        /** Source name of a primitive, class or type variable. */
        String name;
        final List<Node> arguments = new ArrayList<>();
        Node element, bound;
        /** One of '*', '+' or '-' for a wildcard type argument. */
        char wildcard;
        final StringBuilder annotations = new StringBuilder();

        String render() {
            if (wildcard != 0) {
                return annotations + "?" + (wildcard == '*' ? "" : (wildcard == '+' ? " extends " : " super ") + bound.render());
            }
            if (element != null) {
                Node inner = this;
                final StringBuilder dimensions = new StringBuilder();
                for (; inner.element != null; inner = inner.element) {
                    if (inner.annotations.length() != 0) dimensions.append(' ').append(inner.annotations);
                    dimensions.append("[]");
                }
                return inner.render() + dimensions;
            }
            // A type annotation goes before the simple name: java.util.@A List.
            final int simple = name.lastIndexOf('.') + 1;
            final StringBuilder result = new StringBuilder(name.substring(0, simple))
                .append(annotations).append(name.substring(simple));
            if (!arguments.isEmpty()) {
                result.append('<');
                for (int i = 0; i < arguments.size(); i++) {
                    if (i != 0) result.append(", ");
                    result.append(arguments.get(i).render());
                }
                result.append('>');
            }
            return result.toString();
        }
    }

    private static final class Formal {
        String name, annotations = "";
        /** The class bound, null when absent, followed by the interface bounds. */
        final List<Node> bounds = new ArrayList<>();
    }

    static final class ClassDeclaration {
        final Map<String, Type> variables = new LinkedHashMap<>();
        final List<String> interfaces = new ArrayList<>();
        String formals = "", superclass;
    }

    static final class MethodDeclaration {
        final List<String> parameters = new ArrayList<>(), exceptions = new ArrayList<>();
        String formals = "", returnType;
        /** The return type differs from its erasure, so returned values need a cast. */
        boolean genericReturn;
    }

    private final JavaTypeNames names;
    private final String signature;
    private final Map<String, Type> variables;
    private int index;

    private DeclaredTypes(final JavaTypeNames names, final String signature, final Map<String, Type> variables) {
        this.names = names;
        this.signature = signature;
        this.variables = new HashMap<>(variables);
    }

    static ClassDeclaration declaration(final ClassNode type, final JavaTypeNames names) {
        final DeclaredTypes parser = new DeclaredTypes(names, type.signature, Collections.emptyMap());
        final ClassDeclaration result = new ClassDeclaration();
        final List<Formal> formals = parser.formals();
        final Node superclass;
        final List<Node> interfaces = new ArrayList<>();
        if (type.signature == null) {
            superclass = parser.erased(Type.getObjectType(type.superName));
            for (final String iface : type.interfaces) interfaces.add(parser.erased(Type.getObjectType(iface)));
        }
        else {
            superclass = parser.checked(Type.getObjectType(type.superName));
            for (final String iface : type.interfaces) interfaces.add(parser.checked(Type.getObjectType(iface)));
            parser.end();
        }
        for (final TypeAnnotationNode annotation : annotations(type.visibleTypeAnnotations, type.invisibleTypeAnnotations)) {
            final TypeReference reference = new TypeReference(annotation.typeRef);
            if (parser.formalAnnotation(annotation, reference, formals,
                TypeReference.CLASS_TYPE_PARAMETER, TypeReference.CLASS_TYPE_PARAMETER_BOUND)) continue;
            if (reference.getSort() != TypeReference.CLASS_EXTENDS) throw parser.unsupported();
            final int supertype = reference.getSuperTypeIndex();
            parser.annotate(supertype == -1 ? superclass : parser.at(interfaces, supertype), annotation);
        }
        result.formals = render(formals);
        for (final Formal formal : formals) result.variables.put(formal.name, parser.variables.get(formal.name));
        result.superclass = superclass.render();
        for (final Node iface : interfaces) result.interfaces.add(iface.render());
        return result;
    }

    static String field(final FieldNode field, final JavaTypeNames names, final Map<String, Type> variables) {
        final DeclaredTypes parser = new DeclaredTypes(names, field.signature, variables);
        final Type descriptor = Type.getType(field.desc);
        final Node type = field.signature == null ? parser.erased(descriptor) : parser.checked(descriptor);
        if (field.signature != null) parser.end();
        for (final TypeAnnotationNode annotation : annotations(field.visibleTypeAnnotations, field.invisibleTypeAnnotations)) {
            if (new TypeReference(annotation.typeRef).getSort() != TypeReference.FIELD) throw parser.unsupported();
            parser.annotate(type, annotation);
        }
        return type.render();
    }

    static MethodDeclaration method(final MethodNode method, final JavaTypeNames names,
                                    final Map<String, Type> variables) {
        final DeclaredTypes parser = new DeclaredTypes(names, method.signature, variables);
        final List<Formal> formals = parser.formals();
        final List<Node> parameters = new ArrayList<>(), exceptions = new ArrayList<>();
        final Node result;
        final Type returned = Type.getReturnType(method.desc);
        if (method.signature == null) {
            for (final Type parameter : Type.getArgumentTypes(method.desc)) parameters.add(parser.erased(parameter));
            result = parser.erased(returned);
        }
        else {
            parser.expect('(');
            for (final Type parameter : Type.getArgumentTypes(method.desc)) parameters.add(parser.checked(parameter));
            parser.expect(')');
            result = parser.checked(returned);
            while (parser.index < method.signature.length()) {
                parser.expect('^');
                final Node exception = parser.type();
                if (method.exceptions == null || exception.erasure.getSort() != Type.OBJECT ||
                    !method.exceptions.contains(exception.erasure.getInternalName())) throw parser.unsupported();
                exceptions.add(exception);
            }
        }
        if (exceptions.isEmpty() && method.exceptions != null) {
            for (final String exception : method.exceptions) exceptions.add(parser.erased(Type.getObjectType(exception)));
        }
        else if (!exceptions.isEmpty() && exceptions.size() != method.exceptions.size()) throw parser.unsupported();
        final MethodDeclaration declaration = new MethodDeclaration();
        declaration.genericReturn = !result.render().equals(parser.erased(returned).render());
        for (final TypeAnnotationNode annotation : annotations(method.visibleTypeAnnotations, method.invisibleTypeAnnotations)) {
            final TypeReference reference = new TypeReference(annotation.typeRef);
            if (parser.formalAnnotation(annotation, reference, formals,
                TypeReference.METHOD_TYPE_PARAMETER, TypeReference.METHOD_TYPE_PARAMETER_BOUND)) continue;
            switch (reference.getSort()) {
                case TypeReference.METHOD_RETURN: parser.annotate(result, annotation); break;
                case TypeReference.METHOD_FORMAL_PARAMETER:
                    parser.annotate(parser.at(parameters, reference.getFormalParameterIndex()), annotation); break;
                case TypeReference.THROWS:
                    parser.annotate(parser.at(exceptions, reference.getExceptionIndex()), annotation); break;
                default: throw parser.unsupported();
            }
        }
        declaration.formals = render(formals);
        declaration.returnType = result.render();
        for (final Node parameter : parameters) declaration.parameters.add(parameter.render());
        for (final Node exception : exceptions) declaration.exceptions.add(exception.render());
        return declaration;
    }

    /** Render a declaration or type annotation. */
    static String annotation(final AnnotationNode annotation, final JavaTypeNames names) {
        final StringBuilder out = new StringBuilder("@").append(names.javaType(Type.getType(annotation.desc)));
        if (annotation.values == null || annotation.values.isEmpty()) return out.toString();
        out.append('(');
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (i != 0) out.append(", ");
            final String name = (String) annotation.values.get(i);
            JavaSourceEmitter.identifier(name);
            out.append(name).append(" = ").append(value(annotation.values.get(i + 1), names));
        }
        return out.append(')').toString();
    }

    static String value(final Object value, final JavaTypeNames names) {
        if (value instanceof AnnotationNode) return annotation((AnnotationNode) value, names);
        if (value instanceof List) {
            final StringJoiner out = new StringJoiner(", ", "{", "}");
            for (final Object element : (List<?>) value) out.add(value(element, names));
            return out.toString();
        }
        if (value instanceof String[]) {
            final String[] constant = (String[]) value;
            JavaSourceEmitter.identifier(constant[1]);
            return names.javaType(Type.getType(constant[0])) + "." + constant[1];
        }
        if (value instanceof Type) return names.javaType((Type) value) + ".class";
        // ASM reports arrays of primitives as Java arrays.
        if (value != null && value.getClass().isArray()) {
            final StringJoiner out = new StringJoiner(", ", "{", "}");
            for (int i = 0; i < java.lang.reflect.Array.getLength(value); i++)
                out.add(value(java.lang.reflect.Array.get(value, i), names));
            return out.toString();
        }
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Byte) return "(byte) " + value;
        if (value instanceof Short) return "(short) " + value;
        if (value instanceof Character) return "(char) " + (int) (Character) value;
        return ILReader.literal(value).render();
    }

    private static List<TypeAnnotationNode> annotations(final List<TypeAnnotationNode> visible,
                                                        final List<TypeAnnotationNode> invisible) {
        final List<TypeAnnotationNode> result = new ArrayList<>();
        if (visible != null) result.addAll(visible);
        if (invisible != null) result.addAll(invisible);
        return result;
    }

    private boolean formalAnnotation(final TypeAnnotationNode annotation, final TypeReference reference,
                                     final List<Formal> formals, final int parameter, final int bound) {
        if (reference.getSort() == parameter) {
            if (annotation.typePath != null) throw unsupported();
            at(formals, reference.getTypeParameterIndex()).annotations += annotation(annotation, names) + " ";
            return true;
        }
        if (reference.getSort() != bound) return false;
        annotate(at(at(formals, reference.getTypeParameterIndex()).bounds,
            reference.getTypeParameterBoundIndex()), annotation);
        return true;
    }

    private <T> T at(final List<T> list, final int position) {
        if (position < 0 || position >= list.size() || list.get(position) == null) throw unsupported();
        return list.get(position);
    }

    private void annotate(final Node root, final TypeAnnotationNode annotation) {
        Node node = root;
        final TypePath path = annotation.typePath;
        for (int i = 0; path != null && i < path.getLength(); i++) {
            switch (path.getStep(i)) {
                case TypePath.ARRAY_ELEMENT: node = node.element; break;
                case TypePath.WILDCARD_BOUND:
                    // Recent ECJ writes "? extends @A Object" as unbounded in
                    // the signature; the annotation still names the bound.
                    if (node.wildcard == '*') {
                        node.wildcard = '+';
                        node.bound = erased(Type.getObjectType("java/lang/Object"));
                    }
                    node = node.bound;
                    break;
                case TypePath.TYPE_ARGUMENT: node = at(node.arguments, path.getStepArgument(i)); break;
                default: throw unsupported();
            }
            if (node == null) throw unsupported();
        }
        node.annotations.append(annotation(annotation, names)).append(' ');
    }

    private Node erased(final Type type) {
        final Node node = new Node();
        node.erasure = type;
        if (type.getSort() == Type.ARRAY) node.element = erased(Type.getType(type.getDescriptor().substring(1)));
        else node.name = names.javaType(type);
        return node;
    }

    private static String render(final List<Formal> formals) {
        if (formals.isEmpty()) return "";
        final StringJoiner out = new StringJoiner(", ", "<", ">");
        for (final Formal formal : formals) {
            final StringJoiner bounds = new StringJoiner(" & ", " extends ", "");
            bounds.setEmptyValue("");
            for (final Node bound : formal.bounds) {
                if (bound == null) continue;
                // An unannotated Object as sole bound is implicit.
                final String source = bound.render();
                if (formal.bounds.size() == 1 && "java.lang.Object".equals(source)) continue;
                bounds.add(source);
            }
            out.add(formal.annotations + formal.name + bounds);
        }
        return out.toString();
    }

    private List<Formal> formals() {
        final List<Formal> formals = new ArrayList<>();
        if (signature == null || !peek('<')) return formals;
        index++;
        while (!peek('>')) {
            final int colon = signature.indexOf(':', index);
            if (colon <= index) throw unsupported();
            final Formal formal = new Formal();
            formal.name = signature.substring(index, colon);
            JavaSourceEmitter.identifier(formal.name);
            index = colon + 1;
            // The first bound determines the erasure; it must be known before
            // its own arguments are parsed, which may refer to the variable.
            variables.put(formal.name, boundErasure(peek(':') ? index + 1 : index));
            formal.bounds.add(peek(':') ? null : type());
            while (peek(':')) {
                index++;
                formal.bounds.add(type());
            }
            formals.add(formal);
        }
        index++;
        if (formals.isEmpty()) throw unsupported();
        return formals;
    }

    private Type boundErasure(final int start) {
        if (start < signature.length() && signature.charAt(start) == 'L') {
            int end = start + 1;
            while (end < signature.length() && ";<.".indexOf(signature.charAt(end)) < 0) end++;
            return Type.getObjectType(signature.substring(start + 1, end));
        }
        final int end = signature.indexOf(';', start);
        final Type type = end < 0 || signature.charAt(start) != 'T' ? null :
            variables.get(signature.substring(start + 1, end));
        if (type == null) throw unsupported();
        return type;
    }

    private Node checked(final Type expected) {
        final Node node = type();
        if (!expected.equals(node.erasure)) throw unsupported();
        return node;
    }

    private Node type() {
        final char c = next();
        if (c == '[') {
            final Node array = new Node();
            array.element = type();
            array.erasure = Type.getType("[" + array.element.erasure.getDescriptor());
            return array;
        }
        if ("VZBCSIJFD".indexOf(c) >= 0) return erased(Type.getType(String.valueOf(c)));
        if (c == 'T') {
            final int end = signature.indexOf(';', index);
            if (end < 0) throw unsupported();
            final Node variable = new Node();
            variable.name = signature.substring(index, end);
            variable.erasure = variables.get(variable.name);
            if (variable.erasure == null) throw unsupported();
            index = end + 1;
            return variable;
        }
        if (c != 'L') throw unsupported();
        final int start = index;
        while (index < signature.length() && ";<.".indexOf(signature.charAt(index)) < 0) index++;
        if (index == start) throw unsupported();
        final Node node = erased(Type.getObjectType(signature.substring(start, index)));
        if (peek('<')) {
            index++;
            while (!peek('>')) {
                final char kind = peek('*') ? '*' : peek('+') ? '+' : peek('-') ? '-' : 0;
                if (kind != 0) index++;
                if (kind == 0) node.arguments.add(type());
                else {
                    final Node wildcard = new Node();
                    wildcard.wildcard = kind;
                    if (kind != '*') wildcard.bound = type();
                    node.arguments.add(wildcard);
                }
            }
            index++;
        }
        // Type arguments on the owners of inner classes are not supported.
        expect(';');
        return node;
    }

    private void end() { if (index != signature.length()) throw unsupported(); }
    private boolean peek(final char c) { return index < signature.length() && signature.charAt(index) == c; }
    private char next() { if (index >= signature.length()) throw unsupported(); return signature.charAt(index++); }
    private void expect(final char c) { if (next() != c) throw unsupported(); }
    private UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported declaration type: " + signature);
    }
}
