package com.strobel.assembler.metadata;

import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Ignore;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class TypeMetadataCases {
    private TypeMetadataCases() {}

    /** The flags of class files mean what the class file format and java.lang.reflect.Modifier say. */
    public static class FlagsTests {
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

    public static class TypeClassificationTests {
        @Test
        public void classifiesPrimitiveAndBoxedClasses() {
            final Class<?>[] primitives = {boolean.class, byte.class, char.class, short.class,
                int.class, long.class, float.class, double.class, void.class};
            final Class<?>[] wrappers = {Boolean.class, Byte.class, Character.class, Short.class,
                Integer.class, Long.class, Float.class, Double.class, Void.class};
            final JvmType[] expected = {JvmType.Boolean, JvmType.Byte, JvmType.Character,
                JvmType.Short, JvmType.Integer, JvmType.Long, JvmType.Float, JvmType.Double, JvmType.Void};
            final String[] descriptors = {"Z", "B", "C", "S", "I", "J", "F", "D", "V"};
            for (int index = 0; index < expected.length; index++) {
                assertSame(expected[index], JvmType.forClass(primitives[index]));
                assertSame(expected[index], JvmType.forClass(wrappers[index]));
                assertEquals(descriptors[index], expected[index].getDescriptorPrefix());
                assertEquals(primitives[index].getName(), expected[index].getPrimitiveName());
            }
        }

        @Test
        public void classifiesStackWidths() {
            for (final JvmType type : JvmType.values()) {
                assertEquals(type.stackSlots() == 1, type.isSingleWord());
                assertEquals(type.stackSlots() == 2, type.isDoubleWord());
                assertEquals(type != JvmType.Void, type.stackSlots() > 0);
            }
            assertEquals(64, JvmType.Long.bitWidth());
            assertEquals(64, JvmType.Double.bitWidth());
            assertEquals(16, JvmType.Character.bitWidth());
            assertEquals(0, JvmType.Object.bitWidth());
        }

        @Test
        public void classifiesNumericRepresentations() {
            assertTrue(JvmType.Byte.isSigned());
            assertTrue(JvmType.Character.isUnsigned());
            assertTrue(JvmType.Integer.isIntegral());
            assertTrue(JvmType.Short.isSubWordOrInt32());
            assertTrue(JvmType.Float.isFloating());
            assertTrue(JvmType.Double.isNumeric());
            assertFalse(JvmType.Double.isIntegral());
            assertFalse(JvmType.Long.isSubWordOrInt32());
            assertFalse(JvmType.Object.isNumeric());
            assertTrue(JvmType.Array.isOther());
            assertFalse(JvmType.Void.isPrimitive());
            assertTrue(JvmType.Void.isPrimitiveOrVoid());
        }

        @Test
        public void classifiesValuesWithOptionalUnboxing() {
            final Object[] values = {true, (byte) 1, 'a', (short) 2, 3, 4L, 5.0f, 6.0d};
            final JvmType[] expected = {JvmType.Boolean, JvmType.Byte, JvmType.Character,
                JvmType.Short, JvmType.Integer, JvmType.Long, JvmType.Float, JvmType.Double};
            for (int index = 0; index < values.length; index++) {
                assertSame(expected[index], JvmType.forValue(values[index], true));
                assertSame(JvmType.Object, JvmType.forValue(values[index], false));
            }
            assertSame(JvmType.Object, JvmType.forValue(null, true));
            assertSame(JvmType.Object, JvmType.forValue("text", true));
            assertSame(JvmType.Object, JvmType.forClass(String.class));
        }

        @Test
        public void preservesParameterizedArgumentsAfterCallerMutation() {
            final TypeReference definition = MetadataSystem.instance().lookupType("java/util/List");
            final TypeReference argument = MetadataSystem.instance().lookupType("java/lang/String");
            final List<TypeReference> arguments = new ArrayList<>();
            arguments.add(argument);
            final ParameterizedType type = new ParameterizedType(definition, arguments);
            arguments.clear();
            assertEquals(Collections.singletonList(argument), type.getTypeArguments());
            assertEquals("Ljava/util/List<Ljava/lang/String;>;", type.getSignature());
            final List<TypeReference> stored = type.getTypeArguments();
            assertThrows(UnsupportedOperationException.class, stored::clear);
        }
    }

    /** The operations on types have to give what the Java language specification says of them. */
    public static class TypeOperationTests {
        private static final MetadataSystem SYSTEM = MetadataSystem.instance();

        @Test
        public void aMultiCatchTypeBehavesAsTheClosestCommonSuperclass() {
            final TypeReference union = UnionType.of(
                type(IllegalArgumentException.class), type(IllegalStateException.class));
            final TypeReference same = UnionType.of(
                type(IllegalArgumentException.class), type(IllegalStateException.class));
            final TypeReference other = UnionType.of(
                type(IllegalArgumentException.class), type(UnsupportedOperationException.class));

            assertTrue(union.isUnionType());
            assertTrue(MetadataHelper.isSubType(union, type(Object.class)));
            assertFalse(MetadataHelper.isSubType(union, type(Error.class)));
            assertTrue(MetadataHelper.isSameType(union, same));
            assertFalse(MetadataHelper.isSameType(union, other));
            assertFalse(MetadataHelper.isSameType(union, type(IllegalStateException.class)));
        }

        @Ignore("Open defect: UnionType dispatches to visitClassType, so the union rules of the visitors never run")
        @Test
        public void aMultiCatchTypeIsASubtypeOfWhatAllItsAlternativesAre() {
            final TypeReference union = UnionType.of(
                type(IllegalArgumentException.class), type(IllegalStateException.class));

            assertTrue(MetadataHelper.isSubType(union, type(RuntimeException.class)));
            assertTrue(MetadataHelper.isSubType(union, type(Exception.class)));
            assertFalse(MetadataHelper.isSubType(union, type(IllegalStateException.class)));
            assertEquals(RuntimeException.class.getName(), name(MetadataHelper.getUpperBound(union)));
        }

        @Test
        public void aTypeIsConvertibleToTheMembersOfAnIntersection() {
            final TypeReference both = new CompoundTypeReference(
                type(Number.class), Arrays.asList(type(Comparable.class), type(Serializable.class)));

            assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(type(Number.class), both));
            assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(type(Serializable.class), both));
            assertEquals(ConversionType.IDENTITY, MetadataHelper.getConversionType(type(Number.class), type(Number.class)));
            assertNotEquals(ConversionType.EXPLICIT, MetadataHelper.getConversionType(both, type(Integer.class)));
            assertNotEquals(ConversionType.NONE, MetadataHelper.getConversionType(type(Number.class), both));
            assertNotEquals(ConversionType.NONE, MetadataHelper.getConversionType(type(Serializable.class), both));
            assertNotEquals(ConversionType.NONE, MetadataHelper.getConversionType(both, type(Integer.class)));
        }

        @Test
        public void arraysAreCloneableAndSerializable() {
            final TypeReference array = type(String.class).makeArrayType();

            assertTrue(MetadataHelper.isSubType(array, type(Object.class)));
            assertTrue(MetadataHelper.isSubType(array, type(Cloneable.class)));
            assertTrue(MetadataHelper.isSubType(array, type(Serializable.class)));
            assertTrue(MetadataHelper.isSubType(array, type(Object.class).makeArrayType()));
            assertFalse(MetadataHelper.isSubType(array, type(Number.class).makeArrayType()));
            assertFalse(MetadataHelper.isSubType(array, type(Comparable.class)));
            assertNotNull(MetadataHelper.getSuperType(type(Object.class).makeArrayType()));
            assertEquals(String.class.getName(), name(MetadataHelper.getElementType(array)));
        }

        public static class Pair<T, U> {
        }

        public static class Twin<A, B> extends Pair<A, A> {
        }

        @Test
        public void substitutesTheSuperclassOfATypeWhichPassesOneParameterTwice() {
            final TypeReference twin = type(Twin.class).makeGenericType(type(String.class), type(Integer.class));
            final TypeReference base = MetadataHelper.getBaseType(twin);
            final List<TypeReference> arguments = ((IGenericInstance) base).getTypeArguments();

            assertEquals(Pair.class.getName(), name(base).replace(".TypeOperationTests.", "$TypeOperationTests$"));
            assertEquals(String.class.getName(), name(arguments.get(0)));
            assertEquals(String.class.getName(), name(arguments.get(1)));
        }

        @Test
        public void substitutesTheArgumentsOfTheOwnerOfAMethod() {
            final TypeReference instance = type(Map.class).makeGenericType(type(String.class), type(Integer.class));
            final MethodReference get = MetadataHelper.asMemberOf(findMethod(type(Map.class).resolve(), "get"), instance);
            final TypeReference value = type(Map.class).resolve().getGenericParameters().get(1);

            assertEquals(Integer.class.getName(), name(MetadataHelper.substituteGenericArguments(value, get)));
            assertSame(value, MetadataHelper.substituteGenericArguments(value, (MethodReference) null));
            assertNull(MetadataHelper.substituteGenericArguments(null, get));
        }

        @Test
        public void relatesGenericListsAsTheLanguageDoes() {
            final TypeReference strings = type(List.class).makeGenericType(type(String.class));
            final TypeReference objects = type(List.class).makeGenericType(type(Object.class));
            final TypeReference anything = type(List.class).makeGenericType(WildcardType.unbounded());
            final TypeReference numbers = type(List.class).makeGenericType(
                WildcardType.makeExtends(type(Number.class)));
            final TypeReference integers = type(ArrayList.class).makeGenericType(type(Integer.class));
            final TypeReference collection = type(Collection.class).makeGenericType(type(Integer.class));

            assertTrue(MetadataHelper.isSubType(strings, anything));
            assertFalse(MetadataHelper.isSubType(strings, objects));
            assertTrue(MetadataHelper.isSubType(integers, numbers));
            assertTrue(MetadataHelper.isSubType(integers, collection));
            assertFalse(MetadataHelper.isSubType(strings, numbers));
            assertTrue(MetadataHelper.isSubType(numbers, anything));
        }

        private static MethodDefinition findMethod(final TypeDefinition type, final String name) {
            for (final MethodDefinition method : type.getDeclaredMethods()) {
                if (name.equals(method.getName())) {
                    return method;
                }
            }

            throw new AssertionError(name);
        }

        private static TypeReference type(final Class<?> type) {
            return SYSTEM.lookupType(type.getName().replace('.', '/'));
        }

        private static String name(final TypeReference type) {
            return type.getFullName();
        }
    }
}
