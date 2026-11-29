package com.strobel.componentmodel;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UserDataStoreBaseTest {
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
