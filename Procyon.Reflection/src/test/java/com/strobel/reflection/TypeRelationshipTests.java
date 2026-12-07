package com.strobel.reflection;

import org.junit.Test;

import java.io.Serializable;
import java.util.List;

import static org.junit.Assert.*;

public class TypeRelationshipTests {
    public static class Parent {
        public Number value() {
            return 1;
        }

        protected int protectedValue() {
            return 2;
        }

        int packageValue() {
            return privateValue() - 1;
        }

        private int privateValue() {
            return 4;
        }
    }

    public static class Child extends Parent {
        @Override
        public Integer value() {
            return 5;
        }

        public int different() {
            return 6;
        }
    }

    @Test
    public void comparesTypeListsAndWildcardBounds() {
        final Type<?> extendsNumber = Type.makeExtendsWildcard(Types.Number);
        final Type<?> extendsInteger = Type.makeExtendsWildcard(Types.Integer);
        final Type<?> superNumber = Type.makeSuperWildcard(Types.Number);
        final Type<?> superInteger = Type.makeSuperWildcard(Types.Integer);
        final Type<?> unbounded = Type.makeWildcard();

        assertTrue(Helper.areSameTypes(TypeList.empty(), TypeList.empty()));
        assertTrue(Helper.areSameTypes(Type.list(Types.String, Types.Number), Type.list(Types.String, Types.Number)));
        assertFalse(Helper.areSameTypes(Type.list(Types.String), Type.list(Types.String, Types.Number)));
        assertFalse(Helper.areSameTypes(Type.list(Types.String), Type.list(Types.Number)));
        assertTrue(Helper.isSameWildcard(unbounded, Type.makeWildcard()));
        assertTrue(Helper.isSameWildcard(extendsNumber, Type.makeExtendsWildcard(Types.Number)));
        assertFalse(Helper.isSameWildcard(extendsNumber, extendsInteger));
        assertFalse(Helper.isSameWildcard(extendsNumber, superNumber));
        assertTrue(Helper.isSameWildcard(superNumber, Type.makeSuperWildcard(Types.Number)));
        assertFalse(Helper.isSameWildcard(superNumber, superInteger));
        assertFalse(Helper.isSameWildcard(Types.Number, extendsNumber));
        assertFalse(Helper.isSameWildcard(unbounded, extendsNumber));
    }

    @Test
    public void comparesArgumentsAndComputesBounds() {
        assertTrue(Helper.hasSameArgs(TypeList.empty(), TypeList.empty()));
        assertTrue(Helper.hasSameArgs(Type.list(Types.String, Types.Integer), Type.list(Types.String, Types.Integer)));
        assertFalse(Helper.hasSameArgs(Type.list(Types.String), Type.list(Types.Integer)));
        assertFalse(Helper.hasSameArgs(Type.list(Types.String), TypeList.empty()));
        assertTrue(Helper.containsType(TypeList.empty(), TypeList.empty()));
        assertTrue(Helper.containsType(Type.list(Types.String), Type.list(Types.String)));
        assertFalse(Helper.containsType(Type.list(Types.String), Type.list(Types.Integer)));
        assertFalse(Helper.containsType(Type.list(Types.String), TypeList.empty()));

        assertSame(Types.String, Helper.glb(Types.String, null));
        assertNull(Helper.glb(PrimitiveTypes.Integer, Types.Number));
        assertSame(Types.String, Helper.glb(Types.String, Types.Object));
        assertSame(Types.String, Helper.glb(Types.Object, Types.String));
        assertSame(Types.String, Helper.elementType(Types.String.makeArrayType()));
        assertSame(Types.String, Helper.elementType(Type.makeExtendsWildcard(Types.String.makeArrayType())));
        assertNull(Helper.elementType(Types.String));
        assertSame(Types.Number, Helper.upperBound(Type.makeExtendsWildcard(Types.Number)));
        assertSame(Types.Integer, Helper.lowerBound(Type.makeSuperWildcard(Types.Integer)));
    }

    @Test
    public void resolvesInheritanceAndCovariantReturns() {
        final Type<?> parent = Type.of(Parent.class);
        final Type<?> child = Type.of(Child.class);
        final MethodInfo ancestor = parent.getMethod("value");
        final MethodInfo override = child.getMethod("value");
        assertTrue(Helper.overrides(override, ancestor));
        assertFalse(Helper.overrides(ancestor, override));
        assertTrue(Helper.overrides(override, ancestor, true));
        assertTrue(Helper.overrides(override, ancestor, false));
        assertFalse(Helper.overrides(child.getMethod("different"), ancestor));
        assertTrue(Helper.covariantReturnType(Types.Integer, Types.Number));
        assertFalse(Helper.covariantReturnType(Types.Number, Types.Integer));
        assertFalse(Helper.covariantReturnType(PrimitiveTypes.Integer, PrimitiveTypes.Long));

        final MethodInfo privateMethod = parent.getMethod("privateValue", BindingFlags.AllDeclared);
        final MethodInfo protectedMethod = parent.getMethod("protectedValue", BindingFlags.AllDeclared);
        final MethodInfo packageMethod = parent.getMethod("packageValue", BindingFlags.AllDeclared);
        assertTrue(Helper.isInheritedIn(child, ancestor));
        assertFalse(Helper.isInheritedIn(null, ancestor));
        assertFalse(Helper.isInheritedIn(child, privateMethod));
        assertTrue(Helper.isInheritedIn(parent, privateMethod));
        assertTrue(Helper.isInheritedIn(child, protectedMethod));
        assertFalse(Helper.isInheritedIn(Type.of(Runnable.class), protectedMethod));
        assertTrue(Helper.isInheritedIn(child, packageMethod));
        assertTrue(Helper.inSamePackage(parent, child));
        assertFalse(Helper.inSamePackage(parent, Types.String));
        assertFalse(Helper.isInheritedIn(Types.String, packageMethod));
    }

    @Test
    public void comparesCompoundAndErasedTypes() {
        final Type<?> compound = Type.makeCompoundType(Types.Object,
            Type.list(Type.of(Serializable.class), Type.of(CharSequence.class)));
        assertTrue(Helper.isSubtype(Types.String, compound));
        assertFalse(Helper.isSubtype(Types.Integer, compound));
        assertTrue(Helper.isSuperType(Types.Number, Types.Integer));
        assertFalse(Helper.isSuperType(Types.Integer, Types.Number));

        final Type<?> list = Type.of(List.class).makeGenericType(Types.String);
        assertEquals(List.class, Helper.erasure(list).getErasedClass());
        assertEquals(List[].class, Helper.erasureRecursive(list.makeArrayType()).getErasedClass());
        assertTrue(Helper.areSameTypes(TypeList.empty(), Helper.erasure(TypeList.empty())));
        assertEquals(List.class, Helper.erasure(Type.list(list)).get(0).getErasedClass());
        assertTrue(Helper.rank(Type.of(Child.class)) > Helper.rank(Type.of(Parent.class)));
        assertTrue(Helper.precedes(Type.of(Child.class), Type.of(Parent.class)));
        assertFalse(Helper.precedes(Type.of(Parent.class), Type.of(Child.class)));
    }
}
