package com.strobel.core;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class PredicatesTests {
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
