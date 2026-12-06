package com.strobel.assembler.metadata;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.Assert.*;

public class MetadataHierarchyTests {
    private static TypeReference type(final Class<?> value) {
        return MetadataSystem.instance().lookupType(value.getName().replace('.', '/'));
    }

    @Test
    public void resolvesArrayCovarianceAndPrimitiveArrays() {
        final TypeReference object = type(Object.class);
        final TypeReference string = type(String.class);
        final TypeReference strings = string.makeArrayType();
        final TypeReference objects = object.makeArrayType();
        final TypeReference integers = BuiltinTypes.Integer.makeArrayType();
        assertEquals(0, MetadataHelper.getArrayRank(string));
        assertEquals(1, MetadataHelper.getArrayRank(strings));
        assertEquals(3, MetadataHelper.getArrayRank(strings.makeArrayType().makeArrayType()));
        assertTrue(MetadataHelper.isAssignableFrom(objects, strings));
        assertFalse(MetadataHelper.isAssignableFrom(strings, objects));
        assertFalse(MetadataHelper.isAssignableFrom(objects, integers));
        assertTrue(MetadataHelper.isAssignableFrom(object, integers));
        assertTrue(MetadataHelper.isSameType(string, MetadataHelper.getElementType(strings)));
        assertTrue(MetadataHelper.isSameType(BuiltinTypes.Integer, MetadataHelper.getElementType(integers)));
    }

    @Test
    public void resolvesBoxedPrimitiveTypes() {
        final TypeReference[] primitives = {
            BuiltinTypes.Boolean, BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Character,
            BuiltinTypes.Integer, BuiltinTypes.Long, BuiltinTypes.Float, BuiltinTypes.Double
        };
        final Class<?>[] wrappers = {
            Boolean.class, Byte.class, Short.class, Character.class,
            Integer.class, Long.class, Float.class, Double.class
        };
        for (int index = 0; index < primitives.length; index++) {
            final TypeReference primitive = primitives[index];
            final TypeReference wrapper = type(wrappers[index]);
            assertTrue(MetadataHelper.isPrimitiveBoxType(wrapper));
            assertTrue(MetadataHelper.isSameType(wrapper, MetadataHelper.getBoxedTypeOrSelf(primitive)));
            assertTrue(MetadataHelper.isSameType(primitive, MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(wrapper)));
        }
        final TypeReference string = type(String.class);
        assertFalse(MetadataHelper.isPrimitiveBoxType(string));
        assertSame(string, MetadataHelper.getBoxedTypeOrSelf(string));
        assertSame(string, MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(string));
    }

    @Test
    public void substitutesGenericTypesThroughHierarchy() {
        final TypeReference string = type(String.class);
        final TypeReference list = type(List.class);
        final TypeReference collection = type(Collection.class);
        final TypeReference arrayList = type(ArrayList.class).makeGenericType(string);
        final TypeReference expectedList = list.makeGenericType(string);
        final TypeReference expectedCollection = collection.makeGenericType(string);
        assertTrue(MetadataHelper.isSameType(expectedList, MetadataHelper.asSuper(list, arrayList)));
        assertTrue(MetadataHelper.isSameType(expectedCollection, MetadataHelper.asSuper(collection, arrayList)));
        assertTrue(MetadataHelper.isAssignableFrom(expectedList, arrayList));
        assertFalse(MetadataHelper.isAssignableFrom(list.makeGenericType(type(Integer.class)), arrayList));
        assertTrue(MetadataHelper.isAssignableFrom(list.makeGenericType(WildcardType.unbounded()), arrayList));
        assertTrue(MetadataHelper.isInterface(list));
        assertFalse(MetadataHelper.isInterface(arrayList));
    }

    @Test
    public void resolvesInheritedGenericMethodReturnType() {
        final TypeReference string = type(String.class);
        final TypeReference list = type(List.class).makeGenericType(string);
        final List<MethodReference> methods = MetadataHelper.findMethods(list, method -> "get".equals(method.getName()));
        assertFalse(methods.isEmpty());
        for (final MethodReference method : methods) {
            final MethodReference bound = MetadataHelper.asMemberOf(method, list);
            assertTrue(MetadataHelper.isSameType(string, bound.getReturnType()));
            assertEquals(1, bound.getParameters().size());
            assertTrue(MetadataHelper.isSameType(BuiltinTypes.Integer, bound.getParameters().get(0).getParameterType()));
        }
    }
}
