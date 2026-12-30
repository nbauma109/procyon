/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.MethodParametersAttribute;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.ir.attributes.TypeAnnotationsAttribute;
import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.annotations.AnnotationElement;
import com.strobel.assembler.metadata.annotations.AnnotationParameter;
import com.strobel.assembler.metadata.annotations.ArrayAnnotationElement;
import com.strobel.assembler.metadata.annotations.CustomAnnotation;
import com.strobel.assembler.metadata.annotations.EnumAnnotationElement;
import com.strobel.assembler.metadata.annotations.TypeAnnotation;
import com.strobel.core.CollectionUtilities;
import com.strobel.core.StringUtilities;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Puts the type annotations of a declaration on the types which its AST is made of.
 */
final class TypeAnnotationApplier {
    private final AstBuilder _builder;

    TypeAnnotationApplier(final AstBuilder builder) {
        _builder = builder;
    }

    void annotate(final AstType type, final TypeAnnotation annotation) {
        apply(type, annotation, 0);
    }

    /**
     * Follows the type path of an annotation of an array creation: the dimensions which have a length come first, the
     * others are written after them.
     */
    void annotate(final ArrayCreationExpression creation, final TypeAnnotation annotation) {
        final List<Expression> dimensions = toList(creation.getDimensions());
        final List<ArraySpecifier> specifiers = toList(creation.getAdditionalArraySpecifiers());
        final int rank = dimensions.size() + specifiers.size();

        int depth = 0;

        while (depth < rank &&
               depth < annotation.getPathLength() &&
               annotation.getPathKind(depth) == TypeAnnotation.ARRAY_PATH) {
            ++depth;
        }

        if (depth == rank) {
            apply(creation.getType(), annotation, depth);
        }
        else if (depth == annotation.getPathLength()) {
            final Annotation node = _builder.createAnnotation(annotation.getAnnotation());

            if (depth < dimensions.size()) {
                creation.dimensionSpecifier(depth).addChild(node, Roles.ANNOTATION);
            }
            else {
                specifiers.get(depth - dimensions.size()).addChild(node, Roles.ANNOTATION);
            }
        }
    }

    static List<TypeAnnotation> codeAnnotations(final MethodDefinition method) {
        final List<TypeAnnotation> annotations = new ArrayList<>();

        if (method != null) {
            for (final TypeAnnotation annotation : typeAnnotations(method.getSourceAttributes())) {
                if (annotation.getTargetType() >= TypeAnnotation.LOCAL_VARIABLE) {
                    annotations.add(annotation);
                }
            }
        }

        return annotations;
    }

    void annotateField(final FieldDeclaration declaration, final List<SourceAttribute> attributes) {
        for (final TypeAnnotation annotation : typeAnnotations(attributes)) {
            if (annotation.getTargetType() == TypeAnnotation.FIELD) {
                apply(declaration.getReturnType(), annotation, 0);
            }
        }

        removeRepeatedAnnotations(declaration, declaration.getReturnType());
    }

    void annotateType(final TypeDeclaration declaration, final TypeDefinition type) {
        final List<TypeParameterDeclaration> typeParameters = toList(declaration.getTypeParameters());

        for (final TypeAnnotation annotation : typeAnnotations(type.getSourceAttributes())) {
            switch (annotation.getTargetType()) {
                case TypeAnnotation.CLASS_TYPE_PARAMETER:
                    annotateTypeParameter(typeParameters, annotation);
                    break;

                case TypeAnnotation.CLASS_TYPE_PARAMETER_BOUND:
                    annotateBound(typeParameters, type.getGenericParameters(), annotation);
                    break;

                case TypeAnnotation.SUPERTYPE:
                    annotateSupertype(declaration, type, annotation);
                    break;

                default:
                    break;
            }
        }
    }

