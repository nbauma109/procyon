package com.strobel.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

import static org.junit.Assert.*;

public class VerifyArgumentTest {
    @Test
    public void validatesArrayContentsAndRanges() {
        final String[] values = {"first", "second"};
        final String[] nullable = {"first", null};

        assertSame(values, VerifyArgument.notEmpty(values, "values"));
        assertSame(values, VerifyArgument.noNullElements(values, "values"));
        assertSame(values, VerifyArgument.noNullElementsAndNotEmpty(values, "values"));
        assertSame(nullable, VerifyArgument.noNullElements(nullable, 0, 1, "values"));
        assertSame(nullable, VerifyArgument.noNullElementsAndNotEmpty(nullable, 0, 1, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(new String[0], "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, 1, 1, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, 1, 1, "values"));
    }

    @Test
    public void validatesRandomAccessAndSequentialCollections() {
        final List<String> values = Arrays.asList("first", "second");
        final List<String> nullable = Arrays.asList("first", null);

        assertSame(values, VerifyArgument.notEmpty(values, "values"));
        assertSame(values, VerifyArgument.noNullElements(values, "values"));
        assertSame(values, VerifyArgument.noNullElementsAndNotEmpty(values, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(Collections.emptyList(), "values"));

        final List<String> sequential = new LinkedList<>(values);
        final List<String> sequentialNullable = new LinkedList<>(nullable);
        assertSame(sequential, VerifyArgument.noNullElements(sequential, "values"));
        assertSame(sequential, VerifyArgument.noNullElementsAndNotEmpty(sequential, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(sequentialNullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(sequentialNullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(new LinkedList<>(), "values"));
    }

    @Test
    public void validatesIterableEmptiness() {
        final Iterable<String> values = Collections.singletonList("value")::iterator;
        final Iterable<String> empty = Collections.<String>emptyList()::iterator;

        assertSame(values, VerifyArgument.notEmpty(values, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(empty, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(Collections.emptyList(), "values"));
    }

    @Test
    public void validatesTypesAndElementRanges() {
        final Object[] values = {"value"};
        final Object[] nullable = {"value", null};

        assertSame(values, VerifyArgument.elementsOfType(String.class, values, "values"));
        assertSame(nullable, VerifyArgument.elementsOfTypeOrNull(Object.class, nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfType(Integer.class, values, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfType(String.class, nullable, "values"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfTypeOrNull(null, values, "values"));
    }

    @Test
    public void validatesRangeBoundaries() {
        assertEquals(3, VerifyArgument.validElementRange(5, 1, 4));
        assertEquals(0, VerifyArgument.validElementRange(5, 5, 5));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, -1, 2));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, 1, 6));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, 3, 2));
    }

    @Test
    public void validatesStrings() {
        assertEquals("value", VerifyArgument.notNullOrEmpty("value", "text"));
        assertEquals("value", VerifyArgument.notNullOrWhitespace("value", "text"));
        assertEquals("value", VerifyArgument.notBlank("value", "text"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNullOrEmpty("", "text"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNullOrWhitespace("  ", "text"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notBlank(null, "text"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNull(null, "text"));
    }

    @Test
    public void validatesIntegerBoundaries() {
        assertEquals(-1, VerifyArgument.isNonZero(-1, "value"));
        assertEquals(1, VerifyArgument.isPositive(1, "value"));
        assertEquals(0, VerifyArgument.isNonNegative(0, "value"));
        assertEquals(-1, VerifyArgument.isNegative(-1, "value"));
        assertEquals(1, VerifyArgument.inRange(1, 3, 1, "value"));
        assertEquals(3, VerifyArgument.inRange(1, 3, 3, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonZero(0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isPositive(0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonNegative(-1, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNegative(0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(3, 1, 2, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1, 3, 0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1, 3, 4, "value"));
    }

    @Test
    public void validatesFloatingPointBoundaries() {
        assertEquals(-1.0, VerifyArgument.isNonZero(-1.0, "value"), 0.0);
        assertEquals(1.0, VerifyArgument.isPositive(1.0, "value"), 0.0);
        assertEquals(0.0, VerifyArgument.isNonNegative(0.0, "value"), 0.0);
        assertEquals(-1.0, VerifyArgument.isNegative(-1.0, "value"), 0.0);
        assertEquals(2.0, VerifyArgument.inRange(1.0, 3.0, 2.0, "value"), 0.0);
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonZero(-0.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isPositive(0.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonNegative(-1.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNegative(0.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(Double.NaN, 3.0, 2.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, Double.NaN, 2.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(3.0, 1.0, 2.0, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, 3.0, Double.NaN, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, 3.0, 4.0, "value"));
    }

    @Test
    public void validatesPrimitiveAndReferenceTypes() {
        assertEquals(Boolean.TRUE, VerifyArgument.instanceOf(boolean.class, true, "value"));
        assertEquals(Character.valueOf('a'), VerifyArgument.instanceOf(char.class, 'a', "value"));
        assertEquals(Byte.valueOf((byte) 1), VerifyArgument.instanceOf(byte.class, (byte) 1, "value"));
        assertEquals(Short.valueOf((short) 1), VerifyArgument.instanceOf(short.class, (short) 1, "value"));
        assertEquals(Integer.valueOf(1), VerifyArgument.instanceOf(int.class, 1, "value"));
        assertEquals(Long.valueOf(1), VerifyArgument.instanceOf(long.class, 1L, "value"));
        assertEquals(Float.valueOf(1), VerifyArgument.instanceOf(float.class, 1.0f, "value"));
        assertEquals(Double.valueOf(1), VerifyArgument.instanceOf(double.class, 1.0, "value"));
        assertEquals("value", VerifyArgument.instanceOf(String.class, "value", "value"));
        assertNull(VerifyArgument.notInstanceOf(String.class, null, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.instanceOf(String.class, 1, "value"));
        assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notInstanceOf(String.class, "value", "value"));
    }
}
