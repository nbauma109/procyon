package com.strobel.assembler.metadata;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ArrayCommonSuperTypeTests {
    @Test
    public void arraysOfDifferentPrimitivesOnlyShareObject() {
        final TypeReference ints = BuiltinTypes.Integer.makeArrayType();
        final TypeReference longs = BuiltinTypes.Long.makeArrayType();

        assertEquals(BuiltinTypes.Object, MetadataHelper.findCommonSuperType(ints, longs));
        assertEquals(ints, MetadataHelper.findCommonSuperType(ints, BuiltinTypes.Integer.makeArrayType()));
    }

    @Test
    public void arraysOfArraysOfDifferentPrimitivesShareAnArrayOfObject() {
        final TypeReference ints = BuiltinTypes.Integer.makeArrayType().makeArrayType();
        final TypeReference longs = BuiltinTypes.Long.makeArrayType().makeArrayType();
        final TypeReference common = MetadataHelper.findCommonSuperType(ints, longs);

        // Each of them is an array of arrays, which are objects: the result must be an array to index it.
        assertTrue(common.toString(), common.isArray());
        assertEquals(BuiltinTypes.Object, common.getElementType());
        assertTrue(MetadataHelper.isAssignableFrom(common, ints));
        assertTrue(MetadataHelper.isAssignableFrom(common, longs));
    }
}