    void annotateMethod(final EntityDeclaration declaration, final MethodDefinition method) {
        final boolean isConstructor = declaration instanceof ConstructorDeclaration;
        final AstType returnType = isConstructor ? AstType.NULL : declaration.getChildByRole(Roles.TYPE);
        final List<ParameterDeclaration> parameters = toList(declaration.getChildrenByRole(Roles.PARAMETER));
        final List<AstType> thrownTypes = toList(declaration.getChildrenByRole(Roles.THROWN_TYPE));
        final List<TypeParameterDeclaration> typeParameters = toList(declaration.getChildrenByRole(Roles.TYPE_PARAMETER));
        final List<TypeAnnotation> receiverAnnotations = new ArrayList<>();
        final int hiddenParameters = countHiddenParameters(method);

        for (final TypeAnnotation annotation : typeAnnotations(method.getSourceAttributes())) {
            switch (annotation.getTargetType()) {
                case TypeAnnotation.METHOD_TYPE_PARAMETER:
                    annotateTypeParameter(typeParameters, annotation);
                    break;

                case TypeAnnotation.METHOD_TYPE_PARAMETER_BOUND:
                    annotateBound(typeParameters, method.getGenericParameters(), annotation);
                    break;

                case TypeAnnotation.METHOD_RETURN:
                    annotateReturn(declaration, returnType, annotation);
                    break;

                case TypeAnnotation.METHOD_FORMAL_PARAMETER:
                    final int parameterIndex = hiddenParameters + annotation.getIndex();

                    if (parameterIndex < parameters.size()) {
                        apply(parameters.get(parameterIndex).getType(), annotation, 0);
                    }
                    break;

                case TypeAnnotation.THROWS:
                    applyAt(thrownTypes, annotation.getIndex(), annotation);
                    break;

                case TypeAnnotation.METHOD_RECEIVER:
                    receiverAnnotations.add(annotation);
                    break;

                default:
                    break;
            }
        }

        if (!isConstructor) {
            removeRepeatedAnnotations(declaration, returnType);
        }

        for (final ParameterDeclaration parameter : parameters) {
            removeRepeatedAnnotations(parameter, parameter.getType());
        }

        if (!receiverAnnotations.isEmpty()) {
            addReceiver(declaration, method, isConstructor, receiverAnnotations);
        }
    }

    private void annotateReturn(final EntityDeclaration declaration, final AstType returnType, final TypeAnnotation annotation) {
        if (declaration instanceof ConstructorDeclaration) {
            // A constructor has no return type: the annotation is written as one of its declaration.
            addIfAbsent(declaration, _builder.createAnnotation(annotation.getAnnotation()));
        }
        else {
            apply(returnType, annotation, 0);
        }
    }

    private void applyAt(final List<AstType> types, final int index, final TypeAnnotation annotation) {
        if (index < types.size()) {
            apply(types.get(index), annotation, 0);
        }
    }

    private void addReceiver(
        final EntityDeclaration declaration,
        final MethodDefinition method,
        final boolean isConstructor,
        final List<TypeAnnotation> annotations) {

        final TypeDefinition declaringType = method.getDeclaringType();
        final TypeReference receiverType = isConstructor ? declaringType.getDeclaringType() : declaringType;

        if (receiverType == null) {
            return;
        }

        final AstType type = _builder.convertType(receiverType);
        final TypeDefinition resolved = receiverType.resolve();

        if (resolved != null) {
            AstBuilder.addTypeArguments(resolved, type);

            // Left implicit otherwise: a type variable of the method may hide one of the owner's.
            if (type instanceof SimpleType && annotatesAnOwner(annotations, resolved)) {
                writeGenericOwners((SimpleType) type, resolved);
            }
        }

        for (final TypeAnnotation annotation : annotations) {
            apply(type, annotation, 0);
        }

        final String name = isConstructor ? receiverType.getSimpleName() + ".this" : "this";
        final ParameterDeclaration receiver = new ParameterDeclaration(name, type);
        final ParameterDeclaration first = CollectionUtilities.firstOrDefault(declaration.getChildrenByRole(Roles.PARAMETER));

        if (first == null) {
            declaration.addChild(receiver, Roles.PARAMETER);
        }
        else {
            declaration.insertChildBefore(first, receiver, Roles.PARAMETER);
        }
    }

