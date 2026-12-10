package com.strobel.reflection;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** The behaviour described by the "Reflection Framework" and "Home" pages of the Procyon wiki. */
public class WikiReflectionTests {
    @Test
    public void aGenericClassGivesItsGenericTypeDefinition() {
        final Type<List> list = Type.of(List.class);

        assertTrue(list.isGenericTypeDefinition());
        assertTrue(Types.Map.isGenericTypeDefinition());
    }

    @Test
    public void bothWaysOfObtainingAnArrayTypeAreEquivalent() {
        assertEquals(Type.of(String[].class), Type.of(String.class).makeArrayType());
    }

    @Test
    public void typeArgumentsReplaceTheTypeVariablesInMembers() {
        final Type<Map> map = Type.of(Map.class);
        final Type<Map<String, Integer>> bound = map.makeGenericType(Types.String, Types.Integer);

        assertEquals("public abstract V put(K, V)", put(map));
        assertEquals("public abstract Object put(Object, Object)", put(map.getErasedType()));
        assertEquals("public abstract Integer put(String, Integer)", put(bound));
        assertEquals("[K, V]", bound.getGenericTypeDefinition().getGenericTypeParameters().toString());
        assertEquals("[java.lang.String, java.lang.Integer]", bound.getTypeArguments().toString());
    }

    @Test
    public void theNumberOfTypeArgumentsHasToMatch() {
        final Type<Map> map = Type.of(Map.class);

        assertThrows(RuntimeException.class, () -> map.makeGenericType(Types.String));
    }

    @Test
    public void wildcardsCarryTheirBounds() {
        assertEquals(Types.Object, Type.makeWildcard().getExtendsBound());
        assertEquals(Types.Number, Type.makeExtendsWildcard(Types.Number).getExtendsBound());
        assertEquals(Types.Number, Type.makeSuperWildcard(Types.Number).getSuperBound());
    }

    @Test
    public void aCompoundTypeCombinesABaseClassAndInterfaces() {
        final Type<?> compound = Type.makeCompoundType(
            Type.of(ArrayList.class).getErasedType(),
            Type.list(Types.Serializable, Type.of(Runnable.class))
        );

        assertTrue(compound.isCompoundType());
        assertEquals(Type.of(ArrayList.class).getErasedType(), compound.getBaseType());
        assertEquals(2, compound.getExplicitInterfaces().size());
    }

    private static String put(final Type<?> type) {
        return type.getMethod("put").toString();
    }
}
