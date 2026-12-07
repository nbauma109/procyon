package com.strobel.collections;

import org.junit.Test;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class CacheContractTests {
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