    private static boolean annotatesAnOwner(final List<TypeAnnotation> annotations, final TypeDefinition receiverType) {
        final int enclosingTypes = countEnclosingTypes(receiverType);

        for (final TypeAnnotation annotation : annotations) {
            if (countInnerTypeSteps(annotation, 0) < enclosingTypes) {
                return true;
            }
        }

        return false;
    }

    private static int countInnerTypeSteps(final TypeAnnotation annotation, final int step) {
        int next = step;

        while (next < annotation.getPathLength() && annotation.getPathKind(next) == TypeAnnotation.INNER_TYPE_PATH) {
            ++next;
        }

        return next - step;
    }

    /** A receiver has to name the generic types which it is an inner class of, with their parameters. */
    private static void writeGenericOwners(final SimpleType type, final TypeDefinition receiverType) {
        final List<TypeDefinition> owners = new ArrayList<>();
        TypeDefinition current = receiverType;
        int generic = 0;

        for (int level = countEnclosingTypes(receiverType); level > 0 && current != null; level--) {
            current = current.getDeclaringType().resolve();

            if (current != null) {
                owners.add(current);
                generic = current.hasGenericParameters() ? owners.size() : generic;
            }
        }

        if (generic == 0) {
            return;
        }

        type.setIdentifier(receiverType.getSimpleName());

        SimpleType node = type;

        for (final TypeDefinition owner : owners.subList(0, generic)) {
            final SimpleType ownerNode = new SimpleType(owner.getSimpleName());

            ownerNode.putUserData(Keys.TYPE_REFERENCE, owner);
            AstBuilder.addTypeArguments(owner, ownerNode);
            node.setOwnerType(ownerNode);
            node = ownerNode;
        }
    }

    /**
     * Counts the leading parameters of a constructor which are not declared in the source, such as the outer instance of
     * an inner class: the indexes of the type annotations of the formal parameters do not count them.
     */
    private static int countHiddenParameters(final MethodDefinition method) {
        if (!method.isConstructor()) {
            return 0;
        }

        final List<ParameterDefinition> parameters = method.getParameters();

        if (SourceAttribute.<MethodParametersAttribute>find(AttributeNames.MethodParameters, method.getSourceAttributes()) != null) {
            int count = 0;

            while (count < parameters.size() &&
                   Flags.testAny(parameters.get(count).getFlags(), Flags.SYNTHETIC | Flags.MANDATED)) {
                ++count;
            }

            return count;
        }

        // Without the flags of its parameters, a constructor is known to take them from its class. The flags which the
        // reader derives from the generic signature are not used: it takes the captured variables, which come last, for
        // leading parameters.
        final TypeDefinition type = method.getDeclaringType();

        if (type.isEnum()) {
            return 2;
        }

        final boolean inStaticContext = type.isStatic() ||
                                        type.getDeclaringMethod() instanceof MethodDefinition &&
                                        ((MethodDefinition) type.getDeclaringMethod()).isStatic();

        if (!inStaticContext && !parameters.isEmpty() && type.getDeclaringType() != null &&
            parameters.get(0).getParameterType().getInternalName().equals(type.getDeclaringType().getInternalName())) {

            return 1;
        }

        return 0;
    }

    private void annotateTypeParameter(final List<TypeParameterDeclaration> typeParameters, final TypeAnnotation annotation) {
        if (annotation.getIndex() < typeParameters.size()) {
            typeParameters.get(annotation.getIndex()).getAnnotations().add(_builder.createAnnotation(annotation.getAnnotation()));
        }
    }

