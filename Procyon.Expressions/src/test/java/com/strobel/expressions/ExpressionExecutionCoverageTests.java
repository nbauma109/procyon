package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class ExpressionExecutionCoverageTests extends AbstractExpressionTest {
    @Test
    public void evaluatesIntegerBitwiseAndShiftOperators() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Integer, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Integer, "right");
        final ExpressionType[] operators = {
            ExpressionType.And, ExpressionType.Or, ExpressionType.ExclusiveOr,
            ExpressionType.LeftShift, ExpressionType.RightShift, ExpressionType.UnsignedRightShift
        };
        final int[] expected = {-32 & 3, -32 | 3, -32 ^ 3, -32 << 3, -32 >> 3, -32 >>> 3};
        for (int index = 0; index < operators.length; index++) {
            final Expression expression = makeBinary(operators[index], left, right);
            final MethodHandle handle = lambda(expression, left, right).compileHandle();
            assertEquals(operators[index].name(), expected[index], (int) handle.invokeExact(-32, 3));
            assertRendered(expression);
        }
    }

    @Test
    public void evaluatesLongBitwiseAndShiftOperators() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Long, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Long, "right");
        final ExpressionType[] operators = {
            ExpressionType.And, ExpressionType.Or, ExpressionType.ExclusiveOr
        };
        final long[] expected = {-32L & 3L, -32L | 3L, -32L ^ 3L};
        for (int index = 0; index < operators.length; index++) {
            final Expression expression = makeBinary(operators[index], left, right);
            final MethodHandle handle = lambda(expression, left, right).compileHandle();
            assertEquals(operators[index].name(), expected[index], (long) handle.invokeExact(-32L, 3L));
            assertRendered(expression);
        }
        final ParameterExpression count = parameter(PrimitiveTypes.Integer, "count");
        assertEquals(-32L << 3, (long) lambda(leftShift(left, count), left, count).compileHandle().invokeExact(-32L, 3));
        assertEquals(-32L >> 3, (long) lambda(rightShift(left, count), left, count).compileHandle().invokeExact(-32L, 3));
        assertEquals(-32L >>> 3, (long) lambda(unsignedRightShift(left, count), left, count).compileHandle().invokeExact(-32L, 3));
    }

    @Test
    public void evaluatesCompoundIntegerAssignments() throws Throwable {
        final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
        final ExpressionType[] operators = {
            ExpressionType.AddAssign, ExpressionType.SubtractAssign, ExpressionType.MultiplyAssign,
            ExpressionType.DivideAssign, ExpressionType.ModuloAssign, ExpressionType.AndAssign,
            ExpressionType.OrAssign, ExpressionType.ExclusiveOrAssign, ExpressionType.LeftShiftAssign,
            ExpressionType.RightShiftAssign, ExpressionType.UnsignedRightShiftAssign
        };
        final int[] expected = {
            -32 + 3, -32 - 3, -32 * 3, -32 / 3, -32 % 3, -32 & 3,
            -32 | 3, -32 ^ 3, -32 << 3, -32 >> 3, -32 >>> 3
        };
        for (int index = 0; index < operators.length; index++) {
            final Expression operation = makeBinary(operators[index], value, constant(3));
            final Expression body = block(variables(value), assign(value, constant(-32)), operation, value);
            assertResultEquals(body, expected[index]);
            assertRendered(body);
        }
    }

    @Test
    public void evaluatesIncrementAndDecrementExpressions() throws Throwable {
        final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
        assertResultEquals(block(variables(value), assign(value, constant(5)), preIncrementAssign(value)), 6);
        assertResultEquals(block(variables(value), assign(value, constant(5)), postIncrementAssign(value)), 5);
        assertResultEquals(block(variables(value), assign(value, constant(5)), preDecrementAssign(value)), 4);
        assertResultEquals(block(variables(value), assign(value, constant(5)), postDecrementAssign(value)), 5);
        assertResultEquals(block(variables(value), assign(value, constant(5)), postDecrementAssign(value), value), 4);
        assertResultEquals(block(variables(value), assign(value, constant(5)), postIncrementAssign(value), value), 6);
        assertResultEquals(not(constant(5)), ~5);
        assertResultEquals(not(constant(5L)), ~5L);
    }

    @Test
    public void evaluatesReferenceAndTypeTests() throws Throwable {
        final ParameterExpression left = parameter(Types.Object, "left");
        final ParameterExpression right = parameter(Types.Object, "right");
        final Object first = new StringBuilder("value");
        final Object second = new StringBuilder("value");

        final MethodHandle equality = lambda(referenceEqual(left, right), left, right).compileHandle();
        final MethodHandle inequality = lambda(referenceNotEqual(left, right), left, right).compileHandle();
        assertTrue((boolean) equality.invokeExact(first, first));
        assertFalse((boolean) equality.invokeExact(first, second));
        assertTrue((boolean) inequality.invokeExact(first, second));
        assertFalse((boolean) inequality.invokeExact(first, first));

        final Expression instance = instanceOf(left, Types.String);
        final MethodHandle typeTest = lambda(instance, left).compileHandle();
        assertTrue((boolean) typeTest.invokeExact((Object) "value"));
        assertFalse((boolean) typeTest.invokeExact(first));
        assertFalse((boolean) typeTest.invokeExact((Object) null));
        assertRendered(instance);
    }

    @Test
    public void evaluatesArrayConstructionAndIndexing() throws Throwable {
        final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(3), constant(7), constant(11));
        assertResultEquals(arrayLength(array), 3);
        assertResultEquals(arrayIndex(array, constant(1)), 7);
        assertRendered(array);
        assertRendered(newArrayBounds(Types.String, constant(2)));
    }

    @Test
    public void evaluatesConcatenationAndNestedArithmetic() throws Throwable {
        final Expression text = concat(constant("value="), constant(42), constant("!"));
        assertResultEquals(text, "value=42!");
        assertRendered(text);
        final Expression arithmetic = makeBinary(ExpressionType.Add,
            new Expression[]{constant(2), constant(3), constant(5), constant(7)});
        assertResultEquals(arithmetic, 17);
        assertRendered(arithmetic);
    }

    private static void assertRendered(final Expression expression) {
        assertFalse(expression.toString().isEmpty());
        assertFalse(expression.getDebugView().isEmpty());
    }
}
