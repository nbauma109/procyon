package com.strobel.reflection;

import org.junit.Test;

import static org.junit.Assert.*;

public class TypeBindingsTests {
    public static class Pair<F, S> {
    }

    public static class Other<T> {
    }

    private static TypeList pairParameters() {
        return Type.of(Pair.class).getGenericTypeParameters();
    }

    @Test
    public void describesUnboundParameters() {
        final TypeList parameters = pairParameters();
        final TypeBindings bindings = TypeBindings.createUnbound(parameters);
        assertEquals(2, bindings.size());
        assertFalse(bindings.isEmpty());
        assertEquals(parameters, bindings.getGenericParameters());
        assertEquals(parameters, bindings.getBoundTypes());
        assertTrue(bindings.hasUnboundParameters());
        assertFalse(bindings.hasBoundParameters());
        assertFalse(bindings.hasConcreteParameters());
        assertTrue(bindings.containsGenericParameter(parameters.get(0)));
        assertFalse(bindings.containsGenericParameter(null));
        assertFalse(bindings.containsBoundType(null));
    }

    @Test
    public void describesConcreteAndPartiallyBoundParameters() {
        final TypeList parameters = pairParameters();
        final Type<?> first = parameters.get(0);
        final Type<?> second = parameters.get(1);
        final TypeBindings bindings = TypeBindings.createUnbound(parameters)
            .withAdditionalBinding(first, Types.String);
        assertSame(first, bindings.getGenericParameter(0));
        assertSame(Types.String, bindings.getBoundType(first));
        assertSame(second, bindings.getBoundType(second));
        assertTrue(bindings.hasConcreteParameter(first));
        assertFalse(bindings.hasConcreteParameter(second));
        assertTrue(bindings.hasBoundParameter(first));
        assertFalse(bindings.hasBoundParameter(second));
        assertTrue(bindings.hasBoundParameters());
        assertTrue(bindings.hasConcreteParameters());
        assertTrue(bindings.hasUnboundParameters());
    }

    @Test
    public void projectsBindingsInRequestedOrder() {
        final TypeList parameters = pairParameters();
        final Type<?> first = parameters.get(0);
        final Type<?> second = parameters.get(1);
        final Type<?> other = Type.of(Other.class).getGenericTypeParameters().get(0);
        final TypeBindings bindings = TypeBindings.create(parameters, Types.String, Types.Integer);
        final TypeBindings projected = bindings.bindingsFor(Type.list(second, other, first));
        assertEquals(Type.list(second, other, first), projected.getGenericParameters());
        assertEquals(Type.list(Types.Integer, other, Types.String), projected.getBoundTypes());
        assertSame(TypeBindings.empty(), bindings.bindingsFor(TypeList.empty()));
        assertSame(second, bindings.findGenericParameter(second.getFullName()));
        assertSame(Types.Integer, bindings.findBoundType(second.getFullName()));
        assertNull(bindings.findGenericParameter("absent"));
        assertNull(bindings.findBoundType("absent"));
    }

    @Test
    public void extendsBindingsWithoutMutatingTheOriginal() {
        final TypeList parameters = pairParameters();
        final Type<?> first = parameters.get(0);
        final Type<?> second = parameters.get(1);
        final TypeBindings initial = TypeBindings.empty().withAdditionalParameter(first);
        assertSame(initial, initial.withAdditionalParameter(first));
        final TypeBindings extra = TypeBindings.empty().withAdditionalBinding(second, Types.Integer);
        final TypeBindings combined = initial.withAdditionalBindings(extra);
        assertEquals(1, initial.size());
        assertFalse(initial.containsGenericParameter(second));
        assertEquals(2, combined.size());
        assertSame(first, combined.getBoundType(first));
        assertSame(Types.Integer, combined.getBoundType(second));
        assertTrue(combined.containsBoundType(Types.Integer));
        assertFalse(combined.containsBoundType(Types.String));
    }

    @Test
    public void propagatesBindingsThroughParameterAliases() {
        final TypeList parameters = pairParameters();
        final Type<?> first = parameters.get(0);
        final Type<?> second = parameters.get(1);
        final TypeBindings aliases = TypeBindings.create(parameters, second, second);
        final TypeBindings resolved = aliases.withAdditionalBinding(second, Types.String);
        assertSame(second, aliases.getBoundType(first));
        assertSame(Types.String, resolved.getBoundType(first));
        assertSame(Types.String, resolved.getBoundType(second));
        assertFalse(resolved.hasUnboundParameters());
        assertTrue(resolved.hasConcreteParameters());
    }

    @Test
    public void comparesBindingsByParametersAndArguments() {
        final TypeList parameters = pairParameters();
        final TypeBindings first = TypeBindings.create(parameters, Types.String, Types.Integer);
        final TypeBindings equal = TypeBindings.create(parameters, Type.list(Types.String, Types.Integer));
        final TypeBindings different = TypeBindings.create(parameters, Types.Integer, Types.String);
        final TypeBindings reverse = TypeBindings.create(
            Type.list(parameters.get(1), parameters.get(0)), Types.String, Types.Integer);
        assertEquals(first, equal);
        assertEquals(first.hashCode(), equal.hashCode());
        assertNotEquals(first, different);
        assertNotEquals(first, reverse);
        assertNotEquals(first, TypeBindings.empty());
        assertEquals("", TypeBindings.empty().toString());
        assertTrue(first.toString().contains("String"));
        assertTrue(first.toString().contains("Integer"));
    }

    @Test
    public void rejectsInvalidBindings() {
        final TypeList parameters = pairParameters();
        final TypeList concrete = Type.list(Types.String);
        assertThrows(UnsupportedOperationException.class, () -> TypeBindings.create(parameters, concrete));
        assertThrows(IllegalArgumentException.class, () -> TypeBindings.createUnbound(concrete));
        final TypeBindings bindings = TypeBindings.createUnbound(parameters);
        assertThrows(UnsupportedOperationException.class, () -> bindings.getBoundType(Types.String));
    }
}