    private void annotateBound(
        final List<TypeParameterDeclaration> typeParameters,
        final List<GenericParameter> genericParameters,
        final TypeAnnotation annotation) {

        final int index = annotation.getIndex();

        if (index >= typeParameters.size() || index >= genericParameters.size()) {
            return;
        }

        final TypeParameterDeclaration typeParameter = typeParameters.get(index);
        AstType bound = typeParameter.getExtendsBound();

        if (bound.isNull()) {
            // An annotated bound has to be written even when it is the implicit one.
            bound = _builder.convertType(BuiltinTypes.Object);
            typeParameter.setExtendsBound(bound);
        }

        if (bound instanceof IntersectionType) {
            // The class bound has index 0, whether there is one or not; the interfaces follow.
            final IntersectionType intersection = (IntersectionType) bound;

            if (annotation.getBoundIndex() == 0) {
                apply(intersection.getBaseType(), annotation, 0);
            }
            else {
                final List<AstType> interfaces = toList(intersection.getInterfaces());

                if (annotation.getBoundIndex() <= interfaces.size()) {
                    apply(interfaces.get(annotation.getBoundIndex() - 1), annotation, 0);
                }
            }
        }
        else {
            apply(bound, annotation, 0);
        }
    }

    private void annotateSupertype(final TypeDeclaration declaration, final TypeDefinition type, final TypeAnnotation annotation) {
        if (annotation.getIndex() == TypeAnnotation.SUPERCLASS_INDEX) {
            AstType baseType = declaration.getBaseType();

            if (baseType.isNull()) {
                if (type.isEnum() || type.isInterface()) {
                    return;
                }

                baseType = _builder.convertType(BuiltinTypes.Object);
                declaration.addChild(baseType, Roles.BASE_TYPE);
            }

            apply(baseType, annotation, 0);
        }
        else {
            final List<AstType> interfaces = toList(declaration.getInterfaces());

            if (annotation.getIndex() < interfaces.size()) {
                apply(interfaces.get(annotation.getIndex()), annotation, 0);
            }
        }
    }

    /** Follows the type path of an annotation from the given step, down to the type which it is on. */
    private void apply(final AstType node, final TypeAnnotation annotation, final int step) {
        if (node == null || node.isNull()) {
            return;
        }

        if (node instanceof ComposedType) {
            applyToArrayType((ComposedType) node, annotation, step);
        }
        else if (node instanceof WildcardType) {
            applyToWildcard((WildcardType) node, annotation, step);
        }
        else if (node instanceof SimpleType) {
            applyToSimpleType((SimpleType) node, annotation, step);
        }
    }

    private void applyToArrayType(final ComposedType node, final TypeAnnotation annotation, final int step) {
        final List<ArraySpecifier> specifiers = toList(node.getArraySpecifiers());
        final int length = annotation.getPathLength();

        int depth = 0;

        while (depth < specifiers.size() &&
               step + depth < length &&
               annotation.getPathKind(step + depth) == TypeAnnotation.ARRAY_PATH) {
            ++depth;
        }

        if (depth == specifiers.size()) {
            apply(node.getBaseType(), annotation, step + depth);
        }
        else if (step + depth == length) {
            specifiers.get(depth).addChild(_builder.createAnnotation(annotation.getAnnotation()), Roles.ANNOTATION);
        }
    }

    private void applyToWildcard(final WildcardType node, final TypeAnnotation annotation, final int step) {
        if (step == annotation.getPathLength()) {
            node.addChild(_builder.createAnnotation(annotation.getAnnotation()), Roles.ANNOTATION);
            return;
        }

        if (annotation.getPathKind(step) != TypeAnnotation.WILDCARD_PATH) {
            return;
        }

        AstType bound = node.getExtendsBounds().isEmpty() ? node.getSuperBounds().firstOrNullObject()
                                                          : node.getExtendsBounds().firstOrNullObject();

        if (bound == null || bound.isNull()) {
            // An annotated bound has to be written even when it is the implicit one.
            bound = _builder.convertType(BuiltinTypes.Object);
            node.addChild(bound, Roles.EXTENDS_BOUND);
        }

        apply(bound, annotation, step + 1);
    }

