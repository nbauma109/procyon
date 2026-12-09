package com.strobel.reflection;

import com.strobel.reflection.emit.TypeBuilder;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class BinderRawArgumentTests {
    public static class Overloads {
        public static String pick(final Object value) {
            return "object " + value;
        }

        public static String pick(final List<String> value) {
            return "list " + value.size();
        }

        @SafeVarargs
        public static String many(final List<String>... values) {
            return "many" + values.length;
        }
    }

    private static final Type<Overloads> OVERLOADS = Type.of(Overloads.class);

    @Test
    public void aTypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "com.strobel.reflection.BuiltRaw", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

        builder.defineGenericParameters("T");

        final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, builder);

        assertNotNull(picked);
        assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
    }

    @Test
    public void anArrayOfATypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "com.strobel.reflection.BuiltRawArray", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

        builder.defineGenericParameters("T");

        final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, builder.makeArrayType());

        assertNotNull(picked);
        assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
    }

    @Test
    public void aConstructedTypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "com.strobel.reflection.BuiltBox", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

        builder.defineGenericParameters("T");

        final Type<?> constructed = builder.makeGenericType(Types.String);
        final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, constructed.makeArrayType());

        assertNotNull(picked);
        assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
    }

    @Test
    public void rawElementsFitAVariableArityParameterOfParameterizedTypes() {
        final Type<?> raw = Type.of(List.class);

        assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, raw));
        assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, raw, raw));
        assertNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, Types.String));
    }
}
