package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.function.LongFunction;
import java.util.function.Supplier;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class RuntimeVariableExecutionTests {
    @Test
    public void exposesMutablePrimitiveAndReferenceArguments() {
        final Type<?>[] types = {
            PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
            PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Character,
            PrimitiveTypes.Float, PrimitiveTypes.Double, Types.String
        };
        final Object[] initial = {true, (byte) 1, (short) 2, 3, 4L, 'a', 5.5F, 6.5D, "first"};
        final Object[] replacement = {false, (byte) -1, (short) -2, -3, -4L, 'b', -5.5F, -6.5D, "second"};
        final ParameterExpression[] arguments = new ParameterExpression[types.length];
        for (int i = 0; i < types.length; i++) {
            arguments[i] = parameter(types[i], "value" + i);
        }

        final Delegate<?> compiled = lambda(runtimeVariables(arguments), arguments).compileDelegate();
        final IRuntimeVariables first = (IRuntimeVariables) compiled.invokeDynamic(initial);
        final IRuntimeVariables second = (IRuntimeVariables) compiled.invokeDynamic(initial);
        assertEquals(initial.length, first.size());
        for (int i = 0; i < initial.length; i++) {
            assertEquals(initial[i], first.get(i));
            first.set(i, replacement[i]);
            assertEquals(replacement[i], first.get(i));
            assertEquals(initial[i], second.get(i));
        }
    }

    @Test
    public void sharesVariablesBetweenNestedLambdasAndRuntimeViews() {
        final ParameterExpression parent = parameter(PrimitiveTypes.Integer, "parent");
        final ParameterExpression child = parameter(PrimitiveTypes.Long, "child");
        final Type<Supplier<IRuntimeVariables>> supplierType = supplierType();
        final LambdaExpression<Supplier<IRuntimeVariables>> view =
            lambda(supplierType, runtimeVariables(parent, child));
        final Type<LongFunction<Supplier<IRuntimeVariables>>> factoryType =
            Type.of(LongFunction.class).makeGenericType(supplierType);
        final Delegate<?> factory = lambda(lambda(factoryType, view, child), parent).compileDelegate();

        final LongFunction<?> childFactory = (LongFunction<?>) factory.invokeDynamic(12);
        final Supplier<?> supplier = (Supplier<?>) childFactory.apply(34L);
        final IRuntimeVariables first = (IRuntimeVariables) supplier.get();
        final IRuntimeVariables second = (IRuntimeVariables) supplier.get();
        assertEquals(12, first.get(0));
        assertEquals(34L, first.get(1));
        first.set(0, 56);
        second.set(1, 78L);
        assertEquals(56, second.get(0));
        assertEquals(78L, first.get(1));
    }

    private static Type<Supplier<IRuntimeVariables>> supplierType() {
        return Type.of(Supplier.class).makeGenericType(Type.of(IRuntimeVariables.class));
    }

    @Test
    public void exposesAnEmptyRuntimeVariableView() {
        final Supplier<IRuntimeVariables> supplier = Expression.<Supplier<IRuntimeVariables>>lambda(
            supplierType(),
            runtimeVariables()
        ).compile();
        final IRuntimeVariables variables = supplier.get();
        assertEquals(0, variables.size());
        assertThrows(IndexOutOfBoundsException.class, () -> variables.get(0));
        assertThrows(IndexOutOfBoundsException.class, () -> variables.set(0, 1));
    }
}
