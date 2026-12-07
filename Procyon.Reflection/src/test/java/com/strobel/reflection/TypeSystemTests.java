package com.strobel.reflection;

import org.junit.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.Assert.*;

public class TypeSystemTests {
    private static Type<?> listOf(final Type<?> element) {
        return Type.of(List.class).makeGenericType(element);
    }

    private static Type<?> arrayListOf(final Type<?> element) {
        return Type.of(ArrayList.class).makeGenericType(element);
    }

    private static Type<?> collectionOf(final Type<?> element) {
        return Type.of(Collection.class).makeGenericType(element);
    }

    @Test
    public void ordersClassesAndInterfacesBySubtyping() {
        assertTrue(Helper.isSubtype(Types.Integer, Types.Number));
        assertTrue(Helper.isSubtype(Types.Integer, Types.Object));
        assertTrue(Helper.isSubtype(Types.String, Type.of(CharSequence.class)));
        assertTrue(Helper.isSubtype(Types.String, Type.of(Serializable.class)));
        assertTrue(Helper.isSubtype(Types.Integer, Types.Integer));
        assertFalse(Helper.isSubtype(Types.Number, Types.Integer));
        assertFalse(Helper.isSubtype(Types.String, Types.Integer));
        assertFalse(Helper.isSubtype(Types.Object, Types.String));
    }

    @Test
    public void ordersPrimitivesByWidening() {
        assertTrue(Helper.isSubtype(PrimitiveTypes.Integer, PrimitiveTypes.Long));
        assertTrue(Helper.isSubtype(PrimitiveTypes.Byte, PrimitiveTypes.Short));
        assertTrue(Helper.isSubtype(PrimitiveTypes.Float, PrimitiveTypes.Double));
        assertTrue(Helper.isSubtype(PrimitiveTypes.Integer, PrimitiveTypes.Integer));
        assertFalse(Helper.isSubtype(PrimitiveTypes.Long, PrimitiveTypes.Integer));
        assertFalse(Helper.isSubtype(PrimitiveTypes.Boolean, PrimitiveTypes.Integer));
        assertFalse(Helper.isSubtype(PrimitiveTypes.Integer, Types.Integer));
        assertFalse(Helper.isSubtype(Types.Integer, PrimitiveTypes.Integer));
    }

    @Test
    public void ordersArraysByTheirElements() {
        assertTrue(Helper.isSubtype(Types.String.makeArrayType(), Types.Object.makeArrayType()));
        assertTrue(Helper.isSubtype(Types.String.makeArrayType(), Types.Object));
        assertTrue(Helper.isSubtype(Types.String.makeArrayType(), Type.of(Serializable.class)));
        assertTrue(Helper.isSubtype(Types.String.makeArrayType(), Type.of(Cloneable.class)));
        assertTrue(Helper.isSubtype(PrimitiveTypes.Integer.makeArrayType(), PrimitiveTypes.Integer.makeArrayType()));
        assertFalse(Helper.isSubtype(Types.Object.makeArrayType(), Types.String.makeArrayType()));
        assertFalse(Helper.isSubtype(PrimitiveTypes.Integer.makeArrayType(), PrimitiveTypes.Long.makeArrayType()));
        assertFalse(Helper.isSubtype(PrimitiveTypes.Integer.makeArrayType(), Types.Object.makeArrayType()));
        assertFalse(Helper.isSubtype(Types.Object, Types.String.makeArrayType()));
    }

    @Test
    public void ordersParameterizedTypesByTheirArguments() {
        assertTrue(Helper.isSubtype(arrayListOf(Types.String), listOf(Types.String)));
        assertTrue(Helper.isSubtype(arrayListOf(Types.String), collectionOf(Types.String)));
        assertTrue(Helper.isSubtype(listOf(Types.String), listOf(Types.String)));
        assertFalse(Helper.isSubtype(listOf(Types.String), listOf(Types.Object)));
        assertFalse(Helper.isSubtype(arrayListOf(Types.Integer), listOf(Types.Number)));
        assertFalse(Helper.isSubtype(collectionOf(Types.String), listOf(Types.String)));
    }

