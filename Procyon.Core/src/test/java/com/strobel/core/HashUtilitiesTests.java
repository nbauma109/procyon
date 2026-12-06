package com.strobel.core;

import org.junit.Test;

import java.math.BigInteger;
import java.util.Arrays;

import static org.junit.Assert.*;

public class HashUtilitiesTests {
    @Test
    public void hashesPrimitiveArraysLikeJava() {
        final boolean[] booleans = {true, false};
        final byte[] bytes = {-1, 2};
        final short[] shorts = {-3, 4};
        final char[] characters = {'a', 'b'};
        final int[] integers = {5, -6};
        final long[] longs = {7L, Long.MAX_VALUE};
        final float[] floats = {-0.0f, Float.NaN};
        final double[] doubles = {Double.POSITIVE_INFINITY, -0.0d};
        assertEquals(Arrays.hashCode(booleans), HashUtilities.hashCode(booleans));
        assertEquals(Arrays.hashCode(bytes), HashUtilities.hashCode(bytes));
        assertEquals(Arrays.hashCode(shorts), HashUtilities.hashCode(shorts));
        assertEquals(Arrays.hashCode(characters), HashUtilities.hashCode(characters));
        assertEquals(Arrays.hashCode(integers), HashUtilities.hashCode(integers));
        assertEquals(Arrays.hashCode(longs), HashUtilities.hashCode(longs));
        assertEquals(Arrays.hashCode(floats), HashUtilities.hashCode(floats));
        assertEquals(Arrays.hashCode(doubles), HashUtilities.hashCode(doubles));
        assertEquals(HashUtilities.NullHashCode, HashUtilities.hashCode(null));
    }

    @Test
    public void combinesFixedArityHashesConsistently() {
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2}), HashUtilities.combineHashCodes(1, 2));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3}), HashUtilities.combineHashCodes(1, 2, 3));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3, 4}), HashUtilities.combineHashCodes(1, 2, 3, 4));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3, 4, 5}), HashUtilities.combineHashCodes(1, 2, 3, 4, 5));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3, 4, 5, 6}), HashUtilities.combineHashCodes(1, 2, 3, 4, 5, 6));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3, 4, 5, 6, 7}), HashUtilities.combineHashCodes(1, 2, 3, 4, 5, 6, 7));
        assertEquals(HashUtilities.combineHashCodes(new int[]{1, 2, 3, 4, 5, 6, 7, 8}), HashUtilities.combineHashCodes(1, 2, 3, 4, 5, 6, 7, 8));
    }

    @Test
    public void combinesObjectHashesConsistently() {
        final Object first = "first";
        final Object second = null;
        final Object third = new int[]{1, 2};
        final Object fourth = new Object[]{"nested", null};
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second}), HashUtilities.combineHashCodes(first, second));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third}), HashUtilities.combineHashCodes(first, second, third));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third, fourth}), HashUtilities.combineHashCodes(first, second, third, fourth));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third, fourth, first}), HashUtilities.combineHashCodes(first, second, third, fourth, first));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third, fourth, first, second}), HashUtilities.combineHashCodes(first, second, third, fourth, first, second));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third, fourth, first, second, third}), HashUtilities.combineHashCodes(first, second, third, fourth, first, second, third));
        assertEquals(HashUtilities.combineHashCodes(new Object[]{first, second, third, fourth, first, second, third, fourth}), HashUtilities.combineHashCodes(first, second, third, fourth, first, second, third, fourth));
        assertEquals(HashUtilities.combineHashCodes(first, second, third, fourth),
            HashUtilities.hashItems(Arrays.asList(first, second, third, fourth)));
    }

    @Test
    public void classifiesPrimesIncludingNegativeValuesAndOne() {
        for (int candidate = -10; candidate <= 1000; candidate++) {
            final boolean expected = candidate >= 2 && BigInteger.valueOf(candidate).isProbablePrime(100);
            assertEquals("Candidate " + candidate, expected, HashUtilities.isPrime(candidate));
        }
        assertTrue(HashUtilities.isPrime(Integer.MAX_VALUE));
    }

    @Test
    public void choosesPrimeCapacities() {
        for (final int minimum : new int[]{0, 1, 2, 3, 4, 100, 7199370, 10000000}) {
            final int prime = HashUtilities.getPrime(minimum);
            assertTrue(prime >= minimum);
            assertTrue(BigInteger.valueOf(prime).isProbablePrime(100));
        }
        assertEquals(3, HashUtilities.getMinPrime());
        assertEquals(7, HashUtilities.expandPrime(3));
        assertThrows(IllegalArgumentException.class, () -> HashUtilities.getPrime(-1));
    }
}
