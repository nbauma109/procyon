package com.strobel.core;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class LazyInitializerTest {
    private final AtomicInteger _calls = new AtomicInteger();

    private LazyInitializer<Object> counting(final Object lock) {
        return new LazyInitializer<Object>(lock) {
            @Override
            protected Object initialize() {
                _calls.incrementAndGet();
                return new Object();
            }
        };
    }

    @Test
    public void testValueIsCreatedOnceOnFirstAccess() {
        final LazyInitializer<Object> lazy = counting(new Object());

        assertNull(lazy.peek());
        assertEquals(0, _calls.get());

        final Object value = lazy.get();

        assertSame(value, lazy.get());
        assertSame(value, lazy.peek());
        assertEquals(1, _calls.get());
    }

    @Test
    public void testSetReplacesOrDiscardsTheValue() {
        final LazyInitializer<Object> lazy = counting(new Object());
        final Object value = new Object();

        lazy.set(value);

        assertSame(value, lazy.get());
        assertEquals(0, _calls.get());

        lazy.set(null);
        lazy.get();

        assertEquals(1, _calls.get());
    }

    @Test
    public void testNullIsNotRemembered() {
        final LazyInitializer<Object> lazy = new LazyInitializer<Object>() {
            @Override
            protected Object initialize() {
                _calls.incrementAndGet();
                return null;
            }
        };

        assertNull(lazy.get());
        assertNull(lazy.get());
        assertEquals(2, _calls.get());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testLockIsRequired() {
        counting(null);
    }

    @Test
    public void testConcurrentCallersShareOneValue() throws InterruptedException {
        final LazyInitializer<Object> lazy = counting(new Object());
        final Object[] seen = new Object[8];
        final Thread[] threads = new Thread[seen.length];

        for (int i = 0; i < threads.length; i++) {
            final int index = i;

            threads[i] = new Thread() {
                @Override
                public void run() {
                    seen[index] = lazy.get();
                }
            };
        }

        for (final Thread thread : threads) {
            thread.start();
        }

        for (final Thread thread : threads) {
            thread.join();
        }

        for (final Object value : seen) {
            assertSame(lazy.get(), value);
        }

        assertEquals(1, _calls.get());
    }
}
