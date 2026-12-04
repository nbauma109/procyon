package com.strobel.reflection;

import com.strobel.reflection.emit.AnnotationBuilder;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public class LazyInitializationTests {
    @Test
    public void testErasedSignatureIsCreatedOnce() {
        final SignatureType signature = new SignatureType(
            Types.String,
            Type.list(Types.List.makeGenericType(Types.String))
        );
        final SignatureType erased = signature.getErasedSignature();

        assertSame(erased, signature.getErasedSignature());
        assertSame(erased, erased.getErasedSignature());
    }

    @Test
    public void testParameterTypesAreCreatedOnce() {
        final ParameterList parameters = Types.Map.getMethod("put").getParameters();
        final TypeList parameterTypes = parameters.getParameterTypes();

        assertEquals(2, parameterTypes.size());
        assertSame(parameterTypes, parameters.getParameterTypes());
    }

    @Test
    public void testTypeVariableOfGenericParameterIsResolvedOnce() {
        final GenericParameter<?> parameter = (GenericParameter<?>) Types.Map.getGenericTypeParameters().get(0);

        assertEquals("K", parameter.getRawTypeVariable().getName());
        assertSame(parameter.getRawTypeVariable(), parameter.getRawTypeVariable());
        assertSame(Object.class, parameter.getErasedClass());
        assertSame(Object.class, parameter.getErasedClass());
    }

    @Test
    public void testErasedClassOfWildcard() {
        final Type<?> wildcard = Type.makeExtendsWildcard(Types.String);

        assertSame(String.class, wildcard.getErasedClass());
        assertSame(String.class, wildcard.getErasedClass());
    }

    @Test
    public void testSuperTypeOfPrimitiveArraysIsShared() {
        final Type<?> superType = Helper.superType(PrimitiveTypes.Integer.makeArrayType());

        assertNotNull(superType);
        assertSame(superType, Helper.superType(PrimitiveTypes.Long.makeArrayType()));
    }

    @Test
    public void testMembersOfErasedTypeAreCreatedOnce() {
        final Type<?> erased = Types.Map.getErasedType();

        assertSame(erased, Types.Map.getErasedType());
        assertSame(erased.getBaseType(), erased.getBaseType());
        assertSame(erased.getExplicitInterfaces(), erased.getExplicitInterfaces());
        assertSame(erased.getDeclaredTypes(), erased.getDeclaredTypes());
        assertSame(erased.getDeclaredFields(), erased.getDeclaredFields());
        assertSame(erased.getDeclaredMethods(), erased.getDeclaredMethods());
        assertSame(erased.getDeclaredConstructors(), erased.getDeclaredConstructors());
    }

    @Test
    public void testMemberCachesOfRuntimeType() {
        final Type<Integer> type = Types.Integer;
        final RuntimeTypeCache<Integer> cache = new RuntimeTypeCache<>(type);
        final MethodInfo method = type.getMethod("intValue");
        final FieldInfo field = type.getField("MAX_VALUE");

        assertNotNull(cache.getMethod(type, method));
        assertNotNull(cache.getConstructorList(MemberListType.All, null));
        assertNotNull(cache.getField(field));
        assertNotNull(cache.getNestedTypeList(MemberListType.All, null));
        assertNotNull(cache.getInterfaceList(MemberListType.All, null));
    }

    @Test
    public void testAnnotationIsBakedOnce() {
        final AnnotationBuilder<SuppressWarnings> builder = AnnotationBuilder.create(
            Type.of(SuppressWarnings.class),
            new String[] { "unused" }
        );
        final SuppressWarnings annotation = builder.getAnnotation();

        assertEquals("unused", annotation.value()[0]);
        assertSame(annotation, builder.getAnnotation());
    }
}
