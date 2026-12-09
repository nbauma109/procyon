package com.strobel.core;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class CoreBasicsCases {
    private CoreBasicsCases() {}

    public static class ArrayCopyRegressionTests {
        @Test
        public void copiesOnlyRequestedReferenceSliceIntoNewArray() {
            final String[] source = {"a", "b", "c"};
            final String[] result = ArrayUtilities.copy(source, 1, null, 0, 1);
            assertArrayEquals(new String[]{"b"}, result);
            assertArrayEquals(new String[0], ArrayUtilities.copy(source, 1, null, 0, 0));
            assertArrayEquals(new String[]{"a", "b", "c"}, source);
        }

        @Test
        public void preservesReferenceTargetWhenGrowingAcrossGap() {
            final String[] target = {"a"};
            assertArrayEquals(new String[]{"a", null, null, "b"},
                              ArrayUtilities.copy(new String[]{"b"}, 0, target, 3, 1));
            assertArrayEquals(new String[]{"a"}, target);
        }

        @Test
        public void growsIntegralTargetsAcrossGap() {
            assertArrayEquals(new byte[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new byte[]{2}, 0, new byte[]{1}, 3, 1));
            assertArrayEquals(new short[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new short[]{2}, 0, new short[]{1}, 3, 1));
            assertArrayEquals(new int[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new int[]{2}, 0, new int[]{1}, 3, 1));
            assertArrayEquals(new long[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new long[]{2}, 0, new long[]{1}, 3, 1));
        }

        @Test
        public void growsBooleanCharacterAndFloatingPointTargetsAcrossGap() {
            assertArrayEquals(new boolean[]{true, false, false, true},
                              ArrayUtilities.copy(new boolean[]{true}, 0, new boolean[]{true}, 3, 1));
            assertArrayEquals(new char[]{'a', 0, 0, 'b'},
                              ArrayUtilities.copy(new char[]{'b'}, 0, new char[]{'a'}, 3, 1));
            assertArrayEquals(new float[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new float[]{2}, 0, new float[]{1}, 3, 1), 0.0f);
            assertArrayEquals(new double[]{1, 0, 0, 2},
                              ArrayUtilities.copy(new double[]{2}, 0, new double[]{1}, 3, 1), 0.0);
        }

        @Test
        public void reusesExistingTargetAndSupportsOverlappingCopy() {
            final int[] target = {1, 2, 3, 4};
            assertSame(target, ArrayUtilities.copy(target, 0, target, 1, 3));
            assertArrayEquals(new int[]{1, 1, 2, 3}, target);
        }

        @Test
        public void copiesPrimitiveSlicesAndPreservesExistingPrefix() {
            assertArrayEquals(new int[]{2}, ArrayUtilities.copy(new int[]{1, 2, 3}, 1, null, 0, 1));
            assertArrayEquals(new int[]{0, 0, 2}, ArrayUtilities.copy(new int[]{1, 2}, 1, null, 2, 1));
            assertArrayEquals(new int[]{7, 8, 2, 3},
                              ArrayUtilities.copy(new int[]{1, 2, 3}, 1, new int[]{7, 8, 9}, 2, 2));
        }

        @Test
        public void removesMultipleDistinctValuesWithoutLosingSurvivors() {
            assertArrayEquals(new String[]{"a", "c", "e"},
                              ArrayUtilities.removeAll(new String[]{"a", "b", "c", "d", "e"}, "b", "d"));
        }
        @Test
        public void removesRepeatedRequestsWithoutRemovingUnrequestedValues() {
            assertArrayEquals(new String[]{"a", "c"},
                              ArrayUtilities.removeAll(new String[]{"a", "b", "c"}, "b", "b"));
            assertArrayEquals(new String[]{"a", "c"},
                              ArrayUtilities.removeAll(new String[]{"a", "b", "b", "c"}, "b", "b"));
            assertArrayEquals(new String[]{"a", "b", "c"},
                              ArrayUtilities.removeAll(new String[]{"a", "b", "b", "c"}, "b"));
        }

        @Test
        public void removesAdjacentAndNullValuesWhilePreservingOrder() {
            assertArrayEquals(new String[]{"a", "d"},
                              ArrayUtilities.removeAll(new String[]{"a", null, "b", "d"}, "b", null));
            assertArrayEquals(new String[0],
                              ArrayUtilities.removeAll(new String[]{"a", "b"}, "b", "a"));
        }
    }

    public static class CloseablesTests {
        private final List<String> closed = new ArrayList<>();

        @Test
        public void aCreatedCloseableRunsItsDelegateOnce() {
            final SafeCloseable closeable = Closeables.create(() -> closed.add("a"));

            closeable.close();
            closeable.close();
            Closeables.empty().close();

            assertEquals(1, closed.size());
            assertThrows(IllegalArgumentException.class, () -> Closeables.create(null));
        }

        @Test
        public void closingPassesOnUncheckedFailuresAndWrapsCheckedOnes() {
            final IllegalStateException unchecked = new IllegalStateException();
            final IOException checked = new IOException();
            final AutoCloseable failsUnchecked = () -> {
                throw unchecked;
            };
            final AutoCloseable failsChecked = () -> {
                throw checked;
            };

            assertSame(unchecked, assertThrows(IllegalStateException.class, () -> Closeables.close(failsUnchecked)));
            assertSame(checked, assertThrows(UndeclaredThrowableException.class, () -> Closeables.close(failsChecked)).getCause());

            final AutoCloseable first = () -> closed.add("a");
            final AutoCloseable second = () -> closed.add("b");

            Closeables.close(first, second);

            assertEquals("[a, b]", closed.toString());
        }

        @Test
        public void tryingToCloseIgnoresFailuresAndMissingValues() {
            final AutoCloseable failing = () -> {
                throw new IOException();
            };
            final AutoCloseable working = () -> closed.add("c");

            Closeables.tryClose((AutoCloseable) null);
            Closeables.tryClose((AutoCloseable[]) null);
            Closeables.tryClose(failing);
            Closeables.tryClose(failing, null, working);

            assertEquals("[c]", closed.toString());
        }

        @Test
        public void escapesTheCharactersAnIdentifierCannotHold() {
            assertEquals("name", StringUtilities.escapeIdentifier("name", false));
            assertEquals("a\\u002db", StringUtilities.escapeIdentifier("a-b", false));
            assertEquals("ab\\u00e9", StringUtilities.escapeIdentifier("ab\u00e9", false));
            assertEquals("ab\u00e9", StringUtilities.escapeIdentifier("ab\u00e9", true));
            assertEquals("", StringUtilities.escapeIdentifier("", true));
        }
    }

    public static class ComparisonContractTests {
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

    public static class ExceptionAndQueueContractTests {
        @Test
        public void preservesRuntimeExceptionsAndWrapsCheckedExceptions() {
            final IllegalArgumentException runtime = new IllegalArgumentException("invalid");
            final IOException checked = new IOException("unavailable");

            assertSame(runtime, ExceptionUtilities.asRuntimeException(runtime));
            assertSame(checked, ExceptionUtilities.asRuntimeException(checked).getCause());
        }

        @Test
        public void unwrapsReflectionWrappersButNotOrdinaryCauses() {
            final IOException cause = new IOException("unavailable");
            final InvocationTargetException wrapper =
                new InvocationTargetException(new UndeclaredThrowableException(cause));
            final IllegalArgumentException ordinary = new IllegalArgumentException(cause);

            assertSame(cause, ExceptionUtilities.unwrap(wrapper));
            assertSame(ordinary, ExceptionUtilities.unwrap(ordinary));
            assertSame(cause, ExceptionUtilities.unwrap(cause));
        }

        @Test
        public void describesExceptionsWithAndWithoutMessages() {
            assertEquals("invalid", ExceptionUtilities.getMessage(new IllegalArgumentException("invalid")));
            assertEquals("IOException was thrown.", ExceptionUtilities.getMessage(new IOException()));
            assertEquals("IOException was thrown.", ExceptionUtilities.getMessage(new IOException(" ")));
            final String trace = ExceptionUtilities.getStackTraceString(new IOException("unavailable"));
            assertTrue(trace.contains("IOException: unavailable"));
            assertTrue(trace.contains("describesExceptionsWithAndWithoutMessages"));
        }

        @Test
        public void rethrowsOriginalExceptions() {
            final IOException checked = new IOException("unavailable");
            final IllegalArgumentException runtime = new IllegalArgumentException("invalid");
            assertSame(checked, assertThrows(IOException.class, () -> ExceptionUtilities.rethrow(checked)));
            assertSame(checked, assertThrows(IOException.class, () -> ExceptionUtilities.rethrowAs(checked)));
            assertSame(runtime, assertThrows(IllegalArgumentException.class, () -> ExceptionUtilities.wrapOrThrow(runtime)));
            assertSame(checked, assertThrows(UndeclaredThrowableException.class, () -> ExceptionUtilities.wrapOrThrow(checked)).getCause());
        }

        @Test
        public void preservesIndependentQueueOrdering() {
            final KeyedQueue<String, Integer> queue = new KeyedQueue<>();
            assertEquals(0, queue.size("missing"));
            assertNull(queue.peek("missing"));
            assertNull(queue.poll("missing"));
            assertTrue(queue.add("first", 1));
            assertTrue(queue.offer("first", 2));
            assertTrue(queue.offer("second", 3));
            assertEquals(2, queue.size("first"));
            assertEquals(Integer.valueOf(1), queue.peek("first"));
            assertEquals(Integer.valueOf(1), queue.poll("first"));
            assertEquals(Integer.valueOf(2), queue.poll("first"));
            assertNull(queue.poll("first"));
            assertEquals(Integer.valueOf(3), queue.peek("second"));
            queue.clear();
            assertEquals(0, queue.size("second"));
            assertNull(queue.poll("second"));
        }
    }

    public static class HashUtilitiesTests {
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
}
