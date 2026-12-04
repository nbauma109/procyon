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

import com.strobel.core.LazyInitializer;

/**
 * A type whose base type, interfaces and declared members are derived from another type, each on
 * first access.
 */
@SuppressWarnings("java:S2160") // Type equality does not depend on the lazily derived fields.
abstract class DerivedType<T> extends Type<T> {
    private final LazyInitializer<Type<? super T>> _baseType = new LazyInitializer<Type<? super T>>(CACHE_LOCK) {
        @Override
        @SuppressWarnings("unchecked")
        protected Type<? super T> initialize() {
            final Type<?> source = getBaseTypeSource();

            if (source == null || source == nullType()) {
                return (Type<? super T>) nullType();
            }

            return (Type<? super T>) deriveBaseType(source);
        }
    };

    private final LazyInitializer<TypeList> _interfaces = new LazyInitializer<TypeList>(CACHE_LOCK) {
        @Override
        protected TypeList initialize() {
            return resolveInterfaces();
        }
    };

    private final LazyInitializer<FieldList> _fields = new LazyInitializer<FieldList>(CACHE_LOCK) {
        @Override
        protected FieldList initialize() {
            return resolveFields();
        }
    };

    private final LazyInitializer<ConstructorList> _constructors = new LazyInitializer<ConstructorList>(CACHE_LOCK) {
        @Override
        protected ConstructorList initialize() {
            return resolveConstructors();
        }
    };

    private final LazyInitializer<MethodList> _methods = new LazyInitializer<MethodList>(CACHE_LOCK) {
        @Override
        protected MethodList initialize() {
            return resolveMethods();
        }
    };

    private final LazyInitializer<TypeList> _nestedTypes = new LazyInitializer<TypeList>(CACHE_LOCK) {
        @Override
        protected TypeList initialize() {
            return resolveNestedTypes();
        }
    };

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
    public final Type<? super T> getBaseType() {
        final Type<? super T> baseType = _baseType.get();
        return baseType == nullType() ? null : baseType;
    }


    @Override
    public final TypeList getExplicitInterfaces() {
        return _interfaces.get();
    }

    @Override
    protected final FieldList getDeclaredFields() {
        return _fields.get();
    }

    @Override
    public final ConstructorList getDeclaredConstructors() {
        return _constructors.get();
    }

    @Override
    protected final MethodList getDeclaredMethods() {
        return _methods.get();
    }

    @Override
    protected final TypeList getDeclaredTypes() {
        return _nestedTypes.get();
    }
}
