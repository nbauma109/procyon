package com.strobel.reflection;

import org.junit.Test;

import javax.lang.model.element.Modifier;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.Assert.*;

public class FlagsTests {
    @Test
    public void translatesIndividualFlagsAndCombinedMasks() {
        final long[] masks = {
            Flags.PUBLIC, Flags.PRIVATE, Flags.PROTECTED, Flags.STATIC, Flags.FINAL,
            Flags.SYNCHRONIZED, Flags.VOLATILE, Flags.TRANSIENT, Flags.NATIVE,
            Flags.INTERFACE, Flags.ABSTRACT, Flags.STRICTFP, Flags.BRIDGE,
            Flags.SYNTHETIC, Flags.DEPRECATED, Flags.HASINIT, Flags.ENUM,
            Flags.IPROXY, Flags.NOOUTERTHIS, Flags.EXISTS, Flags.COMPOUND,
            Flags.CLASS_SEEN, Flags.SOURCE_SEEN, Flags.LOCKED, Flags.UNATTRIBUTED,
            Flags.ANONCONSTR, Flags.ACYCLIC, Flags.PARAMETER, Flags.VARARGS
        };
        final Flags.Flag[] expected = {
            Flags.Flag.PUBLIC, Flags.Flag.PRIVATE, Flags.Flag.PROTECTED, Flags.Flag.STATIC,
            Flags.Flag.FINAL, Flags.Flag.SYNCHRONIZED, Flags.Flag.VOLATILE, Flags.Flag.TRANSIENT,
            Flags.Flag.NATIVE, Flags.Flag.INTERFACE, Flags.Flag.ABSTRACT, Flags.Flag.STRICTFP,
            Flags.Flag.BRIDGE, Flags.Flag.SYNTHETIC, Flags.Flag.DEPRECATED, Flags.Flag.HASINIT,
            Flags.Flag.ENUM, Flags.Flag.IPROXY, Flags.Flag.NOOUTERTHIS, Flags.Flag.EXISTS,
            Flags.Flag.COMPOUND, Flags.Flag.CLASS_SEEN, Flags.Flag.SOURCE_SEEN, Flags.Flag.LOCKED,
            Flags.Flag.UNATTRIBUTED, Flags.Flag.ANONCONSTR, Flags.Flag.ACYCLIC,
            Flags.Flag.PARAMETER, Flags.Flag.VARARGS
        };
        long combined = 0;
        for (int index = 0; index < masks.length; index++) {
            assertEquals(EnumSet.of(expected[index]), Flags.asFlagSet(masks[index]));
            combined |= masks[index];
        }
        final EnumSet<Flags.Flag> expectedSet = EnumSet.noneOf(Flags.Flag.class);
        for (final Flags.Flag flag : expected) {
            expectedSet.add(flag);
        }
        assertEquals(expectedSet, Flags.asFlagSet(combined));
        assertTrue(Flags.asFlagSet(0).isEmpty());
        assertEquals("", Flags.toString(0));
        assertEquals("public static final", Flags.toString(Flags.PUBLIC | Flags.STATIC | Flags.FINAL));
    }

    @Test
    public void translatesJavaLanguageModifiers() {
        final long mask = Flags.PUBLIC | Flags.PRIVATE | Flags.PROTECTED | Flags.ABSTRACT |
            Flags.STATIC | Flags.FINAL | Flags.TRANSIENT | Flags.VOLATILE |
            Flags.SYNCHRONIZED | Flags.NATIVE | Flags.STRICTFP | Flags.SYNTHETIC;
        final Set<Modifier> expected = EnumSet.of(Modifier.PUBLIC, Modifier.PRIVATE, Modifier.PROTECTED,
            Modifier.ABSTRACT, Modifier.STATIC, Modifier.FINAL, Modifier.TRANSIENT,
            Modifier.VOLATILE, Modifier.SYNCHRONIZED, Modifier.NATIVE, Modifier.STRICTFP);
        final Set<Modifier> actual = Flags.asModifierSet(mask);
        assertEquals(expected, actual);
        assertSame(actual, Flags.asModifierSet(mask));
        assertThrows(UnsupportedOperationException.class, () -> actual.remove(Modifier.PUBLIC));
        assertTrue(Flags.asModifierSet(0).isEmpty());
    }

    @Test
    public void separatesFieldAndMethodModifierCacheEntries() {
        final long fieldFirst = Flags.PUBLIC | Flags.TRANSIENT | Flags.HASINIT;
        assertEquals(EnumSet.of(Modifier.PUBLIC, Modifier.TRANSIENT),
            Flags.asModifierSet(MemberType.Field, fieldFirst));
        assertEquals(EnumSet.of(Modifier.PUBLIC),
            Flags.asModifierSet(MemberType.Method, fieldFirst));

        final long methodFirst = Flags.PRIVATE | Flags.TRANSIENT | Flags.HASINIT;
        assertEquals(EnumSet.of(Modifier.PRIVATE),
            Flags.asModifierSet(MemberType.Method, methodFirst));
        assertEquals(EnumSet.of(Modifier.PRIVATE, Modifier.TRANSIENT),
            Flags.asModifierSet(MemberType.Field, methodFirst));
        assertEquals(Flags.asModifierSet(MemberType.Field, methodFirst),
            Flags.asModifierSet(methodFirst));

        // A bridge method has the bit which marks a field volatile.
        final long bridge = Flags.PUBLIC | Flags.BRIDGE | Flags.VOLATILE;
        assertEquals(EnumSet.of(Modifier.PUBLIC), Flags.asModifierSet(MemberType.Method, bridge));
        assertEquals(EnumSet.of(Modifier.PUBLIC, Modifier.VOLATILE),
            Flags.asModifierSet(MemberType.Field, bridge));
    }

    @Test
    public void testsIntegerAndLongMasks() {
        final int modifiers = Flags.PUBLIC | Flags.FINAL;
        assertTrue(Flags.testAny(modifiers, Flags.PUBLIC | Flags.STATIC));
        assertFalse(Flags.testAny(modifiers, Flags.STATIC));
        assertTrue(Flags.testAll(modifiers, Flags.PUBLIC | Flags.FINAL));
        assertFalse(Flags.testAll(modifiers, Flags.PUBLIC | Flags.STATIC));
        final long extended = Flags.BRIDGE | Flags.VARARGS;
        assertTrue(Flags.testAny(extended, Flags.BRIDGE | Flags.PARAMETER));
        assertFalse(Flags.testAny(extended, Flags.PARAMETER));
        assertTrue(Flags.testAll(extended, Flags.BRIDGE | Flags.VARARGS));
        assertFalse(Flags.testAll(extended, Flags.BRIDGE | Flags.PARAMETER));
    }
}
