package com.strobel.assembler.metadata;

import org.junit.Test;

import static com.strobel.assembler.metadata.BuiltinTypes.*;
import static com.strobel.assembler.metadata.ConversionType.*;
import static org.junit.Assert.*;

public class MetadataConversionTests {
    private static final TypeReference[] NUMERIC_TYPES = {Byte, Short, Character, Integer, Long, Float, Double};

    @Test
    public void classifiesPrimitiveNumericConversions() {
        final ConversionType[][] expected = {
            {IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
            {IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
            {EXPLICIT, EXPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
            {IMPLICIT, IMPLICIT, IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT},
            {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT},
            {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT_LOSSY, IMPLICIT_LOSSY, IDENTITY, EXPLICIT},
            {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT_LOSSY, IMPLICIT, IDENTITY}
        };
        for (int target = 0; target < NUMERIC_TYPES.length; target++) {
            for (int source = 0; source < NUMERIC_TYPES.length; source++) {
                final TypeReference targetType = NUMERIC_TYPES[target];
                final TypeReference sourceType = NUMERIC_TYPES[source];
                assertEquals(sourceType + " -> " + targetType, expected[target][source],
                    MetadataHelper.getNumericConversionType(targetType, sourceType));
            }
        }
    }

    @Test
    public void classifiesBoxingAndUnboxingConversions() {
        final TypeReference integer = type("java/lang/Integer");
        final TypeReference longType = type("java/lang/Long");
        final TypeReference string = type("java/lang/String");
        assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(integer, Integer));
        assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(Integer, integer));
        assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(Long, integer));
        assertEquals(EXPLICIT_TO_UNBOXED, MetadataHelper.getNumericConversionType(longType, Integer));
        assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, longType));
        assertEquals(NONE, MetadataHelper.getNumericConversionType(integer, Long));
        assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, string));
        assertEquals(NONE, MetadataHelper.getNumericConversionType(string, Integer));
        assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, Boolean));
        assertTrue(MetadataHelper.hasImplicitNumericConversion(Integer, Byte));
        assertTrue(MetadataHelper.hasImplicitNumericConversion(Double, Float));
        assertTrue(MetadataHelper.hasImplicitNumericConversion(Long, Long));
        assertFalse(MetadataHelper.hasImplicitNumericConversion(Byte, Integer));
        assertFalse(MetadataHelper.hasImplicitNumericConversion(Integer, integer));
        assertFalse(MetadataHelper.hasImplicitNumericConversion(Integer, Boolean));
        assertFalse(MetadataHelper.hasImplicitNumericConversion(Character, Integer));
    }

    @Test
    public void classifiesReferenceAndArrayConversions() {
        final TypeReference string = type("java/lang/String");
        final TypeReference number = type("java/lang/Number");
        final TypeReference integer = type("java/lang/Integer");
        assertEquals(IDENTITY, MetadataHelper.getConversionType(string, string));
        assertEquals(IMPLICIT, MetadataHelper.getConversionType(number, integer));
        assertEquals(EXPLICIT, MetadataHelper.getConversionType(integer, number));
        assertEquals(IMPLICIT, MetadataHelper.getConversionType(Object, string));
        assertEquals(IMPLICIT, MetadataHelper.getConversionType(Object.makeArrayType(), string.makeArrayType()));
        assertEquals(NONE, MetadataHelper.getConversionType(string.makeArrayType(), Integer));
        assertEquals(0, MetadataHelper.getArrayRank(string));
        assertEquals(1, MetadataHelper.getArrayRank(string.makeArrayType()));
        assertEquals(2, MetadataHelper.getArrayRank(string.makeArrayType().makeArrayType()));
        assertTrue(MetadataHelper.isBytecodeCastAssignable(number, integer));
        assertFalse(MetadataHelper.isBytecodeCastAssignable(number, string));
        assertTrue(MetadataHelper.isConvertible(Null, string));
        assertFalse(MetadataHelper.isConvertible(Null, Integer));
    }

    private static TypeReference type(final String internalName) {
        return MetadataSystem.instance().lookupType(internalName);
    }
}
