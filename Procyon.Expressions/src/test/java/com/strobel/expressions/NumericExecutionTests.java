package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class NumericExecutionTests extends AbstractExpressionTest {
    private static final ExpressionType[] OPERATORS = {
        ExpressionType.Add, ExpressionType.Subtract, ExpressionType.Multiply,
        ExpressionType.Divide, ExpressionType.Modulo
    };

    @Test
    public void executesLongArithmetic() throws Throwable {
        final long left = -31L;
        final long right = 3L;
        assertOperations(PrimitiveTypes.Long, left, right,
            new Object[]{left + right, left - right, left * right, left / right, left % right});
    }

    @Test
    public void executesFloatArithmetic() throws Throwable {
        final float left = -7.5f;
        final float right = 2.0f;
        assertOperations(PrimitiveTypes.Float, left, right,
            new Object[]{left + right, left - right, left * right, left / right, left % right});
    }

    @Test
    public void executesDoubleArithmetic() throws Throwable {
        final double left = -7.5d;
        final double right = 2.0d;
        assertOperations(PrimitiveTypes.Double, left, right,
            new Object[]{left + right, left - right, left * right, left / right, left % right});
    }

    @Test
    public void executesFloatingPointDivisionByZero() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Double, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Double, "right");
        final MethodHandle handle = lambda(divide(left, right), left, right).compileHandle();
        assertEquals(Double.POSITIVE_INFINITY, (double) handle.invokeExact(1.0d, 0.0d), 0.0d);
        assertEquals(Double.NEGATIVE_INFINITY, (double) handle.invokeExact(-1.0d, 0.0d), 0.0d);
        assertTrue(Double.isNaN((double) handle.invokeExact(0.0d, 0.0d)));
    }

    private static void assertOperations(final Type<?> type, final Object leftValue,
                                         final Object rightValue, final Object[] expected) throws Throwable {
        final ParameterExpression left = parameter(type, "left");
        final ParameterExpression right = parameter(type, "right");
        for (int index = 0; index < OPERATORS.length; index++) {
            final Expression expression = makeBinary(OPERATORS[index], left, right);
            final MethodHandle handle = lambda(expression, left, right).compileHandle();
            assertEquals(OPERATORS[index].name(), expected[index], handle.invokeWithArguments(leftValue, rightValue));
        }
    }
}
