/*
 * DerivedType.java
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

/**
 * A type whose base type, interfaces and declared members are derived from another type, each on
 * first access.
 */
@SuppressWarnings("java:S2160") // Type equality does not depend on the lazily derived fields.
abstract class DerivedType<T> extends Type<T> {
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile Type<? super T> _baseType;
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile TypeList _interfaces;
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile FieldList _fields;
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile ConstructorList _constructors;
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile MethodList _methods;
    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile TypeList _nestedTypes;

    /** The base type of the type this one is derived from. */
    @SuppressWarnings("java:S1452") // As for Type.getBaseType(), the argument is unknown.
    abstract Type<?> getBaseTypeSource();

    @SuppressWarnings("java:S1452") // As for Type.getBaseType(), the argument is unknown.
    abstract Type<?> deriveBaseType(Type<?> source);

    abstract TypeList resolveInterfaces();

    abstract FieldList resolveFields();

    abstract ConstructorList resolveConstructors();

    abstract MethodList resolveMethods();

    abstract TypeList resolveNestedTypes();

    @Override
    @SuppressWarnings("unchecked")
    public final Type<? super T> getBaseType() {
        if (_baseType == null) {
            synchronized (CACHE_LOCK) {
                if (_baseType == null) {
                    final Type<?> source = getBaseTypeSource();

                    if (source == null || source == nullType()) {
                        _baseType = (Type<? super T>) nullType();
                    }
                    else {
                        _baseType = (Type<? super T>) deriveBaseType(source);
                    }
                }
            }
        }
        final Type<? super T> baseType = _baseType;
        return baseType == nullType() ? null : baseType;
    }

    @Override
    public final TypeList getExplicitInterfaces() {
        if (_interfaces == null) {
            synchronized (CACHE_LOCK) {
                if (_interfaces == null) {
                    _interfaces = resolveInterfaces();
                }
            }
        }
        return _interfaces;
    }

    @Override
    protected final FieldList getDeclaredFields() {
        if (_fields == null) {
            synchronized (CACHE_LOCK) {
                if (_fields == null) {
                    _fields = resolveFields();
                }
            }
        }
        return _fields;
    }

    @Override
    public final ConstructorList getDeclaredConstructors() {
        if (_constructors == null) {
            synchronized (CACHE_LOCK) {
                if (_constructors == null) {
                    _constructors = resolveConstructors();
                }
            }
        }
        return _constructors;
    }

    @Override
    protected final MethodList getDeclaredMethods() {
        if (_methods == null) {
            synchronized (CACHE_LOCK) {
                if (_methods == null) {
                    _methods = resolveMethods();
                }
            }
        }
        return _methods;
    }

    @Override
    protected final TypeList getDeclaredTypes() {
        if (_nestedTypes == null) {
            synchronized (CACHE_LOCK) {
                if (_nestedTypes == null) {
                    _nestedTypes = resolveNestedTypes();
                }
            }
        }
        return _nestedTypes;
    }
}