    private void applyToSimpleType(final SimpleType node, final TypeAnnotation annotation, final int step) {
        final int length = annotation.getPathLength();

        final int next = step + countInnerTypeSteps(annotation, step);

        TypeReference type = node.getUserData(Keys.TYPE_REFERENCE);
        SimpleType target = node;

        // The path starts at the outermost type which can be annotated: walk out from the innermost one.
        for (int outward = countEnclosingTypes(type) - (next - step); outward > 0; --outward) {
            type = type.getDeclaringType();
            target = ownerOf(target, type);

            if (target == null) {
                return;
            }
        }

        if (next == length) {
            target.addChild(_builder.createAnnotation(annotation.getAnnotation()), Roles.ANNOTATION);
        }
        else if (annotation.getPathKind(next) == TypeAnnotation.TYPE_ARGUMENT_PATH) {
            final List<AstType> typeArguments = toList(target.getTypeArguments());

            if (annotation.getPathArgument(next) < typeArguments.size()) {
                apply(typeArguments.get(annotation.getPathArgument(next)), annotation, next + 1);
            }
        }
    }

    /** Counts the types around this one which it is an inner class of, rather than a static member. */
    private static int countEnclosingTypes(final TypeReference type) {
        // A type variable is declared by a type, but is not nested in it.
        if (type == null || type.isGenericParameter() || type.isPrimitive()) {
            return 0;
        }

        int count = 0;

        for (TypeDefinition current = type.resolve();
             current != null &&
             current.getDeclaringType() != null &&
             !current.isStatic() && !current.isInterface() && !current.isEnum() && !current.isRecord() &&
             !current.isLocalClass() && !current.isAnonymous();
             current = current.getDeclaringType().resolve()) {

            ++count;
        }

        return count;
    }

    /** Returns the node of the type which encloses another one, writing it out if the name leaves it implicit. */
    private SimpleType ownerOf(final SimpleType node, final TypeReference ownerType) {
        final AstType existing = node.getOwnerType();

        if (!existing.isNull()) {
            return existing instanceof SimpleType ? (SimpleType) existing : null;
        }

        final String name = node.getIdentifier();
        final int delimiter = name.lastIndexOf('.');
        final SimpleType owner = new SimpleType(delimiter < 0 ? ownerType.getSimpleName() : name.substring(0, delimiter));

        owner.putUserData(Keys.TYPE_REFERENCE, ownerType);

        if (delimiter >= 0) {
            node.setIdentifier(name.substring(delimiter + 1));
        }
        else if (ownerType instanceof IGenericInstance) {
            // Only the arguments which the owner is used with: the owner of a raw type stays raw.
            for (final TypeReference typeArgument : ((IGenericInstance) ownerType).getTypeArguments()) {
                owner.getTypeArguments().add(_builder.convertType(typeArgument));
            }
        }

        node.setOwnerType(owner);
        return owner;
    }

    /**
     * The compiler also puts an annotation of a declaration on its type, so only one of the two is written: the one on the
     * type, unless another annotation needs a qualifier before it, which keeps those of the declaration where they are.
     */
    private static void removeRepeatedAnnotations(final EntityDeclaration declaration, final AstType type) {
        final List<Annotation> onType = new ArrayList<>();

        SimpleType first = null;

        for (AstType current = type instanceof ComposedType ? ((ComposedType) type).getBaseType() : type;
             current instanceof SimpleType;
             current = ((SimpleType) current).getOwnerType()) {

            first = (SimpleType) current;
            onType.addAll(toList(first.getChildrenByRole(Roles.ANNOTATION)));
        }

        if (first == null) {
            return;
        }

        final Map<Annotation, Annotation> copies = new LinkedHashMap<>();

        for (final Annotation annotation : toList(declaration.getAnnotations())) {
            final Annotation copy = findCopy(onType, annotation);

            if (copy != null) {
                onType.remove(copy);
                copies.put(annotation, copy);
            }
        }

        if (needsQualifier(declaration, first, copies.values())) {
            copies.values().forEach(Annotation::remove);
            qualify(first);
        }
        else {
            copies.keySet().forEach(Annotation::remove);
        }
    }

    private static Annotation findCopy(final List<Annotation> onType, final Annotation annotation) {
        final String description = describe(annotation);

        for (final Annotation candidate : onType) {
            if (describe(candidate).equals(description)) {
                return candidate;
            }
        }

        return null;
    }