    @Test
    public void ordersParameterizedTypesByWildcardContainment() {
        final Type<?> extendsNumber = listOf(Type.makeExtendsWildcard(Types.Number));
        final Type<?> superInteger = listOf(Type.makeSuperWildcard(Types.Integer));
        final Type<?> anything = listOf(Type.makeWildcard());

        assertTrue(Helper.isSubtype(listOf(Types.Integer), extendsNumber));
        assertTrue(Helper.isSubtype(listOf(Types.Number), extendsNumber));
        assertFalse(Helper.isSubtype(listOf(Types.String), extendsNumber));
        assertTrue(Helper.isSubtype(listOf(Types.Number), superInteger));
        assertTrue(Helper.isSubtype(listOf(Types.Integer), superInteger));
        assertFalse(Helper.isSubtype(listOf(Types.Long), superInteger));
        assertTrue(Helper.isSubtype(listOf(Types.String), anything));
        assertTrue(Helper.isSubtype(extendsNumber, anything));
        assertFalse(Helper.isSubtype(anything, listOf(Types.String)));
        assertTrue(Helper.isSubtype(arrayListOf(Types.Integer), extendsNumber));
    }

    @Test
    public void treatsRawTypesAsUncheckedSubtypes() {
        final Type<?> raw = Type.of(List.class).getErasedType();

        assertTrue(Helper.isSubtypeUnchecked(raw, listOf(Types.String)));
        assertTrue(Helper.isSubtypeUnchecked(Type.of(ArrayList.class).getErasedType(), listOf(Types.String)));
        assertTrue(Helper.isSubtypeUnchecked(listOf(Types.String), raw));
        assertTrue(Helper.isSubtypeUnchecked(Types.Integer, Types.Number));
        assertFalse(Helper.isSubtypeUnchecked(Types.String, Types.Number));
    }

    @Test
    public void assignsAndConvertsBetweenPrimitiveAndBoxedTypes() {
        assertTrue(Helper.isAssignable(PrimitiveTypes.Integer, PrimitiveTypes.Long));
        assertTrue(Helper.isAssignable(PrimitiveTypes.Integer, PrimitiveTypes.Integer));
        assertFalse(Helper.isAssignable(PrimitiveTypes.Long, PrimitiveTypes.Integer));
        assertTrue(Helper.isAssignable(Types.Integer, Types.Number));
        assertFalse(Helper.isAssignable(Types.Number, Types.Integer));

        assertTrue(Helper.isConvertible(PrimitiveTypes.Integer, Types.Integer));
        assertTrue(Helper.isConvertible(Types.Integer, PrimitiveTypes.Integer));
        assertTrue(Helper.isConvertible(PrimitiveTypes.Integer, Types.Number));
        assertTrue(Helper.isConvertible(PrimitiveTypes.Integer, Types.Object));
        assertTrue(Helper.isConvertible(Types.Integer, PrimitiveTypes.Long));
        assertFalse(Helper.isConvertible(PrimitiveTypes.Integer, Types.String));
        assertFalse(Helper.isConvertible(Types.String, PrimitiveTypes.Integer));
        assertFalse(Helper.isConvertible(PrimitiveTypes.Boolean, PrimitiveTypes.Integer));
        assertTrue(Helper.isConvertible(Types.String, Type.of(CharSequence.class)));
    }

    @Test
    public void comparesTypesForIdentity() {
        assertTrue(Helper.isSameType(Types.String, Types.String));
        assertFalse(Helper.isSameType(Types.String, Types.Object));
        assertTrue(Helper.isSameType(listOf(Types.String), listOf(Types.String)));
        assertFalse(Helper.isSameType(listOf(Types.String), listOf(Types.Object)));
        assertFalse(Helper.isSameType(listOf(Types.String), Type.of(List.class)));
        assertTrue(Helper.isSameType(Types.String.makeArrayType(), Types.String.makeArrayType()));
        assertFalse(Helper.isSameType(Types.String.makeArrayType(), Types.Object.makeArrayType()));
        assertFalse(Helper.isSameType(PrimitiveTypes.Integer, Types.Integer));
        assertFalse(Helper.isSameType(
            Type.makeExtendsWildcard(Types.Number),
            Type.makeSuperWildcard(Types.Number)));
    }

