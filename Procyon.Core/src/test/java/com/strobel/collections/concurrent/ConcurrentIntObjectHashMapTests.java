package com.strobel.collections.concurrent;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class ConcurrentIntObjectHashMapTests {
    @Test
    public void supportsEveryStripedLockIndex() {
        for (int index = 0; index < 256; index++) {
            final ConcurrentIntObjectHashMap<String> map = new ConcurrentIntObjectHashMap<>();
            assertNull(map.put(index, "value"));
            assertEquals("value", map.get(index));
            assertArrayEquals(new int[]{index}, map.keys());
            assertEquals("value", map.remove(index));
            assertTrue(map.isEmpty());
        }
    }

    @Test
    public void removesOnlyTheRequestedCollisionChainEntry() {
        final ConcurrentIntObjectHashMap<String> map = new ConcurrentIntObjectHashMap<>(16);
        map.put(1, "tail");
        map.put(17, "middle");
        map.put(33, "head");

        assertEquals("middle", map.remove(17));
        assertNull(map.get(17));
        assertEquals("head", map.get(33));
        assertEquals("tail", map.get(1));
        assertEquals(2, map.size());

        assertFalse(map.remove(1, "wrong"));
        assertTrue(map.remove(33, "head"));
        assertFalse(map.contains(33));
        assertEquals("tail", map.remove(1));
        assertTrue(map.isEmpty());
        assertNull(map.remove(1));
        assertNull(map.get(1));
    }

    @Test
    public void enumeratesAllKeysIncludingCollisionsAndEmptyBuckets() {
        final ConcurrentIntObjectHashMap<String> map = new ConcurrentIntObjectHashMap<>(16);
        assertArrayEquals(new int[0], map.keys());
        map.put(1, "one");
        map.put(17, "seventeen");
        map.put(-1, "negative");
        final int[] keys = map.keys();
        Arrays.sort(keys);
        assertArrayEquals(new int[]{-1, 1, 17}, keys);
        map.clear();
        assertArrayEquals(new int[0], map.keys());
    }

    @Test
    public void preservesMappingsDuringResizing() {
        final ConcurrentIntObjectHashMap<String> map = new ConcurrentIntObjectHashMap<>(2, 0.75f);
        final Map<Integer, String> expected = new HashMap<>();
        for (int index = -64; index < 64; index++) {
            final int key = index * 16;
            final String value = "value" + index;
            assertNull(map.put(key, value));
            expected.put(key, value);
        }

        assertEquals(expected.size(), map.size());
        for (final Map.Entry<Integer, String> entry : expected.entrySet()) {
            assertTrue(map.contains(entry.getKey()));
            assertEquals(entry.getValue(), map.get(entry.getKey()));
        }
        final Map<Integer, String> actual = new HashMap<>();
        for (final IntObjectEntry<String> entry : map.entries()) {
            assertNull(actual.put(entry.key(), entry.value()));
        }
        assertEquals(expected, actual);
        final Set<String> values = new HashSet<>();
        for (final String value : map.elements()) {
            values.add(value);
        }
        assertEquals(new HashSet<>(expected.values()), values);
        map.clear();
        assertTrue(map.isEmpty());
        assertFalse(map.contains(0));
        assertFalse(map.entries().iterator().hasNext());
    }

    @Test
    public void supportsConditionalUpdatesAndIteratorRemoval() {
        final ConcurrentIntObjectHashMap<String> map = new ConcurrentIntObjectHashMap<>();
        assertEquals("first", map.addOrGet(3, "first"));
        assertEquals("first", map.addOrGet(3, "second"));
        assertEquals("first", map.putIfAbsent(3, "third"));
        assertFalse(map.replace(3, "wrong", "second"));
        assertTrue(map.replace(3, "first", "second"));
        assertEquals("second", map.put(3, "third"));
        assertFalse(map.replace(4, "first", "second"));

        final Iterator<IntObjectEntry<String>> entries = map.entries().iterator();
        assertThrows(IllegalStateException.class, entries::remove);
        assertTrue(entries.hasNext());
        assertEquals("third", entries.next().value());
        entries.remove();
        assertTrue(map.isEmpty());
        assertFalse(entries.hasNext());
        assertThrows(IllegalStateException.class, entries::remove);

        map.put(4, "four");
        final Iterator<String> elements = map.elements().iterator();
        assertEquals("four", elements.next());
        elements.remove();
        assertTrue(map.isEmpty());
    }
}
