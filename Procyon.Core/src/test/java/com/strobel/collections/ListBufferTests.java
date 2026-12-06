package com.strobel.collections;

import org.junit.Test;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Queue;

import static org.junit.Assert.*;

public class ListBufferTests {
    @Test
    public void keepsElementsInTheOrderTheyWereGiven() {
        final ListBuffer<String> buffer = ListBuffer.of("c");

        assertTrue(buffer.nonEmpty());

        buffer.prepend("b").prepend("a").append("d");
        buffer.appendArray(new String[] { "e", "f" });
        assertTrue(buffer.offer("g"));
        assertTrue(buffer.addAll(Arrays.asList("h", "i")));

        assertEquals(9, buffer.size());
        assertEquals(9, buffer.length());
        assertArrayEquals(new Object[] { "a", "b", "c", "d", "e", "f", "g", "h", "i" }, buffer.toArray());
        assertTrue(buffer.contains("e"));
        assertFalse(buffer.contains("z"));
        assertTrue(buffer.containsAll(Arrays.asList("a", "i")));
        assertFalse(buffer.containsAll(Arrays.asList("a", "z")));
    }

    @Test
    public void leavesAListItHandedOutUnchanged() {
        final ListBuffer<String> buffer = ListBuffer.lb();

        buffer.append("a").append("b");

        final ImmutableList<String> list = buffer.toList();

        buffer.append("c");

        assertArrayEquals(new Object[] { "a", "b" }, list.toArray());
        assertArrayEquals(new Object[] { "a", "b", "c" }, buffer.toArray());

        final ListBuffer<String> copy = new ListBuffer<>();

        copy.appendList(buffer).appendList(list);

        assertArrayEquals(new Object[] { "a", "b", "c", "a", "b" }, copy.toArray());
    }

    @Test
    public void behavesAsAQueueWhichOnlyGivesUpItsHead() {
        final Queue<String> buffer = new ListBuffer<>();

        assertNull(buffer.peek());
        assertNull(buffer.poll());

        buffer.add("a");
        buffer.add("b");

        assertEquals("a", buffer.peek());
        assertEquals("a", buffer.poll());
        assertEquals(1, buffer.size());

        final Iterator<String> iterator = buffer.iterator();

        assertEquals("b", iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, () -> buffer.remove("b"));

        final List<String> second = Arrays.asList("b");

        assertThrows(UnsupportedOperationException.class, () -> buffer.removeAll(second));
        assertThrows(UnsupportedOperationException.class, () -> buffer.retainAll(second));

        buffer.clear();

        assertTrue(buffer.isEmpty());
    }
}
