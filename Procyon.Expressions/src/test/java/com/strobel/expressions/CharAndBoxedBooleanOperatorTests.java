package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;

public class CharAndBoxedBooleanOperatorTests {
    @Test
    public void boxedBooleansCombineLikeUnboxedOnes() throws Throwable {
        final ParameterExpression left = parameter(Types.Boolean, "left");
        final ParameterExpression right = parameter(Types.Boolean, "right");
        final MethodHandle both = lambda(and(left, right), left, right).compileHandle();
        final MethodHandle either = lambda(or(left, right), left, right).compileHandle();

        for (final Boolean a : new Boolean[] { false, true }) {
            for (final Boolean b : new Boolean[] { false, true }) {
                assertEquals(a && b, both.invokeWithArguments(a, b));
                assertEquals(a || b, either.invokeWithArguments(a, b));
            }
        }
    }

    @Test
    public void appliesArithmeticAndBitOperatorsToCharacters() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Character, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Character, "right");
        final char a = 'z';
        final char b = 7;
        final BinaryExpression[] operations = {
            add(left, right), subtract(left, right), multiply(left, right), divide(left, right),
            modulo(left, right), and(left, right), or(left, right), exclusiveOr(left, right)
        };
        final int[] expected = { a + b, a - b, a * b, a / b, a % b, a & b, a | b, a ^ b };

        for (int i = 0; i < operations.length; i++) {
            final Object result = lambda(operations[i], left, right).compileHandle().invokeWithArguments(a, b);
            final int actual = result instanceof Character ? (Character) result : ((Number) result).intValue();

            assertEquals(operations[i].getNodeType().name(), expected[i], actual);
        }
    }
}
