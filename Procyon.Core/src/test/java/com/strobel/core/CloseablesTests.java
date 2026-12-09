package com.strobel.core;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class CloseablesTests {
    private final List<String> closed = new ArrayList<>();

    @Test
    public void aCreatedCloseableRunsItsDelegateOnce() {
        final SafeCloseable closeable = Closeables.create(() -> closed.add("a"));

        closeable.close();
        closeable.close();
        Closeables.empty().close();

        assertEquals(1, closed.size());
        assertThrows(IllegalArgumentException.class, () -> Closeables.create(null));
    }

    @Test
    public void closingPassesOnUncheckedFailuresAndWrapsCheckedOnes() {
        final IllegalStateException unchecked = new IllegalStateException();
        final IOException checked = new IOException();
        final AutoCloseable failsUnchecked = () -> {
            throw unchecked;
        };
        final AutoCloseable failsChecked = () -> {
            throw checked;
        };

        assertSame(unchecked, assertThrows(IllegalStateException.class, () -> Closeables.close(failsUnchecked)));
        assertSame(checked, assertThrows(UndeclaredThrowableException.class, () -> Closeables.close(failsChecked)).getCause());

        final AutoCloseable first = () -> closed.add("a");
        final AutoCloseable second = () -> closed.add("b");

        Closeables.close(first, second);

        assertEquals("[a, b]", closed.toString());
    }

    @Test
    public void tryingToCloseIgnoresFailuresAndMissingValues() {
        final AutoCloseable failing = () -> {
            throw new IOException();
        };
        final AutoCloseable working = () -> closed.add("c");

        Closeables.tryClose((AutoCloseable) null);
        Closeables.tryClose((AutoCloseable[]) null);
        Closeables.tryClose(failing);
        Closeables.tryClose(failing, null, working);

        assertEquals("[c]", closed.toString());
    }

    @Test
    public void escapesTheCharactersAnIdentifierCannotHold() {
        assertEquals("name", StringUtilities.escapeIdentifier("name", false));
        assertEquals("a\\u002db", StringUtilities.escapeIdentifier("a-b", false));
        assertEquals("ab\\u00e9", StringUtilities.escapeIdentifier("ab\u00e9", false));
        assertEquals("ab\u00e9", StringUtilities.escapeIdentifier("ab\u00e9", true));
        assertEquals("", StringUtilities.escapeIdentifier("", true));
    }
}
