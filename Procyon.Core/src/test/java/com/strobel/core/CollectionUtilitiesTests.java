package com.strobel.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.List;
import java.util.ArrayList;

import static com.strobel.core.CollectionUtilities.*;
import static org.junit.Assert.*;

public class CollectionUtilitiesTests {
    private static final List<Integer> VALUES = Arrays.asList(1, 2, 3, 4, 5, 6);

    private static <T> Iterable<T> iterable(final List<T> values) {
        return values::iterator;
    }

    @Test
    public void searchesByIdentityAndEquality() {
        final String first = new String(new char[]{'a'});
        final String second = new String(new char[]{'a'});
        final List<String> values = Arrays.asList(first, second, null);
        assertEquals(0, indexOf(values, second));
        assertEquals(0, indexOf(iterable(values), second));
        assertEquals(1, indexOfByIdentity(values, second));
        assertEquals(1, indexOfByIdentity(iterable(values), second));
        assertEquals(-1, indexOfByIdentity(iterable(values), "a"));
        assertEquals(-1, indexOfByIdentity(values, "a"));
        assertEquals(-1, indexOf(iterable(values), "missing"));
        assertTrue(contains(iterable(values), null));
        assertFalse(contains(iterable(values), "missing"));
        assertEquals(2, firstIndexWhere(VALUES, value -> value > 2));
        assertEquals(4, lastIndexWhere(VALUES, value -> value % 2 != 0));
        assertEquals(-1, lastIndexWhere(VALUES, value -> value > 6));
    }

