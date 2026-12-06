package com.strobel.core;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;

import static org.junit.Assert.*;

public class ExceptionAndQueueContractTests {
    @Test
    public void preservesRuntimeExceptionsAndWrapsCheckedExceptions() {
        final IllegalArgumentException runtime = new IllegalArgumentException("invalid");
        final IOException checked = new IOException("unavailable");

        assertSame(runtime, ExceptionUtilities.asRuntimeException(runtime));
        assertSame(checked, ExceptionUtilities.asRuntimeException(checked).getCause());
    }

    @Test
    public void unwrapsReflectionWrappersButNotOrdinaryCauses() {
        final IOException cause = new IOException("unavailable");
        final InvocationTargetException wrapper =
            new InvocationTargetException(new UndeclaredThrowableException(cause));
        final IllegalArgumentException ordinary = new IllegalArgumentException(cause);

        assertSame(cause, ExceptionUtilities.unwrap(wrapper));
        assertSame(ordinary, ExceptionUtilities.unwrap(ordinary));
        assertSame(cause, ExceptionUtilities.unwrap(cause));
    }

    @Test
    public void describesExceptionsWithAndWithoutMessages() {
        assertEquals("invalid", ExceptionUtilities.getMessage(new IllegalArgumentException("invalid")));
        assertEquals("IOException was thrown.", ExceptionUtilities.getMessage(new IOException()));
        assertEquals("IOException was thrown.", ExceptionUtilities.getMessage(new IOException(" ")));
        final String trace = ExceptionUtilities.getStackTraceString(new IOException("unavailable"));
        assertTrue(trace.contains("IOException: unavailable"));
        assertTrue(trace.contains("describesExceptionsWithAndWithoutMessages"));
    }

    @Test
    public void rethrowsOriginalExceptions() {
        final IOException checked = new IOException("unavailable");
        final IllegalArgumentException runtime = new IllegalArgumentException("invalid");
        assertSame(checked, assertThrows(IOException.class, () -> ExceptionUtilities.rethrow(checked)));
        assertSame(checked, assertThrows(IOException.class, () -> ExceptionUtilities.rethrowAs(checked)));
        assertSame(runtime, assertThrows(IllegalArgumentException.class, () -> ExceptionUtilities.wrapOrThrow(runtime)));
        assertSame(checked, assertThrows(UndeclaredThrowableException.class, () -> ExceptionUtilities.wrapOrThrow(checked)).getCause());
    }

    @Test
    public void preservesIndependentQueueOrdering() {
        final KeyedQueue<String, Integer> queue = new KeyedQueue<>();
        assertEquals(0, queue.size("missing"));
        assertNull(queue.peek("missing"));
        assertNull(queue.poll("missing"));
        assertTrue(queue.add("first", 1));
        assertTrue(queue.offer("first", 2));
        assertTrue(queue.offer("second", 3));
        assertEquals(2, queue.size("first"));
        assertEquals(Integer.valueOf(1), queue.peek("first"));
        assertEquals(Integer.valueOf(1), queue.poll("first"));
        assertEquals(Integer.valueOf(2), queue.poll("first"));
        assertNull(queue.poll("first"));
        assertEquals(Integer.valueOf(3), queue.peek("second"));
        queue.clear();
        assertEquals(0, queue.size("second"));
        assertNull(queue.poll("second"));
    }
}