    @Test
    public void erasesGenericTypesToTheirClasses() {
        assertEquals(Type.of(List.class), Helper.erasure(listOf(Types.String)));
        assertEquals(Types.String, Helper.erasure(Types.String));
        assertEquals(Types.String.makeArrayType(), Helper.erasure(Types.String.makeArrayType()));
        assertEquals(Type.of(List.class).makeArrayType(), Helper.erasure(listOf(Types.String).makeArrayType()));
        assertEquals(Type.of(List.class), Helper.erasureRecursive(listOf(listOf(Types.String))));
        assertEquals(PrimitiveTypes.Integer, Helper.erasure(PrimitiveTypes.Integer));

        final TypeList erased = Helper.erasure(Type.list(listOf(Types.String), Types.Integer));

        assertEquals(2, erased.size());
        assertEquals(Type.of(List.class), erased.get(0));
        assertEquals(Types.Integer, erased.get(1));
        assertEquals(Type.of(List.class), Helper.erasureRecursive(Type.list(listOf(Types.String))).get(0));
    }

    @Test
    public void viewsTypesAsTheirSupertypes() {
        final Type<?> viewed = Helper.asSuper(arrayListOf(Types.String), Type.of(Collection.class));

        assertNotNull(viewed);
        assertEquals(Type.of(Collection.class), viewed.getGenericTypeDefinition());
        assertEquals(Types.String, viewed.getTypeBindings().getBoundType(0));
        assertSame(Types.Number, Helper.asSuper(Types.Integer, Types.Number));
        assertSame(Types.Object, Helper.asSuper(Types.String, Types.Object));
        assertNull(Helper.asSuper(Types.String, Types.Number));
        assertNull(Helper.asSuper(Types.Object, Types.String));
    }

    @Test
    public void findsSuperTypesAndInterfaces() {
        assertSame(Types.Number, Helper.superType(Types.Integer));
        assertSame(Types.Object, Helper.superType(Types.Number));
        assertNull(Helper.superType(Types.Object));
        assertTrue(Helper.interfaces(Types.String).contains(Type.of(CharSequence.class)));
        assertTrue(Helper.interfaces(Types.String).contains(Type.of(Serializable.class)));
        assertTrue(Helper.interfaces(Types.Object).isEmpty());
        assertFalse(Helper.interfaces(Type.of(List.class)).isEmpty());
    }

    @Test
    public void computesTheClosureOfASupertypeHierarchy() {
        final com.strobel.collections.ImmutableList<Type<?>> closure = Helper.closure(Types.Integer);

        assertTrue(closure.contains(Types.Integer));
        assertTrue(closure.contains(Types.Number));
        assertTrue(closure.contains(Types.Object));
        assertTrue(any(closure, Type.of(Comparable.class)));
        assertTrue(Helper.closure(Types.Object).contains(Types.Object));
    }

