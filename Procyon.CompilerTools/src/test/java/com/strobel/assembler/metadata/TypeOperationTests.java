package com.strobel.assembler.metadata;

import org.junit.Ignore;
import org.junit.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** The operations on types have to give what the Java language specification says of them. */
public class TypeOperationTests {
    private static final MetadataSystem SYSTEM = MetadataSystem.instance();

    @Test
    public void aMultiCatchTypeBehavesAsTheClosestCommonSuperclass() {
        final TypeReference union = UnionType.of(
            type(IllegalArgumentException.class), type(IllegalStateException.class));
        final TypeReference same = UnionType.of(
            type(IllegalArgumentException.class), type(IllegalStateException.class));
        final TypeReference other = UnionType.of(
            type(IllegalArgumentException.class), type(UnsupportedOperationException.class));

        assertTrue(union.isUnionType());
        assertTrue(MetadataHelper.isSubType(union, type(Object.class)));
        assertFalse(MetadataHelper.isSubType(union, type(Error.class)));
        assertTrue(MetadataHelper.isSameType(union, same));
        assertFalse(MetadataHelper.isSameType(union, other));
        assertFalse(MetadataHelper.isSameType(union, type(IllegalStateException.class)));
    }

    @Ignore("Open defect: UnionType dispatches to visitClassType, so the union rules of the visitors never run")
    @Test
    public void aMultiCatchTypeIsASubtypeOfWhatAllItsAlternativesAre() {
        final TypeReference union = UnionType.of(
            type(IllegalArgumentException.class), type(IllegalStateException.class));

        assertTrue(MetadataHelper.isSubType(union, type(RuntimeException.class)));
        assertTrue(MetadataHelper.isSubType(union, type(Exception.class)));
        assertFalse(MetadataHelper.isSubType(union, type(IllegalStateException.class)));
        assertEquals(RuntimeException.class.getName(), name(MetadataHelper.getUpperBound(union)));
    }

    @Test
    public void aTypeIsConvertibleToTheMembersOfAnIntersection() {
        final TypeReference both = new CompoundTypeReference(
            type(Number.class), Arrays.asList(type(Comparable.class), type(Serializable.class)));

        assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(type(Number.class), both));
        assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(type(Serializable.class), both));
        assertEquals(ConversionType.IDENTITY, MetadataHelper.getConversionType(type(Number.class), type(Number.class)));
        assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(both, type(Integer.class)));
    }

    @Test
    public void arraysAreCloneableAndSerializable() {
        final TypeReference array = type(String.class).makeArrayType();

        assertTrue(MetadataHelper.isSubType(array, type(Object.class)));
        assertTrue(MetadataHelper.isSubType(array, type(Cloneable.class)));
        assertTrue(MetadataHelper.isSubType(array, type(Serializable.class)));
        assertTrue(MetadataHelper.isSubType(array, type(Object.class).makeArrayType()));
        assertFalse(MetadataHelper.isSubType(array, type(Number.class).makeArrayType()));
        assertFalse(MetadataHelper.isSubType(array, type(Comparable.class)));
        assertNotNull(MetadataHelper.getSuperType(type(Object.class).makeArrayType()));
        assertEquals(String.class.getName(), name(MetadataHelper.getElementType(array)));
    }

    @Test
    public void substitutesTheArgumentsOfTheOwnerOfAMethod() {
        final TypeReference instance = type(Map.class).makeGenericType(type(String.class), type(Integer.class));
        final MethodReference get = MetadataHelper.asMemberOf(findMethod(type(Map.class).resolve(), "get"), instance);
        final TypeReference value = type(Map.class).resolve().getGenericParameters().get(1);

        assertEquals(Integer.class.getName(), name(MetadataHelper.substituteGenericArguments(value, get)));
        assertSame(value, MetadataHelper.substituteGenericArguments(value, (MethodReference) null));
        assertNull(MetadataHelper.substituteGenericArguments(null, get));
    }

    @Test
    public void relatesGenericListsAsTheLanguageDoes() {
        final TypeReference strings = type(List.class).makeGenericType(type(String.class));
        final TypeReference objects = type(List.class).makeGenericType(type(Object.class));
        final TypeReference anything = type(List.class).makeGenericType(WildcardType.unbounded());
        final TypeReference numbers = type(List.class).makeGenericType(
            WildcardType.makeExtends(type(Number.class)));
        final TypeReference integers = type(ArrayList.class).makeGenericType(type(Integer.class));
        final TypeReference collection = type(Collection.class).makeGenericType(type(Integer.class));

        assertTrue(MetadataHelper.isSubType(strings, anything));
        assertFalse(MetadataHelper.isSubType(strings, objects));
        assertTrue(MetadataHelper.isSubType(integers, numbers));
        assertTrue(MetadataHelper.isSubType(integers, collection));
        assertFalse(MetadataHelper.isSubType(strings, numbers));
        assertTrue(MetadataHelper.isSubType(numbers, anything));
    }

    private static MethodDefinition findMethod(final TypeDefinition type, final String name) {
        for (final MethodDefinition method : type.getDeclaredMethods()) {
            if (name.equals(method.getName())) {
                return method;
            }
        }

        throw new AssertionError(name);
    }

    private static TypeReference type(final Class<?> type) {
        return SYSTEM.lookupType(type.getName().replace('.', '/'));
    }

    private static String name(final TypeReference type) {
        return type.getFullName();
    }
}
