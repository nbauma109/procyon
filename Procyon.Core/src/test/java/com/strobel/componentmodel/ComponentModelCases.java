package com.strobel.componentmodel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ComponentModelCases {
    private ComponentModelCases() {}

    /** The map changes its representation with its size, but has to behave like any other persistent map. */
    public static class FrugalKeyMapModelTests {
        private static final int KEY_COUNT = 40;

        @Test
        public void behavesLikeACopiedMapWhileGrowingAndShrinking() {
            final List<Key<String>> keys = new ArrayList<>();

            for (int i = 0; i < KEY_COUNT; i++) {
                keys.add(Key.<String>create("model" + i));
            }

            final Random random = new Random(20261205);
            final List<FrugalKeyMap> versions = new ArrayList<>();
            final List<Map<Key<String>, String>> expected = new ArrayList<>();

            FrugalKeyMap map = FrugalKeyMap.EMPTY;
            Map<Key<String>, String> model = new IdentityHashMap<>();

            for (int step = 0; step < 600; step++) {
                final Key<String> key = keys.get(random.nextInt(keys.size()));

                // The map grows for the first half of the run and shrinks during the second.
                final boolean add = random.nextInt(4) < (step < 300 ? 3 : 1);

                model = new IdentityHashMap<>(model);

                if (add) {
                    final String value = "value" + step;

                    map = map.plus(key, value);
                    model.put(key, value);
                }
                else {
                    final FrugalKeyMap before = map;

                    map = map.minus(key);

                    if (model.remove(key) == null) {
                        assertSame(before, map);
                    }
                }

                versions.add(map);
                expected.add(model);
            }

            for (int version = 0; version < versions.size(); version++) {
                assertEquals(expected.get(version).isEmpty(), versions.get(version).isEmpty());

                for (final Key<String> key : keys) {
                    assertEquals("version " + version + ", " + key,
                                 expected.get(version).get(key),
                                 versions.get(version).get(key));
                }
            }
        }
    }

    public static class FrugalKeyMapTests {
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

    public static class KeyTests {
        @Test
        public void everyKeyIsDistinctAndFoundByItsIndex() {
            final Key<String> first = Key.create("name");
            final Key<String> second = new Key<>("name");

            assertNotEquals(first, second);
            assertEquals(first, Key.<String>getKeyByIndex(first.hashCode()));
            assertEquals("Key(name)", first.toString());
            assertSame(first, Key.getKeyByIndex(first.hashCode()));
            assertSame(second, Key.getKeyByIndex(second.hashCode()));
            assertNull(Key.getKeyByIndex(-1));
        }

        @Test
        public void readsAndWritesStoresAndMaps() {
            final Key<String> key = Key.create("value");
            final UserDataStore store = new UserDataStoreBase();
            final Map<Key<?>, Object> map = new HashMap<>();
            final UserDataStore noStore = null;
            final Map<Key<?>, Object> noMap = null;

            assertFalse(key.isPresent(store));
            assertEquals("other", key.get(store, "other"));
            assertEquals("other", key.get(map, "other"));

            key.set(store, "stored");
            key.set(map, "mapped");
            key.set(noStore, "ignored");
            key.set(noMap, "ignored");

            assertTrue(key.isPresent(store));
            assertEquals("stored", key.get(store, "other"));
            assertEquals("mapped", key.get(map, "other"));
            assertNull(key.get(noStore));
            assertNull(key.get(noMap));
        }
    }

    public static class UserDataStoreBaseTest {
        @Test
        public void updatesAndRemovesUserData() {
            final UserDataStoreBase store = new UserDataStoreBase();
            final Key<String> key = Key.create("value");

            assertNull(store.getUserData(key));
            store.putUserData(key, "first");
            assertEquals("first", store.getUserData(key));
            store.putUserData(key, "second");
            assertEquals("second", store.getUserData(key));
            store.putUserData(key, null);
            assertNull(store.getUserData(key));
        }

        @Test
        public void insertsAbsentValuesAndReplacesMatchingValues() {
            final UserDataStoreBase store = new UserDataStoreBase();
            final Key<String> key = Key.create("value");

            assertEquals("first", store.putUserDataIfAbsent(key, "first"));
            assertEquals("first", store.putUserDataIfAbsent(key, "second"));
            assertFalse(store.replace(key, "second", "third"));
            assertTrue(store.replace(key, "first", "third"));
            assertEquals("third", store.getUserData(key));
            assertTrue(store.replace(key, "third", null));
            assertNull(store.getUserData(key));
        }

        @Test
        public void cloneRetainsDataWithoutSharingSubsequentUpdates() {
            final UserDataStoreBase store = new UserDataStoreBase();
            final Key<String> key = Key.create("value");
            store.putUserData(key, "original");

            final UserDataStoreBase copy = store.clone();
            assertEquals("original", copy.getUserData(key));
            copy.putUserData(key, "copy");

            assertEquals("original", store.getUserData(key));
            assertEquals("copy", copy.getUserData(key));
        }
    }
}
