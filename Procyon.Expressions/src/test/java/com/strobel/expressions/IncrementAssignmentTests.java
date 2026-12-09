package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;

public class IncrementAssignmentTests {
    @Test
    public void incrementsAndDecrementsALocalInPlace() throws Throwable {
        final ParameterExpression value = parameter(PrimitiveTypes.Integer, "value");
        final MethodHandle up = lambda(block(assign(value, increment(value)), value), value).compileHandle();
        final MethodHandle down = lambda(block(assign(value, decrement(value)), value), value).compileHandle();

        assertEquals(11, up.invokeWithArguments(10));
        assertEquals(9, down.invokeWithArguments(10));
    }

    @Test
    public void storesTheResultOfAnotherOperandNotAnIncrementOfTheVariable() throws Throwable {
        final ParameterExpression value = parameter(PrimitiveTypes.Integer, "value");
        final MethodHandle decrementOther = lambda(
            block(assign(value, decrement(constant(5))), value), value).compileHandle();
        final MethodHandle incrementOther = lambda(
            block(assign(value, increment(constant(5))), value), value).compileHandle();

        assertEquals(4, decrementOther.invokeWithArguments(10));
        assertEquals(6, incrementOther.invokeWithArguments(10));
    }
}
