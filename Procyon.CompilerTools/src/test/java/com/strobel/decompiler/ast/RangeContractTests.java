package com.strobel.decompiler.ast;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class RangeContractTests {
    @Test
    public void comparesRangesByStartThenEnd() {
        final Range range = new Range(2, 5);
        final Range equal = new Range(2, 5);

        assertEquals(range, equal);
        assertEquals(range.hashCode(), equal.hashCode());
        assertEquals(0, range.compareTo(equal));
        assertTrue(range.compareTo(new Range(1, 5)) > 0);
        assertTrue(range.compareTo(new Range(2, 6)) < 0);
        assertNotEquals(range, new Range(2, 6));
    }

    @Test
    public void includesBoundariesAndDetectsIntersections() {
        final Range range = new Range(2, 5);

        assertTrue(range.contains(2));
        assertTrue(range.contains(5));
        assertFalse(range.contains(1));
        assertFalse(range.contains(6));
        assertTrue(range.contains(3, 5));
        assertFalse(range.contains(1, 5));
        assertTrue(range.contains(new Range(3, 4)));
        assertFalse(range.contains(new Range(3, 6)));
        assertFalse(range.contains(null));
        assertTrue(range.intersects(new Range(5, 7)));
        assertFalse(range.intersects(new Range(6, 8)));
        assertFalse(range.intersects(null));
    }

    @Test
    public void ordersAndMergesOverlappingAndAdjacentRanges() {
        final List<Range> input = Arrays.asList(
            new Range(9, 12),
            new Range(4, 7),
            null,
            new Range(1, 4),
            new Range(2, 3)
        );

        assertEquals(
            Arrays.asList(new Range(1, 7), new Range(9, 12)),
            Range.orderAndJoint(input)
        );
    }

    @Test
    public void invertsRangesIntoLeadingInternalAndTrailingGaps() {
        final List<Range> ranges = Arrays.asList(new Range(6, 8), new Range(2, 4));

        assertEquals(
            Arrays.asList(new Range(0, 2), new Range(4, 6), new Range(8, 10)),
            Range.invert(ranges, 10)
        );
    }

    @Test
    public void invertsEmptyAndFullyCoveredCode() {
        assertEquals(
            Collections.singletonList(new Range(0, 10)),
            Range.invert(Collections.emptyList(), 10)
        );
        assertTrue(Range.invert(Collections.singletonList(new Range(0, 10)), 10).isEmpty());
    }
}
