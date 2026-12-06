package com.strobel.assembler.metadata;

import org.junit.Test;

import java.lang.reflect.Modifier;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.Assert.*;

/** The flags of class files mean what the class file format and java.lang.reflect.Modifier say. */
public class FlagsTests {
    /** The twelve flags of a class, field or method which are also modifiers of the language. */
    private static final int STANDARD_BITS = 12;

    @Test
    public void namesModifiersInTheOrderOfTheLanguage() {
        for (int flags = 0; flags < 1 << STANDARD_BITS; flags++) {
            final int modifiers = Flags.toModifiers(flags);
            final StringBuilder names = new StringBuilder();

            for (final javax.lang.model.element.Modifier modifier : Flags.asModifierSet(flags)) {
                names.append(names.length() == 0 ? "" : " ").append(modifier.toString());
            }

            // The interface flag is not a modifier here, and the reflection class names it separately.
            assertEquals(Integer.toBinaryString(flags),
                         Modifier.toString(modifiers & ~Modifier.INTERFACE),
                         names.toString());
            assertSame(Flags.asModifierSet(flags), Flags.asModifierSet(flags));
        }
    }

    @Test
    public void convertsFlagsOfClassFilesToTheirKindOfDeclaration() {
        final int superOrSynchronized = Flags.ACC_SUPER;
        final int bridgeOrVolatile = Flags.ACC_BRIDGE;
        final int varargsOrTransient = Flags.ACC_VARARGS;

        assertTrue(Flags.testAll(Flags.fromStandardFlags(superOrSynchronized, Flags.Kind.Class), Flags.SUPER));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(superOrSynchronized, Flags.Kind.InnerClass), Flags.SUPER));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(superOrSynchronized, Flags.Kind.Method), Flags.SYNCHRONIZED));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(bridgeOrVolatile, Flags.Kind.Field), Flags.VOLATILE));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(bridgeOrVolatile, Flags.Kind.Method), Flags.BRIDGE));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(varargsOrTransient, Flags.Kind.Field), Flags.TRANSIENT));
        assertTrue(Flags.testAll(Flags.fromStandardFlags(varargsOrTransient, Flags.Kind.Method), Flags.VARARGS));
        assertEquals(Flags.PUBLIC | Flags.STATIC, Flags.fromStandardFlags(Flags.PUBLIC | Flags.STATIC, Flags.Kind.Method));
    }

    @Test
    public void listsTheFlagsWhichAreSet() {
        assertEquals("PUBLIC, STATIC, FINAL", Flags.toString(Flags.PUBLIC | Flags.STATIC | Flags.FINAL));
        assertEquals("", Flags.toString(0));
        assertTrue(Flags.toString(Flags.PRIVATE | Flags.SYNTHETIC | Flags.DEPRECATED, Flags.Kind.Method)
                        .contains("PRIVATE"));

        final long everything = -1L;
        final Set<Flags.Flag> all = Flags.asFlagSet(everything);

        assertFalse(all.isEmpty());

        for (final Flags.Kind kind : Flags.Kind.values()) {
            final EnumSet<Flags.Flag> flags = Flags.asFlagSet(everything, kind);

            assertFalse(kind.toString(), flags.isEmpty());
            assertEquals(Flags.toString(everything, kind).isEmpty(), flags.isEmpty());
            assertTrue(kind.toString(), Flags.asFlagSet(0, kind).isEmpty());
        }

        assertTrue(Flags.asFlagSet(Flags.ACC_OPEN, Flags.Kind.Module).contains(Flags.Flag.OPEN));
        assertTrue(Flags.asFlagSet(Flags.ACC_TRANSITIVE | Flags.ACC_STATIC_PHASE, Flags.Kind.Requires)
                        .containsAll(EnumSet.of(Flags.Flag.TRANSITIVE, Flags.Flag.STATIC_PHASE)));
        assertTrue(Flags.asFlagSet(Flags.ACC_MANDATED, Flags.Kind.ExportsOpens).contains(Flags.Flag.MANDATED));
        assertTrue(Flags.testAny(Flags.PUBLIC | Flags.FINAL, Flags.FINAL | Flags.STATIC));
        assertFalse(Flags.testAll(Flags.PUBLIC | Flags.FINAL, Flags.FINAL | Flags.STATIC));
        assertTrue(Flags.testAll(Flags.BRIDGE | Flags.DEFAULT, Flags.BRIDGE));
        assertFalse(Flags.testAny(Flags.BRIDGE, Flags.DEFAULT));

        for (final Flags.Flag flag : Flags.Flag.values()) {
            assertNotNull(flag.toString());
            assertEquals(flag.name(), flag.name().toLowerCase().toUpperCase());
        }
    }
}