    @Test
    public void retrievesElementsFromListsAndGeneralIterables() {
        final Iterable<Integer> values = iterable(VALUES);
        assertEquals(Integer.valueOf(3), get(values, 2));
        assertEquals(Integer.valueOf(3), get(VALUES, 2));
        assertNull(getOrDefault(values, 6));
        assertNull(getOrDefault(VALUES, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> get(values, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> get(VALUES, -1));
        assertEquals(Integer.valueOf(1), first(values));
        assertEquals(Integer.valueOf(6), last(values));
        assertEquals(Integer.valueOf(4), first(values, value -> value > 3));
        assertEquals(Integer.valueOf(5), last(values, value -> value % 2 != 0));
        assertNull(firstOrDefault(values, value -> value > 6));
        assertNull(lastOrDefault(values, value -> value > 6));
        assertThrows(IllegalArgumentException.class, () -> first(values, value -> value > 6));
        assertThrows(IllegalArgumentException.class, () -> last(values, value -> value > 6));
    }

    @Test
    public void distinguishesEmptySingleAndMultipleElements() {
        final List<Integer> empty = Collections.emptyList();
        final List<Integer> singleton = Collections.singletonList(7);
        assertNull(singleOrDefault(empty));
        assertNull(singleOrDefault(iterable(empty)));
        assertEquals(Integer.valueOf(7), single(singleton));
        assertEquals(Integer.valueOf(7), single(iterable(singleton)));
        assertEquals(Integer.valueOf(7), singleOrDefault(singleton));
        assertEquals(Integer.valueOf(7), singleOrDefault(iterable(singleton)));
        assertThrows(IllegalArgumentException.class, () -> single(empty));
        final Iterable<Integer> emptyIterable = iterable(empty);
        final Iterable<Integer> multipleElements = iterable(VALUES);
        assertThrows(IllegalArgumentException.class, () -> single(emptyIterable));
        assertThrows(IllegalArgumentException.class, () -> single(VALUES));
        assertThrows(IllegalArgumentException.class, () -> single(multipleElements));
        assertThrows(IllegalArgumentException.class, () -> singleOrDefault(VALUES));
        assertThrows(IllegalArgumentException.class, () -> singleOrDefault(multipleElements));
        assertThrows(IllegalArgumentException.class, () -> first(emptyIterable));
        assertThrows(IllegalArgumentException.class, () -> last(emptyIterable));
        assertNull(firstOrDefault(iterable(empty)));
        assertNull(lastOrDefault(iterable(empty)));
    }

    @Test
    public void supportsRepeatableLazyIteration() {
        assertSequence(Arrays.asList(3, 4, 5, 6), skip(VALUES, 2));
        assertSequence(Collections.emptyList(), skip(VALUES, 10));
        assertSequence(Arrays.asList(4, 5, 6), skipWhile(VALUES, value -> value < 4));
        assertSequence(Collections.emptyList(), skipWhile(VALUES, value -> true));
        assertSequence(Arrays.asList(1, 2, 3), take(VALUES, 3));
        assertSequence(VALUES, take(VALUES, 10));
        assertSequence(Collections.emptyList(), take(VALUES, 0));
        assertSequence(Arrays.asList(1, 2, 3), takeWhile(VALUES, value -> value < 4));
        assertSequence(Collections.emptyList(), takeWhile(VALUES, value -> false));
        assertSequence(VALUES, takeWhile(VALUES, value -> true));
        assertSequence(Arrays.asList(4, 6), where(where(VALUES, value -> value % 2 == 0), value -> value > 2));
        assertSequence(Arrays.asList("4", "6"), select(select(where(Arrays.asList(5, 7), value -> value > 4),
            value -> value - 1), String::valueOf));
        assertSequence(Arrays.asList("2", "4", "6"), where(select(VALUES, String::valueOf), value -> Integer.parseInt(value) % 2 == 0));
        assertSequence(Arrays.asList("a", "b"), ofType(Arrays.asList("a", 1, null, "b"), String.class));
    }

    @Test
    public void materializesSequencesAndComparesNestedValues() {
        assertEquals(VALUES, toList(Collections.enumeration(VALUES)));
        assertEquals(Collections.emptyList(), toList(Collections.enumeration(Collections.emptyList())));
        assertEquals(VALUES, toList(iterable(VALUES)));
        assertArrayEquals(new Integer[]{1, 2, 3, 4, 5, 6}, toArray(Integer.class, VALUES));
        assertArrayEquals(new Integer[]{1, 2, 3, 4}, toArray(Integer.class, take(VALUES, 4)));
        assertArrayEquals(new Integer[0], toArray(Integer.class, Collections.emptyList()));
        final List<Object> left = Arrays.asList("value", Arrays.asList(1, null), new int[]{2, 3});
        final List<Object> right = Arrays.asList("value", Arrays.asList(1, null), new int[]{2, 3});
        assertTrue(sequenceDeepEquals(left, right));
        assertTrue(sequenceDeepEquals(iterable(left), iterable(right)));
        assertFalse(sequenceEquals(left, right));
        assertFalse(sequenceEquals((Iterable<Object>) left, (Iterable<Object>) right));
        assertFalse(sequenceEquals(iterable(left), iterable(right)));
        assertTrue(sequenceEquals(VALUES, new ArrayList<>(VALUES)));
        assertTrue(sequenceEquals(iterable(VALUES), iterable(new ArrayList<>(VALUES))));
        assertFalse(sequenceEquals(iterable(VALUES), iterable(Collections.singletonList(1))));
        assertFalse(sequenceDeepEquals(iterable(Collections.singletonList(1)), iterable(VALUES)));
        assertFalse(sequenceDeepEquals(left, Arrays.asList("value", Arrays.asList(2, null), new int[]{2, 3})));
        assertEquals(CollectionUtilities.hashCode(left.subList(0, 2)),
                     CollectionUtilities.hashCode(iterable(right.subList(0, 2))));
    }

    @Test
    public void nextAfterExhaustionThrowsNoSuchElementException() {
        final Iterator<Integer> iterator = take(VALUES, 1).iterator();
        assertEquals(Integer.valueOf(1), iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    private static <T> void assertSequence(final List<T> expected, final Iterable<T> actual) {
        assertEquals(expected, toList(actual));
        assertEquals(expected, toList(actual));
        final Iterator<T> iterator = actual.iterator();
        for (final T value : expected) {
            assertTrue(iterator.hasNext());
            assertTrue(iterator.hasNext());
            assertEquals(value, iterator.next());
        }
        assertFalse(iterator.hasNext());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertThrows(UnsupportedOperationException.class, iterator::remove);
    }
}
