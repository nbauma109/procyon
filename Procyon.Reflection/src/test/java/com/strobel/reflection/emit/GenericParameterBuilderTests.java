package com.strobel.reflection.emit;

import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.CallingConvention;
import com.strobel.reflection.MemberType;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** A type variable of a type being built answers questions about its bounds, but has no members of its own. */
public class GenericParameterBuilderTests {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private static GenericParameterBuilder<?> variable(final Type<?> bound) {
        final TypeBuilder<?> owner = new TypeBuilder<>(
            "com.strobel.reflection.emit.Variable" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC,
            Types.Object,
            TypeList.empty(),
            MethodHandles.lookup()
        );
        final GenericParameterBuilder<?> variable = owner.defineGenericParameters("T")[0];

        variable.setBaseTypeConstraint(bound);

        return variable;
    }

    @Test
    public void aTypeVariableHasNoMembers() {
        final GenericParameterBuilder<?> variable = variable(Types.Number);
        final java.util.Set<BindingFlags> flags = BindingFlags.PublicAll;
        final java.util.Set<MemberType> memberTypes = EnumSet.of(MemberType.Method);

        assertThrows(UnsupportedOperationException.class, () -> variable.getConstructors(flags));
        assertThrows(UnsupportedOperationException.class,
                     () -> variable.getConstructor(flags, CallingConvention.Standard));
        assertThrows(UnsupportedOperationException.class, () -> variable.getFields(flags));
        assertThrows(UnsupportedOperationException.class, () -> variable.getField("value", flags));
        assertThrows(UnsupportedOperationException.class, () -> variable.getMembers(flags, memberTypes));
        assertThrows(UnsupportedOperationException.class, () -> variable.getMember("value", flags, memberTypes));
        assertThrows(UnsupportedOperationException.class,
                     () -> variable.getMethod("toString", flags, CallingConvention.Standard));
        assertThrows(UnsupportedOperationException.class,
                     () -> variable.getMethods(flags, CallingConvention.Standard));
        assertThrows(UnsupportedOperationException.class, () -> variable.getNestedType("Inner", flags));
        assertThrows(UnsupportedOperationException.class, () -> variable.getNestedTypes(flags));
        assertThrows(UnsupportedOperationException.class, variable::getPackage);
    }

    @Test
    public void aTypeVariableSpeaksForItsBounds() {
        final GenericParameterBuilder<?> variable = variable(Types.Number);

        assertTrue(variable.isGenericParameter());
        assertFalse(variable.isGenericType());
        assertFalse(variable.isGenericTypeDefinition());
        assertFalse(variable.isCompoundType());
        assertEquals(0, variable.getGenericParameterPosition());
        assertSame(Types.Number, variable.getBaseType());
        assertTrue(variable.isSubTypeOf(Types.Number));
        assertTrue(variable.isSubTypeOf(Types.Object));
        assertFalse(variable.isSubTypeOf(Types.String));
        assertFalse(variable.implementsInterface(Type.of(Comparable.class)));
        assertTrue(variable.isAssignableFrom(variable));
        assertTrue(variable.isEquivalentTo(variable));
        assertFalse(variable.isEquivalentTo(Types.Number));
        assertEquals(variable.getFullName(), variable.getFullName());
        assertEquals("T", variable.getName());
        assertTrue(variable.appendGenericSignature(new StringBuilder()).toString().startsWith("T"));
        assertTrue(variable.getTypeArguments().isEmpty());
    }
}
