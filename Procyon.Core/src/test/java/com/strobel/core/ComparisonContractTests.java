package com.strobel.core;

import org.junit.Test;

import static org.junit.Assert.*;

public class ComparisonContractTests {
    @Test
    public void ordersNullsConsistentlyForComparableValues() {
        assertEquals(0, Comparer.compare((String) null, (String) null));
        assertTrue(Comparer.compare((String) null, "value") < 0);
        assertTrue(Comparer.compare("value", (String) null) > 0);
    }

    @Test
    public void selectsMinimumAndMaximumWithNullValues() {
        assertNull(Comparer.min("value", null));
        assertEquals("value", Comparer.max("value", null));
    }

    @Test
    public void reversesComparisonWhenOnlyRightTypeAcceptsLeftType() {
        final Object smaller = new SpecializedValue(1);
        final Object larger = new OrderedValue(2);
        assertTrue(Comparer.compare(smaller, larger) < 0);
        assertTrue(Comparer.compare(larger, smaller) > 0);
    }

    @Test
    public void comparesNestedPrimitiveArraysAndNullElements() {
        final Object[] first = {new int[]{1, 2}, new Object[]{null, new boolean[]{true}}};
        final Object[] second = {new int[]{1, 2}, new Object[]{null, new boolean[]{true}}};
        assertTrue(Comparer.deepEquals(first, second));
        assertFalse(Comparer.deepEquals(first, new Object[]{new long[]{1, 2}, second[1]}));
        assertFalse(Comparer.deepEquals(first, new Object[]{first[0], null}));
        assertFalse(Comparer.deepEquals(new Object[]{null}, new Object[]{"value"}));
    }

    @Test
    public void rejectsIncompatibleComparableTypes() {
        final Object first = "value";
        final Object second = Integer.valueOf(1);
        assertThrows(IllegalArgumentException.class, () -> Comparer.compare(first, second));
    }

    private static class OrderedValue implements Comparable<OrderedValue> {
        private final int value;

        OrderedValue(final int value) {
            this.value = value;
        }

        @Override
        public int compareTo(final OrderedValue other) {
            return Integer.compare(value, other.value);
        }
    }

    private static final class SpecializedValue extends OrderedValue {
        SpecializedValue(final int value) {
            super(value);
        }
    }
}
