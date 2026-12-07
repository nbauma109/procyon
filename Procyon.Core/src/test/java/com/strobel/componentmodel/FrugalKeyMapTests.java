package com.strobel.componentmodel;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class FrugalKeyMapTests {
    @Test
    public void preservesBothSurvivingKeysWhenShrinkingFromThreeEntries() {
        reserveInitialKeyIdentifiers();
        final Key<String> first = Key.create("first");
        final Key<String> second = Key.create("second");
        final Key<String> third = Key.create("third");
        final FrugalKeyMap original = FrugalKeyMap.EMPTY
            .plus(first, "one").plus(second, "two").plus(third, "three");

        assertSurvivors(original.minus(first), first, second, "two", third, "three");
        assertSurvivors(original.minus(second), second, first, "one", third, "three");
        assertSurvivors(original.minus(third), third, first, "one", second, "two");
        assertEquals("one", original.get(first));
        assertEquals("two", original.get(second));
        assertEquals("three", original.get(third));
    }

    @Test
    public void preservesUserDataAfterRemovingOneOfThreeKeys() {
        reserveInitialKeyIdentifiers();
        final Key<String> first = Key.create("first");
        final Key<String> second = Key.create("second");
        final Key<String> third = Key.create("third");
        final UserDataStoreBase store = new UserDataStoreBase();
        store.putUserData(first, "one");
        store.putUserData(second, "two");
        store.putUserData(third, "three");
        final UserDataStoreBase copy = store.clone();

        store.putUserData(first, null);
        assertNull(store.getUserData(first));
        assertEquals("two", store.getUserData(second));
        assertEquals("three", store.getUserData(third));
        assertEquals("one", copy.getUserData(first));
        assertEquals("two", copy.getUserData(second));
        assertEquals("three", copy.getUserData(third));
    }

    @Test
    public void preservesMappingsAcrossGrowingAndShrinkingRepresentations() {
        reserveInitialKeyIdentifiers();
        final List<Key<Integer>> keys = new ArrayList<>();
        FrugalKeyMap map = FrugalKeyMap.EMPTY;
        for (int index = 0; index < 12; index++) {
            final Key<Integer> key = Key.create("key" + index);
            keys.add(key);
            map = map.plus(key, index);
        }
        final FrugalKeyMap original = map;
        for (int index = 11; index >= 0; index--) {
            assertEquals(Integer.valueOf(index), map.get(keys.get(index)));
            map = map.minus(keys.get(index));
            assertNull(map.get(keys.get(index)));
            for (int remaining = 0; remaining < index; remaining++) {
                assertEquals(Integer.valueOf(remaining), map.get(keys.get(remaining)));
            }
        }
        assertSame(FrugalKeyMap.EMPTY, map);
        for (int index = 0; index < keys.size(); index++) {
            assertEquals(Integer.valueOf(index), original.get(keys.get(index)));
        }
    }

    @Test
    public void updatesSinglePairAndArrayMapsWithoutMutatingPriorVersions() {
        final Key<String> first = Key.create("first");
        final Key<String> second = Key.create("second");
        final Key<String> third = Key.create("third");
        final Key<String> absent = Key.create("absent");
        final FrugalKeyMap single = FrugalKeyMap.EMPTY.plus(first, "one");
        final FrugalKeyMap pair = single.plus(second, "two");
        final FrugalKeyMap array = pair.plus(third, "three");

        assertEquals("new", single.plus(first, "new").get(first));
        assertEquals("new", pair.plus(first, "new").get(first));
        assertEquals("new", pair.plus(second, "new").get(second));
        assertEquals("new", array.plus(second, "new").get(second));
        assertSame(array, array.plus(second, "two"));
        assertSame(single, single.minus(absent));
        assertSame(pair, pair.minus(absent));
        assertSame(array, array.minus(absent));
        assertNull(array.get(absent));
        assertEquals("two", array.get(second));
        assertFalse(array.isEmpty());
    }

    private static void reserveInitialKeyIdentifiers() {
        for (int index = 0; index < 3; index++) {
            Key.create("reserved" + index);
        }
    }

    private static void assertSurvivors(final FrugalKeyMap map, final Key<String> removed,
                                        final Key<String> first, final String firstValue,
                                        final Key<String> second, final String secondValue) {
        assertNull(map.get(removed));
        assertEquals(firstValue, map.get(first));
        assertEquals(secondValue, map.get(second));
    }
}
