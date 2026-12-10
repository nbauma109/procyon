package com.strobel.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static com.strobel.core.CollectionUtilities.*;
import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class CollectionHelperCases {
    private CollectionHelperCases() {}

    public static class CollectionUtilitiesTests {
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
            // Two lists seen as iterables are compared deeply, as they always have been.
            assertTrue(sequenceEquals((Iterable<Object>) left, (Iterable<Object>) right));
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

    public static class PredicatesTests {
        @Test
        public void createsElementaryPredicates() {
            assertTrue(Predicates.isNull().test(null));
            assertFalse(Predicates.isNull().test("value"));
            assertFalse(Predicates.nonNull().test(null));
            assertTrue(Predicates.nonNull().test("value"));
            assertTrue(Predicates.alwaysTrue().test(null));
            assertFalse(Predicates.alwaysFalse().test("value"));
            assertTrue(Predicates.instanceOf(Number.class).test(3));
            assertFalse(Predicates.instanceOf(Number.class).test("3"));
        }

        @Test
        public void createsIdentityAndEqualityPredicates() {
            final String value = new String(new char[]{'a'});
            assertTrue(Predicates.isSame(value).test(value));
            assertFalse(Predicates.isSame(value).test("a"));
            assertTrue(Predicates.isEqual(value).test("a"));
            assertFalse(Predicates.isEqual(value).test(null));
            assertTrue(Predicates.isEqual(null).test(null));
        }

        @Test
        public void tracksCollectionAndMapMembership() {
            final List<String> values = new ArrayList<>();
            final Predicate<String> contains = Predicates.contains(values);
            assertFalse(contains.test("a"));
            values.add("a");
            assertTrue(contains.test("a"));
            final Map<String, Integer> map = new HashMap<>();
            final Predicate<String> containsKey = Predicates.containsKey(map);
            assertFalse(containsKey.test("a"));
            map.put("a", null);
            assertTrue(containsKey.test("a"));
        }

        @Test
        public void composesPredicatesAndChecksTruthTables() {
            final Predicate<Integer> positive = value -> value > 0;
            final Predicate<Integer> even = value -> value % 2 == 0;
            final List<Predicate<? super Integer>> components = Arrays.asList(positive, even);
            final List<Predicate<Integer>> conjunctions = Arrays.asList(
                Predicates.and(positive, even), Predicates.and(components),
                Predicates.and(positive, Collections.singletonList(even)),
                Predicates.and(array(positive, even)), Predicates.and(positive, array(even)));
            final List<Predicate<Integer>> disjunctions = Arrays.asList(
                Predicates.or(positive, even), Predicates.or(components),
                Predicates.or(positive, Collections.singletonList(even)),
                Predicates.or(array(positive, even)), Predicates.or(positive, array(even)));
            for (final int value : new int[]{-2, -1, 1, 2}) {
                for (final Predicate<Integer> conjunction : conjunctions) {
                    assertEquals(value > 0 && value % 2 == 0, conjunction.test(value));
                }
                for (final Predicate<Integer> disjunction : disjunctions) {
                    assertEquals(value > 0 || value % 2 == 0, disjunction.test(value));
                }
                assertEquals((value > 0) ^ (value % 2 == 0), Predicates.xor(positive, even).test(value));
                assertEquals(value <= 0, Predicates.negate(positive).test(value));
            }
            assertSame(positive, Predicates.and(positive, positive));
            assertSame(positive, Predicates.or(positive, positive));
            assertFalse(Predicates.xor(positive, positive).test(2));
        }

        @Test
        public void shortCircuitsAndCopiesComponents() {
            final AtomicInteger calls = new AtomicInteger();
            final Predicate<Integer> counted = value -> {
                calls.incrementAndGet();
                return true;
            };
            final Predicate<Integer> no = value -> false;
            final Predicate<Integer> yes = value -> true;
            assertFalse(Predicates.and(no, counted).test(1));
            assertTrue(Predicates.or(yes, counted).test(1));
            assertEquals(0, calls.get());
            assertTrue(Predicates.and(yes, counted).test(1));
            assertEquals(1, calls.get());

            final Predicate<Integer>[] components = array(yes, yes);
            final Predicate<Integer> conjunction = Predicates.and(components);
            components[0] = no;
            assertTrue(conjunction.test(1));
            final List<Predicate<? super Integer>> list = new ArrayList<>();
            list.add(no);
            list.add(yes);
            final Predicate<Integer> disjunction = Predicates.or(list);
            list.clear();
            assertTrue(disjunction.test(1));
        }

        @Test
        public void rejectsEmptyAndNullComponents() {
            final Predicate<Integer>[] empty = array();
            final List<Predicate<? super Integer>> emptyList = Collections.emptyList();
            final Predicate<Integer>[] withNull = array(value -> true, null);
            assertThrows(IllegalArgumentException.class, () -> Predicates.and(empty));
            assertThrows(IllegalArgumentException.class, () -> Predicates.or(empty));
            assertThrows(IllegalArgumentException.class, () -> Predicates.and(emptyList));
            assertThrows(IllegalArgumentException.class, () -> Predicates.or(emptyList));
            assertThrows(NullPointerException.class, () -> Predicates.and(withNull));
            assertThrows(NullPointerException.class, () -> Predicates.or(withNull));
        }


        @Test
        public void shortCircuitsIterableAndArrayCompositions() {
            final AtomicInteger calls = new AtomicInteger();
            final Predicate<Integer> counted = value -> {
                calls.incrementAndGet();
                return true;
            };
            final Predicate<Integer> no = value -> false;
            final Predicate<Integer> yes = value -> true;
            final List<Predicate<? super Integer>> conjunction = Arrays.asList(no, counted);
            final List<Predicate<? super Integer>> disjunction = Arrays.asList(yes, counted);

            assertFalse(Predicates.and(conjunction).test(1));
            assertFalse(Predicates.and(array(no, counted)).test(1));
            assertTrue(Predicates.or(disjunction).test(1));
            assertTrue(Predicates.or(array(yes, counted)).test(1));
            assertEquals(0, calls.get());
        }

        @Test
        public void validatesExplicitFirstPredicateInCompositions() {
            final Predicate<Integer> yes = value -> true;
            final List<Predicate<? super Integer>> components = Collections.singletonList(yes);
            final Predicate<Integer>[] remaining = array(yes);

            assertThrows(NullPointerException.class, () -> Predicates.and(null, components));
            assertThrows(NullPointerException.class, () -> Predicates.or(null, components));
            assertThrows(NullPointerException.class, () -> Predicates.and(null, remaining));
            assertThrows(NullPointerException.class, () -> Predicates.or(null, remaining));
        }

        @SafeVarargs
        private static Predicate<Integer>[] array(final Predicate<Integer>... predicates) {
            return predicates;
        }
    }

    public static class ReadOnlyListTest {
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
            assertThrows(IllegalStateException.class, () -> values.add("other"));
            assertThrows(IllegalStateException.class, () -> values.add(0, "other"));
            assertThrows(IllegalStateException.class, () -> values.addAll(Collections.singletonList("other")));
            assertThrows(IllegalStateException.class, () -> values.addAll(0, Collections.singletonList("other")));
            assertThrows(IllegalStateException.class, () -> values.set(0, "other"));
            assertThrows(IllegalStateException.class, () -> values.remove(0));
            assertThrows(IllegalStateException.class, () -> values.remove("value"));
            assertThrows(IllegalStateException.class, () -> values.removeAll(Collections.singletonList("value")));
            assertThrows(IllegalStateException.class, () -> values.retainAll(Collections.emptyList()));
            assertThrows(IllegalStateException.class, values::clear);

            final ListIterator<String> iterator = values.listIterator();
            assertEquals("value", iterator.next());
            assertThrows(IllegalStateException.class, iterator::remove);
            assertThrows(IllegalStateException.class, () -> iterator.set("other"));
            assertThrows(IllegalStateException.class, () -> iterator.add("other"));
        }
    }
}
