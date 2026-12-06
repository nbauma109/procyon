package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.semantics.ResolveResult;
import org.junit.Test;

import static com.strobel.decompiler.languages.java.ast.BinaryOperatorType.*;
import static org.junit.Assert.*;

public class JavaResolverTests {
    private static final BinaryOperatorType[] ARITHMETIC = {ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULUS};
    private static final BinaryOperatorType[] BITWISE = {
        BITWISE_AND, BITWISE_OR, EXCLUSIVE_OR, SHIFT_LEFT, SHIFT_RIGHT, UNSIGNED_SHIFT_RIGHT
    };
    private static final BinaryOperatorType[] COMPARISONS = {
        LESS_THAN, LESS_THAN_OR_EQUAL, GREATER_THAN, GREATER_THAN_OR_EQUAL, EQUALITY, INEQUALITY
    };

    private final JavaResolver resolver = new JavaResolver(new DecompilerContext());

    @Test
    public void foldsIntegerAndLongArithmetic() {
        assertBinary(ARITHMETIC, -31, 3, BuiltinTypes.Integer,
            new Object[]{-31 + 3, -31 - 3, -31 * 3, -31 / 3, -31 % 3});
        assertBinary(ARITHMETIC, -31L, 3L, BuiltinTypes.Long,
            new Object[]{-31L + 3L, -31L - 3L, -31L * 3L, -31L / 3L, -31L % 3L});
        assertConstant(binary(ADD, Integer.MAX_VALUE, 1), BuiltinTypes.Integer, Integer.MIN_VALUE);
        assertConstant(binary(ADD, Long.MAX_VALUE, 1L), BuiltinTypes.Long, Long.MIN_VALUE);
    }

    @Test
    public void foldsFloatingPointArithmetic() {
        assertBinary(ARITHMETIC, 7.5f, 2.0f, BuiltinTypes.Float,
            new Object[]{7.5f + 2.0f, 7.5f - 2.0f, 7.5f * 2.0f, 7.5f / 2.0f, 7.5f % 2.0f});
        assertBinary(ARITHMETIC, 7.5d, 2.0d, BuiltinTypes.Double,
            new Object[]{7.5d + 2.0d, 7.5d - 2.0d, 7.5d * 2.0d, 7.5d / 2.0d, 7.5d % 2.0d});
        assertConstant(binary(DIVIDE, 1.0d, 0.0d), BuiltinTypes.Double, Double.POSITIVE_INFINITY);
    }

    @Test
    public void foldsBitwiseAndShiftOperators() {
        assertBinary(BITWISE, -31, 3, BuiltinTypes.Integer,
            new Object[]{-31 & 3, -31 | 3, -31 ^ 3, -31 << 3, -31 >> 3, -31 >>> 3});
        assertBinary(BITWISE, -31L, 3L, BuiltinTypes.Long,
            new Object[]{-31L & 3L, -31L | 3L, -31L ^ 3L, -31L << 3L, -31L >> 3L, -31L >>> 3L});
    }

    @Test
    public void foldsNumericComparisons() {
        assertComparisons((byte) 2, (byte) 3);
        assertComparisons((short) 2, (short) 3);
        assertComparisons(2, 3);
        assertComparisons(2L, 3L);
        assertComparisons(2.0f, 3.0f);
        assertComparisons(2.0d, 3.0d);
        assertBinary(COMPARISONS, Double.NaN, 3.0d, BuiltinTypes.Boolean,
            new Object[]{false, false, false, false, false, true});
    }

    @Test
    public void foldsBooleanOperatorsAndConditionalExpressions() {
        for (final boolean left : new boolean[]{false, true}) {
            for (final boolean right : new boolean[]{false, true}) {
                assertConstant(binary(LOGICAL_AND, left, right), BuiltinTypes.Boolean, left && right);
                assertConstant(binary(LOGICAL_OR, left, right), BuiltinTypes.Boolean, left || right);
            }
            assertConstant(unary(UnaryOperatorType.NOT, left), BuiltinTypes.Boolean, !left);
        }
        assertConstant(new ConditionalExpression(new PrimitiveExpression(true),
            new PrimitiveExpression(3), new PrimitiveExpression(7)), BuiltinTypes.Integer, 3);
        assertConstant(new ConditionalExpression(new PrimitiveExpression(false),
            new PrimitiveExpression(3), new PrimitiveExpression(7)), BuiltinTypes.Integer, 7);
    }