    private static boolean any(final Iterable<Type<?>> types, final Type<?> definition) {
        for (final Type<?> type : types) {
            if (type.isGenericType() ? type.getGenericTypeDefinition().equals(definition) : type.equals(definition)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void ranksTypesByDepthAndOrdersThemForSpecialization() {
        assertTrue(Helper.rank(Types.Integer) > Helper.rank(Types.Number));
        assertTrue(Helper.rank(Types.Number) > Helper.rank(Types.Object));
        assertTrue(Helper.precedes(Types.Integer, Types.Number));
        assertFalse(Helper.precedes(Types.Number, Types.Integer));
        assertTrue(Helper.precedes(Types.Integer, Types.Object));
    }

    @Test
    public void reportsWhetherTypesAreReifiable() {
        assertTrue(Helper.isReifiable(Types.String));
        assertTrue(Helper.isReifiable(PrimitiveTypes.Integer));
        assertTrue(Helper.isReifiable(Type.of(List.class)));
        assertTrue(Helper.isReifiable(Types.String.makeArrayType()));

        // Parameterized types are reified by this library, so only unbounded arguments prevent instantiation.
        assertTrue(Helper.isReifiable(listOf(Types.String)));
        assertTrue(Helper.isReifiable(listOf(Types.String).makeArrayType()));
        assertTrue(Helper.isReifiable(listOf(Type.makeExtendsWildcard(Types.Number))));
        assertFalse(Helper.isReifiable(listOf(Type.makeWildcard())));
    }

    @Test
    public void hashesEquivalentTypesAlike() {
        assertEquals(Helper.hashCode(listOf(Types.String)), Helper.hashCode(listOf(Types.String)));
        assertEquals(Helper.hashCode(Types.String), Helper.hashCode(Types.String));
        assertEquals(Helper.hashCode(Types.String.makeArrayType()), Helper.hashCode(Types.String.makeArrayType()));
        assertEquals(
            Helper.hashCode(Type.makeExtendsWildcard(Types.Number)),
            Helper.hashCode(Type.makeExtendsWildcard(Types.Number)));
    }

    @Test
    public void substitutesTypeArguments() {
        final Type<?> variable = Type.of(List.class).getGenericTypeParameters().get(0);
        final Type<?> substituted = Helper.substitute(
            variable.makeArrayType(),
            Type.list(variable),
            Type.list(Types.String));

        assertEquals(Types.String.makeArrayType(), substituted);
        assertSame(Types.Integer, Helper.substitute(Types.Integer, Type.list(variable), Type.list(Types.String)));
    }

    @Test
    public void capturesWildcardArguments() {
        final Type<?> captured = Helper.capture(listOf(Type.makeExtendsWildcard(Types.Number)));

        assertNotNull(captured);
        assertEquals(Type.of(List.class), captured.getGenericTypeDefinition());
        assertTrue(captured.getTypeArguments().get(0) instanceof ICapturedType);
        assertEquals(Types.Number, captured.getTypeArguments().get(0).getExtendsBound());
        assertEquals(captured.getTypeArguments().get(0), Helper.capture(captured).getTypeArguments().get(0));
        assertEquals(Types.String, Helper.capture(Types.String));

        final Type<?> exact = listOf(Types.String);

        assertEquals(exact, Helper.capture(exact));
    }

    @Test
    public void unionsListsOfTypesWithoutDuplicates() {
        final com.strobel.collections.ImmutableList<Type<?>> first =
            com.strobel.collections.ImmutableList.<Type<?>>of(Types.Integer, Types.Number);
        final com.strobel.collections.ImmutableList<Type<?>> second =
            com.strobel.collections.ImmutableList.<Type<?>>of(Types.Integer, Types.Object);
        final com.strobel.collections.ImmutableList<Type<?>> union = Helper.union(first, second);

        assertTrue(union.contains(Types.Integer));
        assertTrue(union.contains(Types.Number));
        assertTrue(union.contains(Types.Object));
        assertEquals(3, union.size());
        assertEquals(second.size(), Helper.union(com.strobel.collections.ImmutableList.<Type<?>>empty(), second).size());
    }

    @Test
    public void decidesWhetherTypesShareAPackage() {
        assertTrue(Helper.inSamePackage(Types.String, Types.Integer));
        assertFalse(Helper.inSamePackage(Types.String, Type.of(List.class)));
        assertTrue(Helper.inSamePackage(Type.of(List.class), Type.of(ArrayList.class)));
    }

    @Test
    public void containsWildcardsAndEquivalentArguments() {
        final Type<?> extendsNumber = Type.makeExtendsWildcard(Types.Number);
        final Type<?> superInteger = Type.makeSuperWildcard(Types.Integer);

        assertTrue(Helper.containsType(extendsNumber, Types.Integer));
        assertTrue(Helper.containsType(extendsNumber, extendsNumber));
        assertFalse(Helper.containsType(extendsNumber, Types.String));
        assertTrue(Helper.containsType(superInteger, Types.Number));
        assertFalse(Helper.containsType(superInteger, Types.Long));
        assertTrue(Helper.containsType(Type.makeWildcard(), Types.String));
        assertTrue(Helper.containsType(Types.String, Types.String));
        assertFalse(Helper.containsType(Types.String, Types.Object));
        assertTrue(Helper.containsTypeEquivalent(Type.list(Types.String), Type.list(Types.String)));
        assertFalse(Helper.containsTypeEquivalent(Type.list(Types.String), Type.list(Types.Integer)));
        assertFalse(Helper.containsTypeEquivalent(Type.list(Types.String), TypeList.empty()));
    }

    @Test
    public void reportsMembersInheritedIntoTypes() {
        final MethodInfo publicMethod = Type.of(Parent.class).getMethod("open");

        assertTrue(Helper.isInheritedIn(Type.of(Child.class), publicMethod));
        assertTrue(Helper.isInheritedIn(Type.of(Parent.class), publicMethod));
    }

    public static class Parent {
        public int open() {
            return 1;
        }
    }

    public static class Child extends Parent {
    }
}
