package com.strobel.collections;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class CollectionCases {
    private CollectionCases() {}

    public static class CacheContractTests {
        @Test
        public void replacesOnlyMatchingValuesInStandaloneSatellite() {
            final Cache<String, String> cache = Cache.createSatelliteCache();
            assertTrue(cache.replace("key", null, "first"));
            assertFalse(cache.replace("key", null, "second"));
            assertFalse(cache.replace("key", "wrong", "second"));
            assertEquals("first", cache.get("key"));
            assertTrue(cache.replace("key", "first", "second"));
            assertEquals("second", cache.get("key"));
        }

        @Test
        public void sharesCanonicalValuesThroughParent() {
            final Cache<String, String> parent = Cache.createTopLevelCache();
            final Cache<String, String> first = parent.getSatelliteCache();
            final Cache<String, String> second = parent.getSatelliteCache();
            assertNull(first.get("key"));
            assertEquals("original", first.cache("key", "original"));
            assertEquals("original", second.cache("key", "different"));
            assertTrue(parent.contains("key", "original"));
            assertFalse(second.replace("key", "wrong", "updated"));
            assertTrue(second.replace("key", "original", "updated"));
            assertEquals("updated", parent.get("key"));
            assertEquals("original", first.get("key"));
        }

        @Test
        public void isolatesStandaloneThreadLocalValues() throws Exception {
            final Cache<String, String> cache = Cache.createThreadLocalCache();
            cache.cache("key", "main");

            final FutureTask<String> task = new FutureTask<>(() -> cache.cache("key", "worker"));
            new Thread(task).start();

            assertEquals("worker", task.get(5, TimeUnit.SECONDS));
            assertEquals("main", cache.get("key"));
        }

        @Test
        public void sharesThreadLocalValuesThroughParent() throws Exception {
            final Cache<String, String> parent = Cache.createTopLevelCache();
            final Cache<String, String> cache = Cache.createThreadLocalCache(parent);
            cache.cache("key", "main");

            final FutureTask<String> task = new FutureTask<>(() -> cache.cache("key", "worker"));
            new Thread(task).start();

            assertEquals("main", task.get(5, TimeUnit.SECONDS));
            assertEquals("main", parent.get("key"));
        }
        @Test
        public void retrievesValuesFromParentOnSatelliteMiss() {
            final Cache<String, String> parent = Cache.createTopLevelCache();
            final Cache<String, String> satellite = Cache.createSatelliteCache(parent);
            assertNull(satellite.get("missing"));
            parent.cache("key", "original");

            assertEquals("original", satellite.get("key"));
            assertTrue(parent.replace("key", "original", "updated"));
            assertEquals("original", satellite.get("key"));
            assertEquals("updated", Cache.createSatelliteCache(parent).get("key"));
        }

        @Test
        public void replacesValuesThroughThreadLocalCache() {
            final Cache<String, String> cache = Cache.createThreadLocalCache();
            assertSame(cache.getSatelliteCache(), cache.getSatelliteCache());
            assertTrue(cache.replace("key", null, "original"));
            assertFalse(cache.replace("key", "wrong", "updated"));
            assertTrue(cache.replace("key", "original", "updated"));
            assertEquals("updated", cache.get("key"));
            assertEquals("updated", cache.getSatelliteCache().get("key"));
        }

        @Test
        public void preservesParentValuesWhenReplacementFails() {
            final Cache<String, String> parent = Cache.createTopLevelCache();
            final Cache<String, String> satellite = Cache.createSatelliteCache(parent);
            assertTrue(satellite.replace("key", null, "original"));
            assertFalse(satellite.replace("key", null, "different"));
            assertEquals("original", parent.get("key"));
            assertEquals("original", satellite.get("key"));
            assertSame(satellite, satellite.getSatelliteCache());
        }
    }

    public static class IdentityCacheContractTests {
        @Test
        public void distinguishesEqualKeysInStandaloneSatellite() {
            assertDistinctKeys(Cache.createSatelliteIdentityCache());
        }

        @Test
        public void distinguishesEqualKeysInStandaloneThreadLocalCache() {
            assertDistinctKeys(Cache.createThreadLocalIdentityCache());
        }

        @Test
        public void preservesIdentityThroughSatelliteParent() {
            final Cache<String, String> parent = Cache.createSatelliteIdentityCache();
            assertDistinctKeys(Cache.createSatelliteIdentityCache(parent));
        }

        @Test
        public void preservesIdentityThroughThreadLocalParent() {
            final Cache<String, String> parent = Cache.createSatelliteIdentityCache();
            final Cache<String, String> cache = Cache.createThreadLocalIdentityCache(parent);
            assertDistinctKeys(cache);
            assertSame(cache.getSatelliteCache(), cache.getSatelliteCache());
        }

        private static void assertDistinctKeys(final Cache<String, String> cache) {
            final String first = new String(new char[]{'k'});
            final String second = new String(new char[]{'k'});
            assertEquals(first, second);
            assertNotSame(first, second);
            assertEquals("first", cache.cache(first, "first"));
            assertNull(cache.get(second));
            assertEquals("second", cache.cache(second, "second"));
            assertEquals("first", cache.get(first));
            assertEquals("second", cache.get(second));
            assertFalse(cache.replace(second, "first", "updated"));
            assertTrue(cache.replace(second, "second", "updated"));
            assertEquals("first", cache.get(first));
            assertEquals("updated", cache.get(second));
        }
    }

    public static class ImmutableListTests {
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

    public static class ListBufferTests {
        @Test
        public void keepsElementsInTheOrderTheyWereGiven() {
            final ListBuffer<String> buffer = ListBuffer.of("c");

            assertTrue(buffer.nonEmpty());

            buffer.prepend("b").prepend("a").append("d");
            buffer.appendArray(new String[] { "e", "f" });
            assertTrue(buffer.offer("g"));
            assertTrue(buffer.addAll(Arrays.asList("h", "i")));

            assertEquals(9, buffer.size());
            assertEquals(9, buffer.length());
            assertArrayEquals(new Object[] { "a", "b", "c", "d", "e", "f", "g", "h", "i" }, buffer.toArray());
            assertTrue(buffer.contains("e"));
            assertFalse(buffer.contains("z"));
            assertTrue(buffer.containsAll(Arrays.asList("a", "i")));
            assertFalse(buffer.containsAll(Arrays.asList("a", "z")));
        }

        @Test
        public void leavesAListItHandedOutUnchanged() {
            final ListBuffer<String> buffer = ListBuffer.lb();

            buffer.append("a").append("b");

            final ImmutableList<String> list = buffer.toList();

            buffer.append("c");

            assertArrayEquals(new Object[] { "a", "b" }, list.toArray());
            assertArrayEquals(new Object[] { "a", "b", "c" }, buffer.toArray());

            final ListBuffer<String> copy = new ListBuffer<>();

            copy.appendList(buffer).appendList(list);

            assertArrayEquals(new Object[] { "a", "b", "c", "a", "b" }, copy.toArray());
        }

        @Test
        public void behavesAsAQueueWhichOnlyGivesUpItsHead() {
            final Queue<String> buffer = new ListBuffer<>();

            assertNull(buffer.peek());
            assertNull(buffer.poll());

            buffer.add("a");
            buffer.add("b");

            assertEquals("a", buffer.peek());
            assertEquals("a", buffer.poll());
            assertEquals(1, buffer.size());

            final Iterator<String> iterator = buffer.iterator();

            assertEquals("b", iterator.next());
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
            assertThrows(UnsupportedOperationException.class, iterator::remove);
            assertThrows(UnsupportedOperationException.class, () -> buffer.remove("b"));

            final List<String> second = Arrays.asList("b");

            assertThrows(UnsupportedOperationException.class, () -> buffer.removeAll(second));
            assertThrows(UnsupportedOperationException.class, () -> buffer.retainAll(second));

            buffer.clear();

            assertTrue(buffer.isEmpty());
        }
    }

    public static class SmartListTest {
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
}
