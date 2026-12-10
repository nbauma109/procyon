package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/**
 * Compiles every operator for every numeric type, primitive and boxed, and compares the results with
 * those of the corresponding Java operators.
 */
public class OperatorMatrixTests {
    private static final Type<?>[] PRIMITIVES = {
        PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Integer, PrimitiveTypes.Long,
        PrimitiveTypes.Float, PrimitiveTypes.Double
    };

    private static final Type<?>[] BOXES = {
        Types.Byte, Types.Short, Types.Integer, Types.Long, Types.Float, Types.Double
    };

    private static final long[][] OPERANDS = { { 29, 5 }, { -100, 7 }, { 5, 5 }, { 3, 120 } };

    private final List<String> failures = new ArrayList<>();

    @Test
    public void arithmeticMatchesJava() {
        final ExpressionType[] operators = {
            ExpressionType.Add, ExpressionType.Subtract, ExpressionType.Multiply, ExpressionType.Divide,
            ExpressionType.Modulo
        };
        final ExpressionType[] assignments = {
            ExpressionType.AddAssign, ExpressionType.SubtractAssign, ExpressionType.MultiplyAssign,
            ExpressionType.DivideAssign, ExpressionType.ModuloAssign
        };

        forEachType((type, primitive) -> {
            for (final long[] operands : OPERANDS) {
                final Object left = number(primitive, operands[0]);
                final Object right = number(primitive, operands[1]);

                for (int i = 0; i < operators.length; i++) {
                    // As in Java, operands narrower than int are promoted to int.
                    checkBinary(type, operators[i], left, right, compute(promoted(primitive), operators[i], left, right));

                    if (promoted(primitive) == primitive) {
                        checkBinary(type, assignments[i], left, right, compute(primitive, operators[i], left, right));
                    }
                }
            }
        });
    }

    @Test
    public void bitOperatorsAndShiftsMatchJava() {
        final ExpressionType[] operators = { ExpressionType.And, ExpressionType.Or, ExpressionType.ExclusiveOr };
        final ExpressionType[] assignments = {
            ExpressionType.AndAssign, ExpressionType.OrAssign, ExpressionType.ExclusiveOrAssign
        };

        forEachType((type, primitive) -> {
            if (isFloating(primitive)) {
                return;
            }

            for (final long[] operands : OPERANDS) {
                final Object left = number(primitive, operands[0]);
                final Object right = number(primitive, operands[1]);
                final long a = ((Number) left).longValue();
                final long b = ((Number) right).longValue();
                final long[] results = { a & b, a | b, a ^ b };

                for (int i = 0; i < operators.length; i++) {
                    checkBinary(type, operators[i], left, right, number(promoted(primitive), results[i]));

                    if (promoted(primitive) == primitive) {
                        checkBinary(type, assignments[i], left, right, number(primitive, results[i]));
                    }
                }
            }

            if (primitive == PrimitiveTypes.Integer || primitive == PrimitiveTypes.Long) {
                final Object left = number(primitive, -100);
                final boolean wide = primitive == PrimitiveTypes.Long;

                checkShift(type, ExpressionType.LeftShift, left, 3, number(primitive, -800));
                checkShift(type, ExpressionType.RightShift, left, 3, number(primitive, -13));
                checkShift(type, ExpressionType.UnsignedRightShift, left, 3,
                           wide ? (Object) (-100L >>> 3) : (Object) (-100 >>> 3));
                checkShift(type, ExpressionType.LeftShiftAssign, left, 3, number(primitive, -800));
                checkShift(type, ExpressionType.RightShiftAssign, left, 3, number(primitive, -13));
                checkShift(type, ExpressionType.UnsignedRightShiftAssign, left, 3,
                           wide ? (Object) (-100L >>> 3) : (Object) (-100 >>> 3));
            }
        });

        report();
    }