    /**
     * An annotation before the first name of the type of a declaration is also one of the declaration, if it may be: one
     * which is only on the type has to stay after a qualifier.
     */
    private static boolean needsQualifier(
        final EntityDeclaration declaration,
        final SimpleType first,
        final Collection<Annotation> copies) {

        for (final Annotation annotation : first.getChildrenByRole(Roles.ANNOTATION)) {
            if (!copies.contains(annotation) && mayAnnotate(annotation, declaration)) {
                return true;
            }
        }

        return false;
    }

    /** The type and the arguments of an annotation: two which differ in either are written apart. */
    private static String describe(final Annotation annotation) {
        final StringBuilder description = new StringBuilder(nameOf(annotation));

        for (final Expression argument : annotation.getArguments()) {
            description.append(' ').append(argument);
        }

        return description.toString();
    }

    private static boolean mayAnnotate(final Annotation annotation, final EntityDeclaration declaration) {
        final String kind;

        if (declaration instanceof FieldDeclaration) {
            kind = "FIELD";
        }
        else if (declaration instanceof ParameterDeclaration) {
            kind = "PARAMETER";
        }
        else {
            kind = "METHOD";
        }

        final TypeReference reference = annotation.getType().getUserData(Keys.TYPE_REFERENCE);
        final TypeDefinition type = reference != null ? reference.resolve() : null;

        if (type == null) {
            return false;
        }

        for (final CustomAnnotation meta : type.getAnnotations()) {
            if ("java/lang/annotation/Target".equals(meta.getAnnotationType().getInternalName())) {
                for (final AnnotationParameter parameter : meta.getParameters()) {
                    if (names(parameter.getValue(), kind)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static boolean names(final AnnotationElement element, final String constant) {
        if (element instanceof ArrayAnnotationElement) {
            for (final AnnotationElement item : ((ArrayAnnotationElement) element).getElements()) {
                if (names(item, constant)) {
                    return true;
                }
            }

            return false;
        }

        return element instanceof EnumAnnotationElement &&
               constant.equals(((EnumAnnotationElement) element).getEnumConstantName());
    }

    /** Writes the full name of a type, so that its annotations no longer come first. */
    private static void qualify(final SimpleType node) {
        final TypeReference type = node.getUserData(Keys.TYPE_REFERENCE);

        if (type == null || type.isPrimitive() || type.isGenericParameter() || node.getIdentifier().indexOf('.') >= 0) {
            return;
        }

        final StringBuilder name = new StringBuilder(node.getIdentifier());

        TypeReference outermost = type;

        while (outermost.getDeclaringType() != null) {
            outermost = outermost.getDeclaringType();
            name.insert(0, '.').insert(0, outermost.getSimpleName());
        }

        if (!StringUtilities.isNullOrEmpty(outermost.getPackageName())) {
            name.insert(0, '.').insert(0, outermost.getPackageName());
        }

        node.setIdentifier(name.toString());
    }

    private static boolean hasAnnotation(final EntityDeclaration declaration, final String name) {
        for (final Annotation existing : declaration.getAnnotations()) {
            if (nameOf(existing).equals(name)) {
                return true;
            }
        }

        return false;
    }

    private static void addIfAbsent(final EntityDeclaration declaration, final Annotation annotation) {
        if (!hasAnnotation(declaration, nameOf(annotation))) {
            declaration.getAnnotations().add(annotation);
        }
    }

    private static String nameOf(final Annotation annotation) {
        final TypeReference type = annotation.getType().getUserData(Keys.TYPE_REFERENCE);

        return type != null ? type.getInternalName() : annotation.getType().toString();
    }

    private static List<TypeAnnotation> typeAnnotations(final List<SourceAttribute> attributes) {
        final List<TypeAnnotation> annotations = new ArrayList<>();

        for (final SourceAttribute attribute : attributes) {
            if (attribute instanceof TypeAnnotationsAttribute) {
                annotations.addAll(((TypeAnnotationsAttribute) attribute).getAnnotations());
            }
        }

        return annotations;
    }

    private static <T> List<T> toList(final Iterable<T> items) {
        final List<T> list = new ArrayList<>();

        for (final T item : items) {
            list.add(item);
        }

        return list;
    }
}
