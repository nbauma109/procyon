package com.strobel.collections.concurrent;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ConcurrentMapCases {
    private ConcurrentMapCases() {}

    public static class ConcurrentIntObjectHashMapTests {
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

    public static class ConcurrentWeakIntObjectHashMapTests {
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
}
