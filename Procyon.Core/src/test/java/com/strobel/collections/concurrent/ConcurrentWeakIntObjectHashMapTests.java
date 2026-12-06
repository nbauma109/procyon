package com.strobel.collections.concurrent;

import org.junit.Test;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.Assert.*;

public class ConcurrentWeakIntObjectHashMapTests {
    @Test
    public void supportsConditionalUpdatesWithLiveValues() {
        final ConcurrentWeakIntObjectHashMap<String> map = new ConcurrentWeakIntObjectHashMap<>();
        assertTrue(map.isEmpty());
        assertNull(map.get(3));
        assertNull(map.remove(3));
        assertSame("first", map.addOrGet(3, "first"));
        assertSame("first", map.addOrGet(3, "second"));
        assertSame("first", map.putIfAbsent(3, "third"));
        assertTrue(map.contains(3));
        assertFalse(map.replace(3, "wrong", "second"));
        assertTrue(map.replace(3, "first", "second"));
        assertSame("second", map.put(3, "third"));
        assertFalse(map.remove(3, "wrong"));
        assertTrue(map.remove(3, "third"));
        assertFalse(map.contains(3));
        assertTrue(map.isEmpty());
        assertNull(map.putIfAbsent(-1, "negative"));
        assertSame("negative", map.remove(-1));
    }

    @Test
    public void enumeratesLiveMappingsAndClearsTheMap() {
        final ConcurrentWeakIntObjectHashMap<String> map = new ConcurrentWeakIntObjectHashMap<>();
        map.put(1, "one");
        map.put(17, "seventeen");
        map.put(-1, "negative");

        final int[] keys = map.keys();
        Arrays.sort(keys);
        assertArrayEquals(new int[]{-1, 1, 17}, keys);

        final Map<Integer, String> expected = new HashMap<>();
        expected.put(1, "one");
        expected.put(17, "seventeen");
        expected.put(-1, "negative");

        final Map<Integer, String> actual = new HashMap<>();
        final Iterator<IntObjectEntry<String>> iterator = map.entries().iterator();
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        while (iterator.hasNext()) {
            final IntObjectEntry<String> entry = iterator.next();
            assertNull(actual.put(entry.key(), entry.value()));
        }
        assertEquals(expected, actual);
        assertEquals(3, map.size());
        assertThrows(NoSuchElementException.class, iterator::next);

        map.clear();
        assertTrue(map.isEmpty());
        assertArrayEquals(new int[0], map.keys());
        final Iterator<IntObjectEntry<String>> empty = map.entries().iterator();
        assertFalse(empty.hasNext());
    }

    @Test
    public void replacesClearedReferencesBeforeTheyAreEnqueued() {
        final TrackingMap map = new TrackingMap();
        map.put(1, "old");
        map.lastReference.clear();
        assertNull(map.get(1));
        assertSame("new", map.addOrGet(1, "new"));
        assertSame("new", map.get(1));

        map.put(2, "old");
        map.lastReference.clear();
        assertNull(map.putIfAbsent(2, "replacement"));
        assertSame("replacement", map.get(2));
        assertEquals(2, map.size());
    }

    @Test
    public void processesExpiredReferencesWithoutRemovingLiveReplacements() {
        final TrackingMap map = new TrackingMap();
        map.put(1, "expired");
        final Reference<String> expired = map.lastReference;
        map.put(17, "live");
        expired.clear();
        assertTrue(expired.enqueue());
        map.put(33, "trigger");
        assertFalse(map.contains(1));
        assertSame("live", map.get(17));

        map.put(1, "old");
        final Reference<String> stale = map.lastReference;
        map.put(1, "replacement");
        stale.clear();
        assertTrue(stale.enqueue());
        map.put(49, "another");
        assertSame("replacement", map.get(1));
        assertEquals(4, map.size());
    }

    @Test
    public void skipsClearedEntriesDuringIteration() {
        final TrackingMap map = new TrackingMap();
        map.put(1, "expired");
        map.lastReference.clear();
        map.put(17, "live");
        final Iterator<IntObjectEntry<String>> iterator = map.entries().iterator();
        assertTrue(iterator.hasNext());
        final IntObjectEntry<String> entry = iterator.next();
        assertEquals(17, entry.key());
        assertSame("live", entry.value());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    private static final class TrackingMap extends ConcurrentRefValueIntObjectHashMap<String> {
        private final ConcurrentWeakIntObjectHashMap<String> factory = new ConcurrentWeakIntObjectHashMap<>();
        private Reference<String> lastReference;

        @Override
        protected IntReference<String> createReference(final int key, final String value,
                                                        final ReferenceQueue<String> queue) {
            final IntReference<String> reference = factory.createReference(key, value, queue);
            lastReference = (Reference<String>) reference;
            return reference;
        }
    }
}
