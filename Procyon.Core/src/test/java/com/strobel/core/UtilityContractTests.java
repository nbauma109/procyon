package com.strobel.core;

import com.strobel.collections.ArrayIterator;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;

import static org.junit.Assert.*;

public class UtilityContractTests {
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
        assertTrue(value.equals((Object) value));
        assertFalse(value.equals((Object) "value"));
        assertFalse(value.equals((Triple<Integer, Integer, Integer>) null));
        assertTrue(value.equals((Object) Triple.create(1, 2, 3)));
        assertFalse(value.equals((Object) Triple.create(0, 2, 3)));
        assertFalse(value.equals((Object) Triple.create(1, 0, 3)));
        assertFalse(value.equals((Object) Triple.create(1, 2, 0)));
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
        assertEquals(!Environment.is32Bit(), Environment.is64Bit());
        assertEquals("amd64".equals(System.getProperty("os.arch")), Environment.isAmd64());
        assertEquals(Environment.isMac() && "x86_64".equals(System.getProperty("os.arch")), Environment.isMacX64());
        assertEquals(Runtime.getRuntime().availableProcessors(), Environment.getProcessorCount());
        assertEquals(Environment.getProcessorCount() == 1, Environment.isSingleProcessor());
        assertEquals("", Environment.getVariable(null));
        final String absent = "PROCYON_TEST_ABSENT_VARIABLE_8E2D12";
        assertNull(System.getenv(absent));
        assertEquals("", Environment.getVariable(absent));
        assertEquals("prefix::suffix", Environment.expandVariables("prefix:$" + absent + ":suffix"));
        assertEquals("prefix::suffix", Environment.expandVariables("prefix:$" + absent + ":suffix", false));
        assertEquals("plain", Environment.expandVariables("plain"));
    }
}
