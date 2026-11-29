package com.strobel.collections;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NoSuchElementException;

import static org.junit.Assert.*;

public class SmartListTest {
    @Test
    public void transitionsBetweenStorageSizes() {
        final SmartList<String> values = new SmartList<>();
        assertTrue(values.isEmpty());
        assertFalse(values.iterator().hasNext());
        assertTrue(values.add("second"));
        assertEquals("second", values.get(0));
        values.add(0, "first");
        values.add("fourth");
        values.add(2, "third");
        assertEquals(Arrays.asList("first", "second", "third", "fourth"), values);
        assertEquals("third", values.set(2, "replacement"));
        assertEquals("second", values.remove(1));
        assertEquals("fourth", values.remove(2));
        assertEquals("replacement", values.remove(1));
        assertEquals("first", values.set(0, "last"));
        assertEquals("last", values.remove(0));
        assertTrue(values.isEmpty());
    }

    @Test
    public void constructsFromCollectionsAndArrays() {
        assertTrue(new SmartList<String>(Collections.emptyList()).isEmpty());
        assertEquals(Collections.singletonList("a"), new SmartList<>("a"));
        assertEquals(Collections.singletonList("a"), new SmartList<>(Collections.singletonList("a")));
        assertEquals(Collections.singletonList("a"), new SmartList<>(Collections.singleton("a")));
        assertEquals(Arrays.asList("a", "b"), new SmartList<>(Arrays.asList("a", "b")));
        assertEquals(Arrays.asList("a", "b"), new SmartList<>("a", "b"));
        assertEquals(Collections.singletonList("a"), new SmartList<>(new String[]{"a"}));
        assertTrue(new SmartList<>(new String[0]).isEmpty());
    }

    @Test
    public void insertsAtBoundariesAndRejectsInvalidIndices() {
        final SmartList<String> values = new SmartList<>();
        values.add(0, "first");
        values.add(1, "second");
        assertEquals(Arrays.asList("first", "second"), values);
        assertThrows(IndexOutOfBoundsException.class, () -> values.get(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> values.get(2));
        assertThrows(IndexOutOfBoundsException.class, () -> values.add(-1, "value"));
        assertThrows(IndexOutOfBoundsException.class, () -> values.add(3, "value"));
        assertThrows(IndexOutOfBoundsException.class, () -> values.set(2, "value"));
        assertThrows(IndexOutOfBoundsException.class, () -> values.remove(2));
    }

    @Test
    public void iteratesAndRemovesSingleton() {
        final SmartList<String> values = new SmartList<>("value");
        final Iterator<String> iterator = values.iterator();
        assertTrue(iterator.hasNext());
        assertEquals("value", iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        iterator.remove();
        assertTrue(values.isEmpty());
    }

    @Test
    public void detectsConcurrentModification() {
        final SmartList<String> values = new SmartList<>("value");
        final Iterator<String> iterator = values.iterator();
        values.add("second");
        assertThrows(ConcurrentModificationException.class, iterator::next);
    }

    @Test
    public void sortsAndCopiesElements() {
        final SmartList<String> values = new SmartList<>("c", "a", "b");
        values.sort(Comparator.naturalOrder());
        assertEquals(Arrays.asList("a", "b", "c"), values);
        assertArrayEquals(new String[]{"a", "b", "c"}, values.toArray(new String[0]));
        final String[] destination = new String[4];
        assertSame(destination, values.toArray(destination));
        assertArrayEquals(new String[]{"a", "b", "c", null}, destination);
        values.trimToSize();
        values.add("d");
        assertEquals(Arrays.asList("a", "b", "c", "d"), values);
        values.clear();
        assertTrue(values.isEmpty());
    }
}
