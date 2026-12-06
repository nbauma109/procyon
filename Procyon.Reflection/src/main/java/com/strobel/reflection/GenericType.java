/*
 * GenericType.java
 *
 * Copyright (c) 2012 Mike Strobel
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.reflection;

import com.strobel.annotations.NotNull;
import com.strobel.core.VerifyArgument;

import java.lang.annotation.Annotation;

/**
 * @author strobelm
 */
@SuppressWarnings({ "unchecked", "java:S2160" }) // Type equality does not depend on the added fields.
final class GenericType<T> extends DerivedType<T> {
    private static final String GENERIC_TYPE_DEFINITION_ARGUMENT_NAME = "genericTypeDefinition";

    static final TypeBinder GenericBinder = new TypeBinder();

    private final Type<?> _genericTypeDefinition;
    private final TypeBindings _typeBindings;

    GenericType(final Type<?> genericTypeDefinition, final TypeBindings typeBindings) {
        _genericTypeDefinition = VerifyArgument.notNull(genericTypeDefinition, GENERIC_TYPE_DEFINITION_ARGUMENT_NAME);
        _typeBindings = VerifyArgument.notNull(typeBindings, "typeBindings");
    }

    GenericType(final Type<?> genericTypeDefinition, final TypeList typeArguments) {
        _genericTypeDefinition = VerifyArgument.notNull(genericTypeDefinition, GENERIC_TYPE_DEFINITION_ARGUMENT_NAME);

        _typeBindings = TypeBindings.create(
            genericTypeDefinition.getTypeBindings().getGenericParameters(),
            VerifyArgument.notNull(typeArguments, "typeArguments")
        );
    }

    GenericType(final Type<?> genericTypeDefinition, final Type<?>... typeArguments) {
        _genericTypeDefinition = VerifyArgument.notNull(genericTypeDefinition, GENERIC_TYPE_DEFINITION_ARGUMENT_NAME);

        _typeBindings = TypeBindings.create(
            genericTypeDefinition.getTypeBindings().getGenericParameters(),
            VerifyArgument.notNull(typeArguments, "typeArguments")
        );
    }

    @Override
    Type<?> getBaseTypeSource() {
        return _genericTypeDefinition.getBaseType();
    }

    @Override
    Type<?> deriveBaseType(final Type<?> type) {
        return GenericBinder.visit(type, _typeBindings);
    }

    @Override
    TypeList resolveInterfaces() {
        return GenericBinder.visit(_genericTypeDefinition.getExplicitInterfaces(), _typeBindings);
    }

    @Override
    FieldList resolveFields() {
        return GenericBinder.visit(this, _genericTypeDefinition.getDeclaredFields(), _typeBindings);
    }

    @Override
    ConstructorList resolveConstructors() {
        return GenericBinder.visit(this, _genericTypeDefinition.getDeclaredConstructors(), _typeBindings);
    }

    @Override
    MethodList resolveMethods() {
        return GenericBinder.visit(this, _genericTypeDefinition.getDeclaredMethods(), _typeBindings);
    }

    @Override
    TypeList resolveNestedTypes() {
        return Helper.map(
            _genericTypeDefinition.getDeclaredTypes(),
            new TypeMapping() {
                @Override
                public Type<?> apply(final Type<?> type) {
                    return new RuntimeType<>(GenericType.this, type, _typeBindings);
                }
            }
        );
    }

    @Override
    @SuppressWarnings("unchecked")
    public Class<T> getErasedClass() {
        return (Class<T>)_genericTypeDefinition.getErasedClass();
    }

    @Override
    public Type<?> getGenericTypeDefinition() {
        return _genericTypeDefinition;
    }

    @Override
    public MemberType getMemberType() {
        return MemberType.TypeInfo;
    }

    @Override
    public Type<?> getDeclaringType() {
        return _genericTypeDefinition.getDeclaringType();
    }

    @Override
    public boolean isGenericType() {
        return true;
    }

    @Override
    public TypeBindings getTypeBindings() {
        return _typeBindings;
    }

    @Override
    public int getModifiers() {
        return _genericTypeDefinition.getModifiers();
    }

    @Override
    public boolean isAnnotationPresent(final Class<? extends Annotation> annotationClass) {
        return _genericTypeDefinition.isAnnotationPresent(annotationClass);
    }

    @Override
    public <A extends Annotation> A getAnnotation(final Class<A> annotationClass) {
        return _genericTypeDefinition.getAnnotation(annotationClass);
    }

    @NotNull
    @Override
    public Annotation[] getAnnotations() {
        return _genericTypeDefinition.getAnnotations();
    }

    @NotNull
    @Override
    public Annotation[] getDeclaredAnnotations() {
        return _genericTypeDefinition.getDeclaredAnnotations();
    }

    @Override
    public <P, R> R accept(final TypeVisitor<P, R> typeVisitor, final P parameter) {
        return typeVisitor.visitClassType(this, parameter);
    }
}

