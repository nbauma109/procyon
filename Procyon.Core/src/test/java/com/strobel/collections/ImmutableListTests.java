package com.strobel.collections;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.Assert.*;

public class ImmutableListTests {
    @Test
    public void supportsPersistentListOperations() {
        final ImmutableList<String> original = ImmutableList.of("a", "b", "c");
        assertEquals(Arrays.asList("a", "b", "c"), original);
        assertEquals(Arrays.asList("c", "b", "a"), original.reverse());
        assertEquals(Arrays.asList("zero", "a", "b", "c"), original.prepend("zero"));
        assertEquals(Arrays.asList("a", "b", "c", "d"), original.append("d"));
        assertEquals(Arrays.asList("x", "y", "a", "b", "c"), original.prependList(ImmutableList.of("x", "y")));
        assertEquals(Arrays.asList("a", "b", "c", "x", "y"), original.appendList(ImmutableList.of("x", "y")));
        assertSame(original, original.appendList(ImmutableList.empty()));
        assertSame(original, original.prependList(ImmutableList.empty()));
        assertEquals(Arrays.asList("a", "b", "c"), original);
        assertEquals("a/b/c", original.toString("/"));
        assertEquals("a,b,c", original.toString());
    }

    @Test
    public void searchesListsContainingNullElements() {
        final ImmutableList<String> list = ImmutableList.from(new String[]{null, "value", null, "other"});
        final List<String> expected = Arrays.asList(null, "value", null, "other");
        assertTrue(list.contains("value"));
        assertTrue(list.contains(null));
        assertFalse(list.contains("missing"));
        assertEquals(expected.indexOf(null), list.indexOf(null));
        assertEquals(expected.lastIndexOf(null), list.lastIndexOf(null));
        assertEquals(expected.hashCode(), list.hashCode());
        assertEquals(expected, list);
        assertEquals(list, ImmutableList.from(new String[]{null, "value", null, "other"}));
        assertNotEquals(list, ImmutableList.of("value"));
        final Object unrelated = "value";
        assertNotEquals(list, unrelated);
        assertEquals("other", list.last());
    }

    @Test
    public void convertsArraysAndSupportsReadOnlyViews() {
        final ImmutableList<Integer> list = ImmutableList.from(new Integer[]{1, 2, 3, 4, 5});
        assertEquals(5, list.size());
        assertEquals(Integer.valueOf(3), list.get(2));
        assertArrayEquals(new Integer[]{1, 2, 3, 4, 5}, list.toArray(new Integer[0]));
        final Integer[] oversized = new Integer[6];
        assertSame(oversized, list.toArray(oversized));
        assertArrayEquals(new Integer[]{1, 2, 3, 4, 5, null}, oversized);
        assertArrayEquals(new Object[]{1, 2, 3, 4, 5}, list.toArray());
        assertEquals(Arrays.asList(2, 3, 4), list.subList(1, 4));
        assertEquals(Integer.valueOf(2), list.listIterator(1).next());
        assertEquals(Integer.valueOf(1), list.listIterator().next());
        assertSame(list, ImmutableList.convert(Integer.class, list));
        assertThrows(ClassCastException.class, () -> ImmutableList.convert(String.class, list));
        assertThrows(IndexOutOfBoundsException.class, () -> list.get(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> list.get(5));
        assertThrows(IllegalArgumentException.class, () -> list.subList(4, 2));
        assertThrows(UnsupportedOperationException.class, () -> list.add(0, 0));
        assertThrows(UnsupportedOperationException.class, () -> list.set(0, 0));
        assertThrows(UnsupportedOperationException.class, () -> list.remove(0));
        final List<Integer> addition = Collections.singletonList(0);
        assertThrows(UnsupportedOperationException.class, () -> list.addAll(0, addition));
        assertFalse(list.addAll(0, Collections.emptyList()));
    }

    @Test
    public void handlesEmptyAndSingletonLists() {
        final ImmutableList<String> empty = ImmutableList.empty();
        assertTrue(empty.isEmpty());
        assertFalse(empty.nonEmpty());
        assertEquals(0, empty.size());
        assertNull(empty.last());
        assertEquals("", empty.toString());
        assertSame(empty, empty.reverse());
        assertSame(empty, ImmutableList.from((String[]) null));
        final Iterator<String> emptyIterator = empty.iterator();
        assertFalse(emptyIterator.hasNext());
        assertThrows(NoSuchElementException.class, emptyIterator::next);
        final ImmutableList<String> singleton = ImmutableList.of("one");
        assertSame(singleton, singleton.reverse());
        final Iterator<String> iterator = singleton.iterator();
        assertEquals("one", iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertThrows(UnsupportedOperationException.class, iterator::remove);
    }
}
