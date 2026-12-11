package com.strobel.core;

import com.strobel.collections.ArrayIterator;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class UtilityCases {
    private UtilityCases() {}

    public static class StringUtilitiesTest {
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

    public static class UtilityContractTests {
        @Test
        public void comparesTriplesLexicographically() {
            final Triple<Integer, Integer, Integer> value = Triple.create(1, 2, 3);
            assertEquals(Integer.valueOf(1), value.getFirst());
            assertEquals(Integer.valueOf(2), value.getSecond());
            assertEquals(Integer.valueOf(3), value.getThird());
            assertEquals(0, value.compareTo(value));
            assertEquals(0, value.compareTo(Triple.create(1, 2, 3)));
            assertTrue(value.compareTo(null) > 0);
            assertTrue(value.compareTo(Triple.create(2, 0, 0)) < 0);
            assertTrue(value.compareTo(Triple.create(1, 1, 0)) > 0);
            assertTrue(value.compareTo(Triple.create(1, 2, 4)) < 0);
            assertEquals("Triple[1, 2, 3]", value.toString());
        }

        @Test
        public void honorsTripleEqualityAndHashContracts() {
            final Triple<Integer, Integer, Integer> value = Triple.create(1, 2, 3);
            assertEquals(value, value);
            assertNotEquals(value, "value");
            assertFalse(value.equals((Triple<Integer, Integer, Integer>) null));
            assertEquals(value, Triple.create(1, 2, 3));
            assertNotEquals(value, Triple.create(0, 2, 3));
            assertNotEquals(value, Triple.create(1, 0, 3));
            assertNotEquals(value, Triple.create(1, 2, 0));
            assertTrue(value.equals(Triple.create(1, 2, 3)));
            assertFalse(value.equals(Triple.create(0, 2, 3)));
            assertFalse(value.equals(Triple.create(1, 0, 3)));
            assertFalse(value.equals(Triple.create(1, 2, 0)));
            assertEquals(value.hashCode(), Triple.create(1, 2, 3).hashCode());
            final int cachedHash = value.hashCode();
            assertEquals(cachedHash, value.hashCode());
            final Triple<Integer, Integer, Integer> empty = Triple.create(null, null, null);
            assertEquals(empty, Triple.create(null, null, null));
            assertEquals(empty.hashCode(), Triple.create(null, null, null).hashCode());
        }

        @Test
        public void comparesPairsLexicographically() {
            final Pair<Integer, Integer> value = Pair.create(1, 2);
            assertEquals(0, value.compareTo(value));
            assertEquals(0, value.compareTo(Pair.create(1, 2)));
            assertTrue(value.compareTo(null) > 0);
            assertTrue(value.compareTo(Pair.create(2, 0)) < 0);
            assertTrue(value.compareTo(Pair.create(1, 1)) > 0);
        }

        @Test
        public void aggregatesWithOptionalSeedAndResultSelector() {
            final Accumulator<Integer, Integer> sum = (total, item) ->
                item + Optional.ofNullable(total).orElse(0);
            assertEquals(Integer.valueOf(6), Aggregate.aggregate(Arrays.asList(1, 2, 3), sum));
            assertEquals(Integer.valueOf(9), Aggregate.aggregate(Arrays.asList(1, 2, 3), 3, sum));
            assertEquals(Integer.valueOf(3), Aggregate.aggregate(Collections.emptyList(), 3, sum));
            assertNull(Aggregate.aggregate(Collections.emptyList(), sum));
            assertEquals("6", Aggregate.aggregate(Arrays.asList(1, 2, 3), sum, Object::toString));
            assertEquals("9", Aggregate.aggregate(Arrays.asList(1, 2, 3), 3, sum, Object::toString));
        }

        @Test
        public void storesPrimitiveValuesInBoxes() {
            assertBox(new ByteBox(), new ByteBox((byte) 1), (byte) 0, (byte) 1, (byte) -2);
            assertBox(new ShortBox(), new ShortBox((short) 1), (short) 0, (short) 1, (short) -2);
            assertBox(new LongBox(), new LongBox(1L), 0L, 1L, -2L);
            assertBox(new FloatBox(), new FloatBox(1.5F), 0F, 1.5F, -2.5F);
            assertBox(new DoubleBox(), new DoubleBox(1.5), 0D, 1.5, -2.5);
            assertBox(new CharacterBox(), new CharacterBox('a'), '\0', 'a', 'b');
        }

        private static void assertBox(final IStrongBox empty, final IStrongBox initialized,
                                      final Object zero, final Object initial, final Object replacement) {
            assertEquals(zero, empty.get());
            assertEquals(initial, initialized.get());
            initialized.set(replacement);
            assertEquals(replacement, initialized.get());
        }

        @Test
        public void iteratesArrayElementsInOrder() {
            final ArrayIterator<String> iterator = new ArrayIterator<>(new String[] {"first", null, "last"});
            assertTrue(iterator.hasNext());
            assertEquals("first", iterator.next());
            assertTrue(iterator.hasNext());
            assertNull(iterator.next());
            assertEquals("last", iterator.next());
            assertFalse(iterator.hasNext());
            assertThrows(UnsupportedOperationException.class, iterator::remove);
            assertFalse(new ArrayIterator<>(new String[0]).hasNext());
        }

        @Test
        public void countsEncodedBytesForBasicMultilingualPlane() {
            for (final String value : Arrays.asList("", "ascii", "\u007f\u0080\u07ff\u0800", "caf\u00e9", "\u4e2d")) {
                assertEquals(value.getBytes(StandardCharsets.UTF_8).length, StringUtilities.getUtf8ByteCount(value));
            }
        }

        @Test
        public void splitsWithAnArrayOfDelimiters() {
            final char[] delimiters = {',', ';'};
            assertEquals(Arrays.asList("a", "b", "c"), StringUtilities.split("a,,b;c", delimiters));
            assertEquals(Arrays.asList("", "a", "", "b"), StringUtilities.split(",a;;b", false, delimiters));
            assertEquals(Collections.emptyList(), StringUtilities.split("", delimiters));
            assertEquals(Collections.singletonList("abc"), StringUtilities.split("abc", new char[0]));
        }

        @Test
        public void reportsEnvironmentAndExpandsMissingVariables() {
            final String operatingSystem = System.getProperty("os.name").toLowerCase(Locale.ROOT);
            assertEquals(operatingSystem.startsWith("windows"), Environment.isWindows());
            assertEquals(operatingSystem.startsWith("linux"), Environment.isLinux());
            assertEquals(operatingSystem.startsWith("mac"), Environment.isMac());
            assertEquals(operatingSystem.startsWith("os/2") || operatingSystem.startsWith("os2"), Environment.isOS2());
            assertEquals(!Environment.isWindows() && !Environment.isOS2(), Environment.isUnix());
            assertEquals(Environment.isUnix() && !Environment.isMac(), Environment.isFileSystemCaseSensitive());
            // From the data model of the virtual machine, not from the answer of the other method.  The name
            // of an architecture does not always tell: s390x is 64-bit.
            final boolean wide = "64".equals(System.getProperty("sun.arch.data.model"));

            assertEquals(wide, Environment.is64Bit());
            assertEquals(!wide, Environment.is32Bit());
            assertEquals("amd64".equals(System.getProperty("os.arch")), Environment.isAmd64());
            assertEquals(Environment.isMac() && "x86_64".equals(System.getProperty("os.arch")), Environment.isMacX64());
            assertEquals(Runtime.getRuntime().availableProcessors(), Environment.getProcessorCount());
            assertEquals(Environment.getProcessorCount() == 1, Environment.isSingleProcessor());
            assertEquals("", Environment.getVariable(null));
            // A new name on each run, which no environment can have defined.
            final String absent = "PROCYON_TEST_ABSENT_" + java.util.UUID.randomUUID().toString().replace("-", "");
            assertNull(System.getenv(absent));
            assertEquals("", Environment.getVariable(absent));
            assertEquals("prefix::suffix", Environment.expandVariables("prefix:$" + absent + ":suffix"));
            assertEquals("prefix::suffix", Environment.expandVariables("prefix:$" + absent + ":suffix", false));
            assertEquals("plain", Environment.expandVariables("plain"));
        }
    }

    public static class VerifyArgumentTest {
        @Test
        public void validatesArrayContentsAndRanges() {
            final String[] values = {"first", "second"};
            final String[] nullable = {"first", null};

            assertSame(values, VerifyArgument.notEmpty(values, "values"));
            assertSame(values, VerifyArgument.noNullElements(values, "values"));
            assertSame(values, VerifyArgument.noNullElementsAndNotEmpty(values, "values"));
            assertSame(nullable, VerifyArgument.noNullElements(nullable, 0, 1, "values"));
            assertSame(nullable, VerifyArgument.noNullElementsAndNotEmpty(nullable, 0, 1, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(new String[0], "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, 1, 1, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, 1, 1, "values"));
        }

        @Test
        public void validatesRandomAccessAndSequentialCollections() {
            final List<String> values = Arrays.asList("first", "second");
            final List<String> nullable = Arrays.asList("first", null);

            assertSame(values, VerifyArgument.notEmpty(values, "values"));
            assertSame(values, VerifyArgument.noNullElements(values, "values"));
            assertSame(values, VerifyArgument.noNullElementsAndNotEmpty(values, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(Collections.emptyList(), "values"));

            final List<String> sequential = new LinkedList<>(values);
            final List<String> sequentialNullable = new LinkedList<>(nullable);
            assertSame(sequential, VerifyArgument.noNullElements(sequential, "values"));
            assertSame(sequential, VerifyArgument.noNullElementsAndNotEmpty(sequential, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElements(sequentialNullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(sequentialNullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.noNullElementsAndNotEmpty(new LinkedList<>(), "values"));
        }

        @Test
        public void validatesIterableEmptiness() {
            final Iterable<String> values = Collections.singletonList("value")::iterator;
            final Iterable<String> empty = Collections.<String>emptyList()::iterator;

            assertSame(values, VerifyArgument.notEmpty(values, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(empty, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notEmpty(Collections.emptyList(), "values"));
        }

        @Test
        public void validatesTypesAndElementRanges() {
            final Object[] values = {"value"};
            final Object[] nullable = {"value", null};

            assertSame(values, VerifyArgument.elementsOfType(String.class, values, "values"));
            assertSame(nullable, VerifyArgument.elementsOfTypeOrNull(Object.class, nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfType(Integer.class, values, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfType(String.class, nullable, "values"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.elementsOfTypeOrNull(null, values, "values"));
        }

        @Test
        public void validatesRangeBoundaries() {
            assertEquals(3, VerifyArgument.validElementRange(5, 1, 4));
            assertEquals(0, VerifyArgument.validElementRange(5, 5, 5));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, -1, 2));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, 1, 6));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.validElementRange(5, 3, 2));
        }

        @Test
        public void validatesStrings() {
            assertEquals("value", VerifyArgument.notNullOrEmpty("value", "text"));
            assertEquals("value", VerifyArgument.notNullOrWhitespace("value", "text"));
            assertEquals("value", VerifyArgument.notBlank("value", "text"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNullOrEmpty("", "text"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNullOrWhitespace("  ", "text"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notBlank(null, "text"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notNull(null, "text"));
        }

        @Test
        public void validatesIntegerBoundaries() {
            assertEquals(-1, VerifyArgument.isNonZero(-1, "value"));
            assertEquals(1, VerifyArgument.isPositive(1, "value"));
            assertEquals(0, VerifyArgument.isNonNegative(0, "value"));
            assertEquals(-1, VerifyArgument.isNegative(-1, "value"));
            assertEquals(1, VerifyArgument.inRange(1, 3, 1, "value"));
            assertEquals(3, VerifyArgument.inRange(1, 3, 3, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonZero(0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isPositive(0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonNegative(-1, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNegative(0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(3, 1, 2, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1, 3, 0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1, 3, 4, "value"));
        }

        @Test
        public void validatesFloatingPointBoundaries() {
            assertEquals(-1.0, VerifyArgument.isNonZero(-1.0, "value"), 0.0);
            assertEquals(1.0, VerifyArgument.isPositive(1.0, "value"), 0.0);
            assertEquals(0.0, VerifyArgument.isNonNegative(0.0, "value"), 0.0);
            assertEquals(-1.0, VerifyArgument.isNegative(-1.0, "value"), 0.0);
            assertEquals(2.0, VerifyArgument.inRange(1.0, 3.0, 2.0, "value"), 0.0);
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonZero(-0.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isPositive(0.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNonNegative(-1.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.isNegative(0.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(Double.NaN, 3.0, 2.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, Double.NaN, 2.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(3.0, 1.0, 2.0, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, 3.0, Double.NaN, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.inRange(1.0, 3.0, 4.0, "value"));
        }

        @Test
        public void validatesPrimitiveAndReferenceTypes() {
            assertEquals(Boolean.TRUE, VerifyArgument.instanceOf(boolean.class, true, "value"));
            assertEquals(Character.valueOf('a'), VerifyArgument.instanceOf(char.class, 'a', "value"));
            assertEquals(Byte.valueOf((byte) 1), VerifyArgument.instanceOf(byte.class, (byte) 1, "value"));
            assertEquals(Short.valueOf((short) 1), VerifyArgument.instanceOf(short.class, (short) 1, "value"));
            assertEquals(Integer.valueOf(1), VerifyArgument.instanceOf(int.class, 1, "value"));
            assertEquals(Long.valueOf(1), VerifyArgument.instanceOf(long.class, 1L, "value"));
            assertEquals(Float.valueOf(1), VerifyArgument.instanceOf(float.class, 1.0f, "value"));
            assertEquals(Double.valueOf(1), VerifyArgument.instanceOf(double.class, 1.0, "value"));
            assertEquals("value", VerifyArgument.instanceOf(String.class, "value", "value"));
            assertNull(VerifyArgument.notInstanceOf(String.class, null, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.instanceOf(String.class, 1, "value"));
            assertThrows(IllegalArgumentException.class, () -> VerifyArgument.notInstanceOf(String.class, "value", "value"));
        }
    }
}
