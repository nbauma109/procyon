package com.strobel.core;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class StringUtilitiesTest {
    @Test
    public void recognizesEmptyAndWhitespaceStrings() {
        assertTrue(StringUtilities.isNullOrEmpty(null));
        assertTrue(StringUtilities.isNullOrEmpty(""));
        assertFalse(StringUtilities.isNullOrEmpty(" "));
        assertTrue(StringUtilities.isNullOrWhitespace(null));
        assertTrue(StringUtilities.isNullOrWhitespace(""));
        assertTrue(StringUtilities.isNullOrWhitespace(" \t\n"));
        assertFalse(StringUtilities.isNullOrWhitespace(" a "));
    }

    @Test
    public void comparesStringsAndSubstrings() {
        assertTrue(StringUtilities.equals("abc", "abc"));
        assertFalse(StringUtilities.equals("abc", "ABC"));
        assertTrue(StringUtilities.equals("abc", "ABC", StringComparison.OrdinalIgnoreCase));
        assertTrue(StringUtilities.equals(null, null));
        assertFalse(StringUtilities.equals(null, "abc"));
        assertTrue(StringUtilities.compare("a", "b") < 0);
        assertEquals(0, StringUtilities.compare("a", "A", StringComparison.OrdinalIgnoreCase));
        assertTrue(StringUtilities.substringEquals("abc", 1, "bc", 0, 2));
        assertFalse(StringUtilities.substringEquals("abc", 1, "BC", 0, 2));
        assertTrue(StringUtilities.substringEquals("abc", 1, "BC", 0, 2, StringComparison.OrdinalIgnoreCase));
        assertFalse(StringUtilities.substringEquals("abc", 2, "bc", 0, 2));
        assertFalse(StringUtilities.substringEquals("abc", 0, "b", 0, 2));
        assertThrows(IllegalArgumentException.class, () -> StringUtilities.substringEquals("abc", -1, "a", 0, 1));
    }

    @Test
    public void recognizesPrefixesAndSuffixes() {
        assertTrue(StringUtilities.startsWith("abc", "ab"));
        assertFalse(StringUtilities.startsWith("abc", "abcd"));
        assertFalse(StringUtilities.startsWith("abc", "bc"));
        assertTrue(StringUtilities.startsWithIgnoreCase("abc", "AB"));
        assertTrue(StringUtilities.endsWith("abc", "bc"));
        assertFalse(StringUtilities.endsWith("abc", "abcd"));
        assertFalse(StringUtilities.endsWith("abc", "ab"));
        assertTrue(StringUtilities.endsWithIgnoreCase("abc", "BC"));
    }

    @Test
    public void parsesBooleanText() {
        for (final String value : Arrays.asList("t", "Y", "1", "true", " YES ")) {
            assertTrue(value, StringUtilities.isTrue(value));
            assertFalse(value, StringUtilities.isFalse(value));
        }
        for (final String value : Arrays.asList("f", "N", "0", "false", " NO ")) {
            assertTrue(value, StringUtilities.isFalse(value));
            assertFalse(value, StringUtilities.isTrue(value));
        }
        for (final String value : Arrays.asList(null, "", " ", "x", "unknown")) {
            assertFalse(value, StringUtilities.isTrue(value));
            assertFalse(value, StringUtilities.isFalse(value));
        }
    }

    @Test
    public void removesPrefixes() {
        assertEquals("abc", StringUtilities.removeLeft("abc", ""));
        assertEquals("abc", StringUtilities.removeLeft("abc", "abcd"));
        assertEquals("", StringUtilities.removeLeft("abc", "abc"));
        assertEquals("abc", StringUtilities.removeLeft("abc", "ABC"));
        assertEquals("", StringUtilities.removeLeft("abc", "ABC", true));
        assertEquals("abc", StringUtilities.removeLeft("abc", "XYZ", true));
        assertEquals("bc", StringUtilities.removeLeft("abc", "a"));
        assertEquals("bc", StringUtilities.removeLeft("abc", "A", true));
        assertEquals("abc", StringUtilities.removeLeft("abc", "B", true));
        assertEquals("abc", StringUtilities.removeLeft("abc", "b"));
        assertEquals("abc", StringUtilities.removeLeft("--abc", new char[]{'-'}));
        assertEquals("abc", StringUtilities.removeLeft("abc", new char[]{'-'}));
    }

    @Test
    public void removesSuffixes() {
        assertEquals("abc", StringUtilities.removeRight("abc", ""));
        assertEquals("abc", StringUtilities.removeRight("abc", "abcd"));
        assertEquals("", StringUtilities.removeRight("abc", "abc"));
        assertEquals("abc", StringUtilities.removeRight("abc", "ABC"));
        assertEquals("", StringUtilities.removeRight("abc", "ABC", true));
        assertEquals("abc", StringUtilities.removeRight("abc", "XYZ", true));
        assertEquals("ab", StringUtilities.removeRight("abc", "c"));
        assertEquals("ab", StringUtilities.removeRight("abc", "C", true));
        assertEquals("abc", StringUtilities.removeRight("abc", "B", true));
        assertEquals("abc", StringUtilities.removeRight("abc", "b"));
        assertEquals("abc", StringUtilities.removeRight("abc--", new char[]{'-'}));
        assertEquals("abc", StringUtilities.removeRight("abc", new char[]{'-'}));
    }

    @Test
    public void trimsAndPadsStrings() {
        assertEquals("a ", StringUtilities.trimLeft(" \ta "));
        assertEquals(" a", StringUtilities.trimRight(" a\t "));
        assertEquals("abc", StringUtilities.trimLeft("abc"));
        assertEquals("abc", StringUtilities.trimRight("abc"));
        assertEquals("  a", StringUtilities.padLeft("a", 3));
        assertEquals("a  ", StringUtilities.padRight("a", 3));
        assertEquals("a", StringUtilities.padLeft("a", 0));
        assertEquals("a", StringUtilities.padRight("a", 0));
        assertThrows(IllegalArgumentException.class, () -> StringUtilities.padLeft("a", -1));
        assertThrows(IllegalArgumentException.class, () -> StringUtilities.padRight("a", -1));
    }

    @Test
    public void trimsAroundRemovedText() {
        assertEquals("value", StringUtilities.trimAndRemoveLeft(" prefix value ", "prefix"));
        assertEquals("value", StringUtilities.trimAndRemoveLeft(" PREFIX value ", "prefix", true));
        assertEquals("value", StringUtilities.trimAndRemoveLeft(" -- value ", new char[]{'-'}));
        assertEquals("value", StringUtilities.trimAndRemoveLeft(" value ", "prefix"));
        assertEquals("value", StringUtilities.trimAndRemoveLeft(" value ", new char[]{'-'}));
        assertEquals("value", StringUtilities.trimAndRemoveRight(" value suffix ", "suffix"));
        assertEquals("value", StringUtilities.trimAndRemoveRight(" value SUFFIX ", "suffix", true));
        assertEquals("value", StringUtilities.trimAndRemoveRight(" value -- ", new char[]{'-'}));
        assertEquals("value", StringUtilities.trimAndRemoveRight(" value ", "suffix"));
        assertEquals("value", StringUtilities.trimAndRemoveRight(" value ", new char[]{'-'}));
    }

    @Test
    public void combinesAndHashesStrings() {
        assertEquals("abc", StringUtilities.concat("a", "b", "c"));
        assertEquals("abc", StringUtilities.concat(Arrays.asList("a", "b", "c")));
        assertEquals("a,b,c", StringUtilities.join(",", "a", "b", "c"));
        assertEquals("a,b,c", StringUtilities.join(",", Arrays.asList("a", "b", "c")));
        assertEquals(0, StringUtilities.getHashCode(null));
        assertEquals(0, StringUtilities.getHashCode(""));
        assertEquals("abc".hashCode(), StringUtilities.getHashCode("abc"));
        assertEquals(StringUtilities.getHashCodeIgnoreCase("abc"), StringUtilities.getHashCodeIgnoreCase("ABC"));
        assertEquals("xxx", StringUtilities.repeat('x', 3));
    }
}
