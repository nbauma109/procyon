package com.strobel.componentmodel;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class KeyTests {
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
