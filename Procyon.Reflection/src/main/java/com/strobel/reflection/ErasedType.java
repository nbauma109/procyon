/*
 * ErasedType.java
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
 * @author Mike Strobel
 */
@SuppressWarnings({ "unchecked", "java:S2160" }) // Type equality does not depend on the added fields.
final class ErasedType<T> extends DerivedType<T> {
    static final TypeEraser GenericEraser = new TypeEraser();

    private final Type<?> _originalType;

    ErasedType(final Type<?> baseType) {
        VerifyArgument.notNull(baseType, "baseType");
        _originalType = baseType.isGenericType() ? baseType.getGenericTypeDefinition() : baseType;
    }

    @Override
    Type<?> getBaseTypeSource() {
        return _originalType.getBaseType();
    }

    @Override
    Type<?> deriveBaseType(final Type<?> type) {
        return GenericEraser.visit(type);
    }

    @Override
    TypeList resolveInterfaces() {
        return GenericEraser.visit(_originalType.getExplicitInterfaces());
    }

    private static final TypeMapper<Void> UpperBoundMapper = new TypeMapper<Void>() {
        @Override
        public Type<?> visitCapturedType(final Type<?> type, final Void parameter) {
            return super.visitCapturedType(((ICapturedType)type).getWildcard().getExtendsBound(), parameter);
        }

        @Override
        public Type<?> visitWildcardType(final Type<?> type, final Void parameter) {
            return visit(type.getExtendsBound());
        }

        @Override
        public Type<?> visitTypeParameter(final Type<?> type, final Void parameter) {
            return visit(type.getExtendsBound());
        }

        @Override
        public Type<?> visitArrayType(final Type<?> type, final Void parameter) {
            final Type<?> oldElementType = type.getElementType();
            final Type<?> newElementType = visit(oldElementType);

            if (newElementType != oldElementType) {
                return newElementType.makeArrayType();
            }

            return type;
        }
    };

    @Override
    FieldList resolveFields() {
        return GenericEraser.visit(
            this,
            _originalType.getFields(BindingFlags.All),
            createUpperBindings()
        );
    }

    private TypeBindings createUpperBindings() {
        return TypeBindings.create(
            _originalType.getGenericTypeParameters(),
            UpperBoundMapper.visit(_originalType.getGenericTypeParameters())
        );
    }

    @Override
    ConstructorList resolveConstructors() {
        return GenericEraser.visit(
            this,
            _originalType.getConstructors(BindingFlags.All),
            createUpperBindings()
        );
    }

    @Override
    MethodList resolveMethods() {
        return GenericEraser.visit(
            this,
            _originalType.getMethods(BindingFlags.All),
            createUpperBindings()
        );
    }

    @Override
    TypeList resolveNestedTypes() {
        return GenericEraser.visit(_originalType.getDeclaredTypes());
    }

    @Override
    public String getName() {
        return _originalType.getName();
    }

    @Override
    protected String getClassFullName() {
        return _originalType.getClassFullName();
    }

    @Override
    protected String getClassSimpleName() {
        return _originalType.getClassSimpleName();
    }

    @Override
    public String getFullName() {
        return _originalType.getFullName();
    }

    @Override
    public String getInternalName() {
        return _originalType.getInternalName();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Class<T> getErasedClass() {
        return (Class<T>)_originalType.getErasedClass();
    }

    @NotNull
    @Override
    protected Type<?> getUnderlyingTypeCore() {
        return _originalType;
    }

    @Override
    public Type<?> getGenericTypeDefinition() {
        return _originalType;
    }

    @Override
    public Type<?> getDeclaringType() {
        return _originalType.getDeclaringType();
    }

    @Override
    public boolean isGenericType() {
        return false;
    }

    @Override
    public boolean isRawType() {
        return true;
    }

    @Override
    public TypeBindings getTypeBindings() {
        return TypeBindings.empty();
    }

    @Override
    public int getModifiers() {
        return _originalType.getModifiers();
    }

    @Override
    public boolean isAnnotationPresent(final Class<? extends Annotation> annotationClass) {
        return _originalType.isAnnotationPresent(annotationClass);
    }

    @Override
    public <A extends Annotation> A getAnnotation(final Class<A> annotationClass) {
        return _originalType.getAnnotation(annotationClass);
    }

    @NotNull
    @Override
    public Annotation[] getAnnotations() {
        return _originalType.getAnnotations();
    }

    @NotNull
    @Override
    public Annotation[] getDeclaredAnnotations() {
        return _originalType.getDeclaredAnnotations();
    }

    @Override
    public <P, R> R accept(final TypeVisitor<P, R> typeVisitor, final P parameter) {
        return typeVisitor.visitClassType(this, parameter);
    }
}