    @Test
    public void comparisonsMatchJava() {
        forEachType((type, primitive) -> {
            for (final long[] operands : OPERANDS) {
                final Object left = number(primitive, operands[0]);
                final Object right = number(primitive, operands[1]);
                final double a = ((Number) left).doubleValue();
                final double b = ((Number) right).doubleValue();

                checkBinary(type, ExpressionType.LessThan, left, right, a < b);
                checkBinary(type, ExpressionType.LessThanOrEqual, left, right, a <= b);
                checkBinary(type, ExpressionType.GreaterThan, left, right, a > b);
                checkBinary(type, ExpressionType.GreaterThanOrEqual, left, right, a >= b);

                if (type == primitive) {
                    checkBinary(type, ExpressionType.Equal, left, right, a == b);
                    checkBinary(type, ExpressionType.NotEqual, left, right, a != b);
                    checkBranch(type, ExpressionType.LessThan, left, right, a < b);
                    checkBranch(type, ExpressionType.LessThanOrEqual, left, right, a <= b);
                    checkBranch(type, ExpressionType.GreaterThan, left, right, a > b);
                    checkBranch(type, ExpressionType.GreaterThanOrEqual, left, right, a >= b);
                    checkBranch(type, ExpressionType.Equal, left, right, a == b);
                    checkBranch(type, ExpressionType.NotEqual, left, right, a != b);
                }
            }
        });
    }

    @Test
    public void unaryOperatorsKeepTheTypeOfTheirOperand() {
        // Java would promote byte and short operands to int: Procyon keeps their type, and only the values match.
        forEachType((type, primitive) -> {
            for (final long value : new long[] { 41, -7, 0 }) {
                final Object operand = number(primitive, value);
                final Object negated = isFloating(primitive) ? narrow(primitive, -((Number) operand).doubleValue())
                                                             : number(primitive, -value);

                checkUnary(type, ExpressionType.Negate, operand, negated);
                checkUnary(type, ExpressionType.UnaryPlus, operand, operand);
                checkUnary(type, ExpressionType.Increment, operand, number(primitive, value + 1));
                checkUnary(type, ExpressionType.Decrement, operand, number(primitive, value - 1));
                checkUnary(type, ExpressionType.PreIncrementAssign, operand, number(primitive, value + 1));
                checkUnary(type, ExpressionType.PreDecrementAssign, operand, number(primitive, value - 1));
                checkUnary(type, ExpressionType.PostIncrementAssign, operand, operand);
                checkUnary(type, ExpressionType.PostDecrementAssign, operand, operand);

                if (!isFloating(primitive)) {
                    checkUnary(type, ExpressionType.OnesComplement, operand, number(primitive, ~value));
                    checkUnary(type, ExpressionType.Not, operand, number(primitive, ~value));
                }
            }
        });
    }

    @Test
    public void conversionsMatchJavaCasts() {
        final Type<?>[] types = {
            PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Character, PrimitiveTypes.Integer,
            PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Double
        };
        final Type<?>[] boxes = {
            Types.Byte, Types.Short, Types.Character, Types.Integer, Types.Long, Types.Float, Types.Double
        };

        for (int s = 0; s < types.length; s++) {
            for (int t = 0; t < types.length; t++) {
                final Object value = types[s] == PrimitiveTypes.Character ? (Object) 'x' : number(types[s], 97);
                final Object expected = types[t] == PrimitiveTypes.Character ? (Object) (char) value(value)
                                                                             : number(types[t], value(value));

                checkConversion(types[s], types[t], value, expected);
                checkConversion(boxes[s], types[t], value, expected);
                checkConversion(types[s], boxes[t], value, expected);
            }

            checkConversion(types[s], Types.Object, types[s] == PrimitiveTypes.Character ? (Object) 'x'
                                                                                          : number(types[s], 97),
                            types[s] == PrimitiveTypes.Character ? (Object) 'x' : number(types[s], 97));
        }

        report();
    }

    private static long value(final Object value) {
        return value instanceof Character ? (Character) value : ((Number) value).longValue();
    }

    private interface TypeCheck {
        void check(Type<?> type, Type<?> primitive);
    }

    private void forEachType(final TypeCheck check) {
        for (int i = 0; i < PRIMITIVES.length; i++) {
            check.check(PRIMITIVES[i], PRIMITIVES[i]);
            check.check(BOXES[i], PRIMITIVES[i]);
        }

        report();
    }

    private void report() {
        assertTrue(failures.size() + " failures:\n" +
                   String.join("\n", failures.subList(0, Math.min(40, failures.size()))), failures.isEmpty());
    }

    private static Type<?> promoted(final Type<?> primitive) {
        return primitive == PrimitiveTypes.Byte || primitive == PrimitiveTypes.Short ? PrimitiveTypes.Integer
                                                                                    : primitive;
    }

