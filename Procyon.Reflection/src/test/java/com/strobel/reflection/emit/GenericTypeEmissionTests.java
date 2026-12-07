package com.strobel.reflection.emit;

import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.function.Function;

import static org.junit.Assert.*;

public class GenericTypeEmissionTests {
    @Test
    public void bindsAGeneratedGenericFunctionBeforeAndAfterCreation() {
        final TypeBuilder<Function<String, String>> builder = new TypeBuilder<>(
            "GeneratedGenericIdentity", Modifier.PUBLIC | Modifier.FINAL,
            Types.Object, TypeList.empty(), MethodHandles.lookup()
        );
        final GenericParameterBuilder<?> parameter = builder.defineGenericParameters("T")[0];
        final Type<?> function = Type.of(Function.class);
        builder.setInterfaces(Type.list(function.makeGenericType(parameter, parameter)));

        final MethodBuilder apply = builder.defineMethod("apply", Modifier.PUBLIC, parameter, Type.list(parameter));
        final CodeGenerator code = apply.getCodeGenerator();
        code.emitLoadArgument(0);
        code.emitReturn(parameter);

        final Type<?> stringFunction = builder.makeGenericType(Types.String);
        assertTrue(stringFunction.isGenericType());
        assertSame(builder, stringFunction.getGenericTypeDefinition());
        assertEquals(Type.list(Types.String), stringFunction.getTypeArguments());
        assertSame(Types.Object, stringFunction.getBaseType());
        assertEquals(function.makeGenericType(Types.String, Types.String), stringFunction.getExplicitInterfaces().get(0));
        assertTrue(stringFunction.isEquivalentTo(builder.makeGenericType(Types.String)));
        assertFalse(stringFunction.isEquivalentTo(builder.makeGenericType(Types.Integer)));

        final Type<Function<String, String>> generated = builder.createType();
        final Type<Function<String, String>> bound = generated.makeGenericType(Types.String);
        assertTrue(stringFunction.isEquivalentTo(bound));
        assertEquals(generated.getErasedClass(), stringFunction.getErasedClass());
        final Function<String, String> instance = bound.newInstance();
        assertEquals("identity", bound.getMethod("apply", Types.String).invoke(instance, "identity"));
        assertEquals("interface", instance.apply("interface"));
    }
}
