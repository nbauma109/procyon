package com.strobel.reflection;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.strobel.reflection.BindingFlags.*;
import static org.junit.Assert.*;

public class ReflectionUtilityContractTests {
    @Test
    public void classifiesPrimitiveAndReferenceKinds() {
        assertKind(SimpleType.Boolean, "Z", "boolean", 1, 1);
        assertKind(SimpleType.Byte, "B", "byte", 8, 1);
        assertKind(SimpleType.Character, "C", "char", 16, 1);
        assertKind(SimpleType.Short, "S", "short", 16, 1);
        assertKind(SimpleType.Integer, "I", "int", 32, 1);
        assertKind(SimpleType.Long, "J", "long", 64, 2);
        assertKind(SimpleType.Float, "F", "float", 32, 1);
        assertKind(SimpleType.Double, "D", "double", 64, 2);
        assertKind(SimpleType.Object, "L", null, 0, 1);
        assertKind(SimpleType.Array, "[", null, 0, 1);
        assertKind(SimpleType.TypeVariable, "T", null, 0, 1);
        assertKind(SimpleType.Wildcard, "*", null, 0, 1);
        assertKind(SimpleType.Void, "V", "void", 0, 0);

        assertClassifications();
    }

    private static void assertKind(final SimpleType type, final String descriptor, final String name,
                                   final int width, final int slots) {
        assertEquals(type.name(), descriptor, type.getDescriptorPrefix());
        assertEquals(type.name(), name, type.getPrimitiveName());
        assertEquals(type.name(), width, type.bitWidth());
        assertEquals(type.name(), slots, type.stackSlots());
        assertEquals(slots == 1, type.isSingleWord());
        assertEquals(slots == 2, type.isDoubleWord());
        assertEquals(width > 0, type.isPrimitive());
        assertEquals(name != null, type.isPrimitiveOrVoid());
        assertEquals(width > 0, type.isNumeric());
        assertEquals(width == 0, type.isOther());
    }

    private static void assertClassifications() {
        final Set<SimpleType> subWord = EnumSet.of(SimpleType.Boolean, SimpleType.Byte,
            SimpleType.Character, SimpleType.Short, SimpleType.Integer);
        final Set<SimpleType> integral = EnumSet.copyOf(subWord);
        integral.add(SimpleType.Long);
        final Set<SimpleType> floating = EnumSet.of(SimpleType.Float, SimpleType.Double);
        final Set<SimpleType> unsigned = EnumSet.of(SimpleType.Boolean, SimpleType.Character);
        final Set<SimpleType> signed = EnumSet.of(SimpleType.Byte, SimpleType.Short,
            SimpleType.Integer, SimpleType.Long, SimpleType.Float, SimpleType.Double);
        for (final SimpleType type : SimpleType.values()) {
            assertEquals(integral.contains(type), type.isIntegral());
            assertEquals(subWord.contains(type), type.isSubWordOrInt32());
            assertEquals(floating.contains(type), type.isFloating());
            assertEquals(unsigned.contains(type), type.isUnsigned());
            assertEquals(signed.contains(type), type.isSigned());
        }
    }

    @Test
    public void buildsImmutableBindingSetsForEveryFlagPair() {
        assertTrue(set().isEmpty());
        assertTrue(set((BindingFlags[]) null).isEmpty());
        assertTrue(set((BindingFlags) null).isEmpty());
        assertTrue(set(null, null).isEmpty());
        for (final BindingFlags first : BindingFlags.values()) {
            assertEquals(Collections.singleton(first), set(first));
            assertEquals(Collections.singleton(first), set(null, first));
            assertEquals(Collections.singleton(first), set(first, null));
            for (final BindingFlags second : BindingFlags.values()) {
                assertEquals(EnumSet.of(first, second), set(first, second));
            }
        }
        assertEquals(EnumSet.of(Public, Instance, DeclaredOnly),
                     set(null, Public, Instance, null, Public, DeclaredOnly, Instance));
        assertEquals(Collections.singleton(Static), set(null, Static, Static, null));
        assertTrue(set(null, null, null).isEmpty());
        final Set<BindingFlags> pair = set(Public, Instance);
        final Set<BindingFlags> triple = set(Public, Instance, DeclaredOnly);

        assertThrows(UnsupportedOperationException.class, () -> pair.add(Static));
        assertThrows(UnsupportedOperationException.class, () -> triple.add(Static));
    }