    private static boolean isFloating(final Type<?> primitive) {
        return primitive == PrimitiveTypes.Float || primitive == PrimitiveTypes.Double;
    }

    private static Object number(final Type<?> primitive, final long value) {
        if (primitive == PrimitiveTypes.Byte) {
            return (byte) value;
        }
        if (primitive == PrimitiveTypes.Short) {
            return (short) value;
        }
        if (primitive == PrimitiveTypes.Integer) {
            return (int) value;
        }
        if (primitive == PrimitiveTypes.Long) {
            return value;
        }
        if (primitive == PrimitiveTypes.Float) {
            return (float) value;
        }
        return (double) value;
    }

    private static Object narrow(final Type<?> primitive, final double value) {
        return primitive == PrimitiveTypes.Float ? (Object) (float) value : (Object) value;
    }

    private static Object compute(final Type<?> primitive, final ExpressionType operator,
                                  final Object left, final Object right) {
        if (isFloating(primitive)) {
            final double a = ((Number) left).doubleValue();
            final double b = ((Number) right).doubleValue();

            switch (operator) {
                case Add: return narrow(primitive, a + b);
                case Subtract: return narrow(primitive, a - b);
                case Multiply: return narrow(primitive, a * b);
                case Divide: return narrow(primitive, a / b);
                default: return narrow(primitive, a % b);
            }
        }

        final long a = ((Number) left).longValue();
        final long b = ((Number) right).longValue();

        switch (operator) {
            case Add: return number(primitive, a + b);
            case Subtract: return number(primitive, a - b);
            case Multiply: return number(primitive, a * b);
            case Divide: return number(primitive, a / b);
            default: return number(primitive, a % b);
        }
    }

    private void checkBinary(final Type<?> type, final ExpressionType operator,
                             final Object left, final Object right, final Object expected) {
        final ParameterExpression a = parameter(type, "a");
        final ParameterExpression b = parameter(type, "b");

        check(operator + " " + type.getName() + " " + left + ", " + right,
              () -> lambda(makeBinary(operator, a, b), a, b), expected, left, right);
    }

    private void checkBranch(final Type<?> type, final ExpressionType operator,
                             final Object left, final Object right, final boolean expected) {
        final ParameterExpression a = parameter(type, "a");
        final ParameterExpression b = parameter(type, "b");

        check("branch on " + operator + " " + type.getName() + " " + left + ", " + right,
              () -> lambda(condition(makeBinary(operator, a, b), constant("yes"), constant("no")), a, b),
              expected ? "yes" : "no", left, right);
    }

    private void checkShift(final Type<?> type, final ExpressionType operator,
                            final Object left, final int count, final Object expected) {
        final ParameterExpression a = parameter(type, "a");
        final ParameterExpression b = parameter(PrimitiveTypes.Integer, "b");

        check(operator + " " + type.getName(), () -> lambda(makeBinary(operator, a, b), a, b), expected, left, count);
    }

    private void checkUnary(final Type<?> type, final ExpressionType operator,
                            final Object operand, final Object expected) {
        final ParameterExpression a = parameter(type, "a");

        check(operator + " " + type.getName() + " " + operand,
              () -> lambda(makeUnary(operator, a, type), a), expected, operand);
    }

    private void checkConversion(final Type<?> source, final Type<?> target,
                                 final Object value, final Object expected) {
        final ParameterExpression a = parameter(source, "a");

        check(source.getName() + " to " + target.getName(),
              () -> lambda(convert(a, target), a), expected, value);
    }

    private void check(final String description, final Supplier<LambdaExpression<?>> factory,
                       final Object expected, final Object... arguments) {
        try {
            final LambdaExpression<?> lambda = factory.get();
            final MethodHandle handle = lambda.compileHandle();
            final Object actual = handle.invokeWithArguments(arguments);

            assertFalse(lambda.toString().isEmpty());
            assertFalse(lambda.getDebugView().isEmpty());

            if (!expected.equals(actual)) {
                failures.add(description + ": expected " + expected + " but was " + actual);
            }
        }
        catch (final Throwable t) {
            final String message = String.valueOf(t.getMessage());

            failures.add(description + ": " + t.getClass().getSimpleName() + " " +
                         message.substring(0, Math.min(150, message.length())));
        }
    }
}
