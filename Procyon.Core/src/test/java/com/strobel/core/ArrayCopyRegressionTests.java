package com.strobel.core;

import org.junit.Test;

import static org.junit.Assert.*;

public class ArrayCopyRegressionTests {
    @Test
    public void copiesOnlyRequestedReferenceSliceIntoNewArray() {
        final String[] source = {"a", "b", "c"};
        final String[] result = ArrayUtilities.copy(source, 1, null, 0, 1);
        assertArrayEquals(new String[]{"b"}, result);
        assertArrayEquals(new String[0], ArrayUtilities.copy(source, 1, null, 0, 0));
        assertArrayEquals(new String[]{"a", "b", "c"}, source);
    }

    @Test
    public void preservesReferenceTargetWhenGrowingAcrossGap() {
        final String[] target = {"a"};
        assertArrayEquals(new String[]{"a", null, null, "b"},
                          ArrayUtilities.copy(new String[]{"b"}, 0, target, 3, 1));
        assertArrayEquals(new String[]{"a"}, target);
    }

    @Test
    public void growsIntegralTargetsAcrossGap() {
        assertArrayEquals(new byte[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new byte[]{2}, 0, new byte[]{1}, 3, 1));
        assertArrayEquals(new short[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new short[]{2}, 0, new short[]{1}, 3, 1));
        assertArrayEquals(new int[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new int[]{2}, 0, new int[]{1}, 3, 1));
        assertArrayEquals(new long[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new long[]{2}, 0, new long[]{1}, 3, 1));
    }

    @Test
    public void growsBooleanCharacterAndFloatingPointTargetsAcrossGap() {
        assertArrayEquals(new boolean[]{true, false, false, true},
                          ArrayUtilities.copy(new boolean[]{true}, 0, new boolean[]{true}, 3, 1));
        assertArrayEquals(new char[]{'a', 0, 0, 'b'},
                          ArrayUtilities.copy(new char[]{'b'}, 0, new char[]{'a'}, 3, 1));
        assertArrayEquals(new float[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new float[]{2}, 0, new float[]{1}, 3, 1), 0.0f);
        assertArrayEquals(new double[]{1, 0, 0, 2},
                          ArrayUtilities.copy(new double[]{2}, 0, new double[]{1}, 3, 1), 0.0);
    }

    @Test
    public void reusesExistingTargetAndSupportsOverlappingCopy() {
        final int[] target = {1, 2, 3, 4};
        assertSame(target, ArrayUtilities.copy(target, 0, target, 1, 3));
        assertArrayEquals(new int[]{1, 1, 2, 3}, target);
    }

    @Test
    public void copiesPrimitiveSlicesAndPreservesExistingPrefix() {
        assertArrayEquals(new int[]{2}, ArrayUtilities.copy(new int[]{1, 2, 3}, 1, null, 0, 1));
        assertArrayEquals(new int[]{0, 0, 2}, ArrayUtilities.copy(new int[]{1, 2}, 1, null, 2, 1));
        assertArrayEquals(new int[]{7, 8, 2, 3},
                          ArrayUtilities.copy(new int[]{1, 2, 3}, 1, new int[]{7, 8, 9}, 2, 2));
    }

    @Test
    public void removesMultipleDistinctValuesWithoutLosingSurvivors() {
        assertArrayEquals(new String[]{"a", "c", "e"},
                          ArrayUtilities.removeAll(new String[]{"a", "b", "c", "d", "e"}, "b", "d"));
    }
    @Test
    public void removesRepeatedRequestsWithoutRemovingUnrequestedValues() {
        assertArrayEquals(new String[]{"a", "c"},
                          ArrayUtilities.removeAll(new String[]{"a", "b", "c"}, "b", "b"));
        assertArrayEquals(new String[]{"a", "c"},
                          ArrayUtilities.removeAll(new String[]{"a", "b", "b", "c"}, "b", "b"));
        assertArrayEquals(new String[]{"a", "b", "c"},
                          ArrayUtilities.removeAll(new String[]{"a", "b", "b", "c"}, "b"));
    }

    @Test
    public void removesAdjacentAndNullValuesWhilePreservingOrder() {
        assertArrayEquals(new String[]{"a", "d"},
                          ArrayUtilities.removeAll(new String[]{"a", null, "b", "d"}, "b", null));
        assertArrayEquals(new String[0],
                          ArrayUtilities.removeAll(new String[]{"a", "b"}, "b", "a"));
    }
}
