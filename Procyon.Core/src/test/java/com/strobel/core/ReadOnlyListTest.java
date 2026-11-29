package com.strobel.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;

import static org.junit.Assert.*;

public class ReadOnlyListTest {
    @Test
    public void copiesInputAndSupportsSearch() {
        final String[] source = {"first", null, "first"};
        final ReadOnlyList<String> values = new ReadOnlyList<>(source);
        source[0] = "changed";

        assertEquals(3, values.size());
        assertFalse(values.isEmpty());
        assertEquals("first", values.get(0));
        assertTrue(values.contains(null));
        assertFalse(values.contains("missing"));
        assertEquals(0, values.indexOf("first"));
        assertEquals(2, values.lastIndexOf("first"));
        assertEquals(1, values.indexOf(null));
        assertEquals(1, values.lastIndexOf(null));
        assertEquals(-1, values.lastIndexOf("missing"));
        final List<String> collection = values;
        assertTrue(collection.containsAll(Arrays.asList("first", null)));
        assertFalse(collection.containsAll(Collections.singletonList("missing")));
        final IReadOnlyList<String> readOnly = values;
        assertTrue(readOnly.containsAll(Arrays.asList("first", null)));
        assertFalse(readOnly.containsAll(Collections.singletonList("missing")));
        assertArrayEquals(new String[]{"first", null, "first"}, values.toArray());
        assertEquals("[first, null, first]", values.toString());
    }

    @Test
    public void copiesIntoArraysOfDifferentSizes() {
        final ReadOnlyList<String> values = new ReadOnlyList<>(String.class, Arrays.asList("first", "second"));
        assertArrayEquals(new String[]{"first", "second"}, values.toArray(new String[0]));
        final String[] destination = {"old", "old", "old"};
        assertSame(destination, values.toArray(destination));
        assertArrayEquals(new String[]{"first", "second", null}, destination);
        assertEquals(values, new ReadOnlyList<>("first", "second"));
        assertEquals(values.hashCode(), new ReadOnlyList<>("first", "second").hashCode());
        assertNotEquals(values, new ReadOnlyList<>("second", "first"));
        assertNotEquals(values, null);
    }

    @Test
    public void supportsEmptyListsAndSlices() {
        final ReadOnlyList<String> empty = ReadOnlyList.emptyList();
        assertTrue(empty.isEmpty());
        assertFalse(empty.iterator().hasNext());
        assertEquals("[]", empty.toString());

        final ReadOnlyList<String> values = new ReadOnlyList<>("first", "second", "third");
        assertArrayEquals(new String[]{"first", "second"}, values.subList(0, 2).toArray());
        assertArrayEquals(new String[]{"second"}, new ReadOnlyList<>(new String[]{"first", "second"}, 1, 1).toArray());
        assertThrows(IndexOutOfBoundsException.class, () -> values.subList(-1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> values.subList(0, 4));
        assertThrows(IllegalArgumentException.class, () -> values.subList(2, 1));
    }

    @Test
    public void rejectsMutations() {
        final List<String> values = new ReadOnlyList<>("value");
        assertThrows(UnsupportedOperationException.class, () -> values.add("other"));
        assertThrows(UnsupportedOperationException.class, () -> values.add(0, "other"));
        assertThrows(UnsupportedOperationException.class, () -> values.addAll(Collections.singletonList("other")));
        assertThrows(UnsupportedOperationException.class, () -> values.addAll(0, Collections.singletonList("other")));
        assertThrows(UnsupportedOperationException.class, () -> values.set(0, "other"));
        assertThrows(UnsupportedOperationException.class, () -> values.remove(0));
        assertThrows(UnsupportedOperationException.class, () -> values.remove("value"));
        assertThrows(UnsupportedOperationException.class, () -> values.removeAll(Collections.singletonList("value")));
        assertThrows(UnsupportedOperationException.class, () -> values.retainAll(Collections.emptyList()));
        assertThrows(UnsupportedOperationException.class, values::clear);

        final ListIterator<String> iterator = values.listIterator();
        assertEquals("value", iterator.next());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, () -> iterator.set("other"));
        assertThrows(UnsupportedOperationException.class, () -> iterator.add("other"));
    }
}
