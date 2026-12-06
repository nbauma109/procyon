package com.strobel.collections;

import org.junit.Test;

import static org.junit.Assert.*;

public class IdentityCacheContractTests {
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