    @Test
    public void foldsIntegralUnaryOperatorsWithJavaPromotion() {
        for (final Object value : new Object[]{(byte) 7, (short) 7, 7, (char) 7}) {
            assertConstant(unary(UnaryOperatorType.PLUS, value), BuiltinTypes.Integer, 7);
            assertConstant(unary(UnaryOperatorType.MINUS, value), BuiltinTypes.Integer, -7);
            assertConstant(unary(UnaryOperatorType.BITWISE_NOT, value), BuiltinTypes.Integer, ~7);
        }
        assertConstant(unary(UnaryOperatorType.PLUS, 7L), BuiltinTypes.Long, 7L);
        assertConstant(unary(UnaryOperatorType.MINUS, 7L), BuiltinTypes.Long, -7L);
        assertConstant(unary(UnaryOperatorType.BITWISE_NOT, 7L), BuiltinTypes.Long, ~7L);
    }

    @Test
    public void foldsIncrementsAndDecrementsOfIntegralConstants() {
        final Object[] values = {(byte) 7, (short) 7, 7, 7L, (char) 7};
        final TypeReference[] types = {
            BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Integer, BuiltinTypes.Long, BuiltinTypes.Character
        };

        for (int i = 0; i < values.length; i++) {
            final Object value = values[i];
            final Object next = step(value, 1);
            final Object previous = step(value, -1);

            assertConstant(unary(UnaryOperatorType.INCREMENT, value), types[i], next);
            assertConstant(unary(UnaryOperatorType.DECREMENT, value), types[i], previous);
            // The value of a postfix operator is the one before the change.
            assertConstant(unary(UnaryOperatorType.POST_INCREMENT, value), types[i], value);
            assertConstant(unary(UnaryOperatorType.POST_DECREMENT, value), types[i], value);
        }

        assertConstant(unary(UnaryOperatorType.INCREMENT, Byte.MAX_VALUE), BuiltinTypes.Byte, Byte.MIN_VALUE);
        assertConstant(unary(UnaryOperatorType.DECREMENT, Long.MIN_VALUE), BuiltinTypes.Long, Long.MAX_VALUE);
        assertNull(resolver.apply(unary(UnaryOperatorType.INCREMENT, "text")).getConstantValue());
        assertNull(resolver.apply(unary(UnaryOperatorType.POST_DECREMENT, true)).getConstantValue());
    }

    private static Object step(final Object value, final int delta) {
        if (value instanceof Byte) {
            return (byte) ((Byte) value + delta);
        }
        if (value instanceof Short) {
            return (short) ((Short) value + delta);
        }
        if (value instanceof Integer) {
            return (Integer) value + delta;
        }
        if (value instanceof Long) {
            return (Long) value + delta;
        }
        return (char) ((Character) value + delta);
    }

    private void assertComparisons(final Number left, final Number right) {
        assertBinary(COMPARISONS, left, right, BuiltinTypes.Boolean,
            new Object[]{true, true, false, false, false, true});
        assertBinary(COMPARISONS, right, left, BuiltinTypes.Boolean,
            new Object[]{false, false, true, true, false, true});
        assertBinary(COMPARISONS, left, left, BuiltinTypes.Boolean,
            new Object[]{false, true, false, true, true, false});
    }

    private void assertBinary(final BinaryOperatorType[] operators, final Object left,
                              final Object right, final TypeReference type, final Object[] expected) {
        for (int index = 0; index < operators.length; index++) {
            assertConstant(binary(operators[index], left, right), type, expected[index]);
        }
    }

    private static BinaryOperatorExpression binary(final BinaryOperatorType operator,
                                                    final Object left, final Object right) {
        return new BinaryOperatorExpression(new PrimitiveExpression(left), operator, new PrimitiveExpression(right));
    }

    private static UnaryOperatorExpression unary(final UnaryOperatorType operator, final Object operand) {
        return new UnaryOperatorExpression(operator, new PrimitiveExpression(operand));
    }

    private void assertConstant(final Expression expression, final TypeReference type, final Object expected) {
        final ResolveResult result = resolver.apply(expression);
        assertNotNull(expression.toString(), result);
        assertTrue(expression.toString(), result.isCompileTimeConstant());
        assertEquals(expression.toString(), type, result.getType());
        assertEquals(expression.toString(), expected, result.getConstantValue());
    }
}