    @Test
    public void convertsBindingMasksToSets() {
        assertTrue(fromMask(0).isEmpty());
        for (final BindingFlags first : BindingFlags.values()) {
            for (final BindingFlags second : BindingFlags.values()) {
                final Set<BindingFlags> expected = EnumSet.of(first, second);
                expected.remove(Default);
                assertEquals(expected, fromMask(first.getMask() | second.getMask()));
            }
        }
        final Set<BindingFlags> flags = fromMask(Public.getMask() | Static.getMask() | ExactBinding.getMask());
        assertEquals(EnumSet.of(Public, Static, ExactBinding), flags);
        assertThrows(UnsupportedOperationException.class, () -> flags.add(Instance));
    }

    @Test
    public void combinesTypeListsWithoutRemovingDuplicates() {
        final TypeList first = TypeList.of(Types.String, Types.Integer);
        final TypeList second = TypeList.of(Types.Integer, Types.Object);
        assertSame(first, TypeList.combine(first, TypeList.empty()));
        assertSame(second, TypeList.combine(TypeList.empty(), second));
        final TypeList combined = TypeList.combine(first, second);
        assertEquals(Arrays.asList(Types.String, Types.Integer, Types.Integer, Types.Object), combined);
        assertEquals(Types.Integer, combined.subList(1, 3).get(0));
        assertEquals(Types.Integer, combined.subList(1, 3).get(1));
        assertTrue(combined.subList(1, 1).isEmpty());
        assertThrows(IllegalStateException.class, () -> combined.add(Types.Number));
    }

    @Test
    public void checksTypeListsForRelationshipsAndGenericParameters() {
        final TypeList numbers = TypeList.of(Types.Number, Types.Object);
        final TypeList integers = TypeList.of(Types.Integer, Types.String);
        assertTrue(numbers.isAssignableFrom(integers));
        assertFalse(integers.isAssignableFrom(numbers));
        assertFalse(numbers.isAssignableFrom(TypeList.empty()));
        assertTrue(numbers.containsSuperTypeOf(Types.Integer));
        assertTrue(integers.containsSubTypeOf(Types.Number));
        assertFalse(integers.containsSubTypeOf(Types.Double));
        assertTrue(numbers.containsTypeAssignableFrom(Types.String));
        assertFalse(integers.containsTypeAssignableFrom(Types.Object));
        assertTrue(integers.isEquivalentTo(TypeList.of(Types.Integer, Types.String)));
        assertFalse(integers.isEquivalentTo(numbers));

        final Type<?> list = Type.of(List.class);
        final Type<?> parameter = list.getGenericTypeParameters().get(0);
        assertTrue(TypeList.of(list).containsGenericParameters());
        assertTrue(TypeList.of(list).containsGenericParameter(parameter));
        assertFalse(integers.containsGenericParameters());
        assertFalse(integers.containsGenericParameter(parameter));
        assertEquals(list.getErasedType(), TypeList.of(list.makeGenericType(Types.String)).getErasedTypes().get(0));
        assertSame(TypeList.empty(), TypeList.empty().getErasedTypes());
    }

    @Test
    public void combinesMethodAndMemberListsInOrder() {
        final MethodInfo length = Types.String.getMethod("length");
        final MethodInfo trim = Types.String.getMethod("trim");
        final MethodList first = new MethodList(length);
        final MethodList second = new MethodList(trim);
        assertSame(first, MethodList.combine(first, MethodList.empty()));
        assertSame(second, MethodList.combine(MethodList.empty(), second));
        final MethodList combined = MethodList.combine(first, second);
        assertEquals(Arrays.asList(length, trim), combined);
        assertEquals(Collections.singletonList(trim), combined.subList(1, 2));
        assertTrue(combined.subList(0, 0).isEmpty());
        assertEquals(Arrays.asList(length, trim), MemberList.combine(first, null, second));
        assertTrue(MemberList.combine().isEmpty());
    }
}
