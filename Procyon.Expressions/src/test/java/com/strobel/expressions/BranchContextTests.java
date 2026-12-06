package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** A comparison decides a branch exactly as the Java comparison does, whatever the types and values compared. */
public class BranchContextTests {
    private static final ExpressionType[] COMPARISONS = {
        ExpressionType.LessThan, ExpressionType.LessThanOrEqual, ExpressionType.GreaterThan,
        ExpressionType.GreaterThanOrEqual, ExpressionType.Equal, ExpressionType.NotEqual
    };

    private static final double[] VALUES = { -2.5, 0, 1, 7, Double.NaN, Double.POSITIVE_INFINITY };

    @Test
    public void comparisonsDecideConditionalsLikeJava() throws Throwable {
        final Type<?>[] types = {
            PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Double
        };
        final List<String> failures = new ArrayList<>();

        for (final Type<?> type : types) {
            final ParameterExpression left = parameter(type, "left");
            final ParameterExpression right = parameter(type, "right");

            for (final ExpressionType operator : COMPARISONS) {
                final Expression test = makeBinary(operator, left, right);
                final MethodHandle conditional = lambda(condition(test, constant(1), constant(0)), left, right)
                    .compileHandle();
                final MethodHandle negated = lambda(condition(not(test), constant(1), constant(0)), left, right)
                    .compileHandle();
                final MethodHandle both = lambda(
                    condition(andAlso(test, test), constant(1), constant(0)), left, right).compileHandle();
                final MethodHandle either = lambda(
                    condition(orElse(test, not(test)), constant(1), constant(0)), left, right).compileHandle();

                for (final double a : VALUES) {
                    for (final double b : VALUES) {
                        final boolean expected = compare(operator, a, b, type);
                        final Object[] arguments = { convert(type, a), convert(type, b) };

                        check(failures, type, operator, a, b, "condition", expected ? 1 : 0,
                              (int) conditional.invokeWithArguments(arguments));
                        check(failures, type, operator, a, b, "not", expected ? 0 : 1,
                              (int) negated.invokeWithArguments(arguments));
                        check(failures, type, operator, a, b, "andAlso", expected ? 1 : 0,
                              (int) both.invokeWithArguments(arguments));
                        check(failures, type, operator, a, b, "orElse", 1,
                              (int) either.invokeWithArguments(arguments));
                    }
                }
            }
        }

        assertTrue(failures.size() + " wrong results:\n" + String.join("\n", failures), failures.isEmpty());
    }

    @Test
    public void comparisonsDecideStatementsAndLoopsLikeJava() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Double, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Double, "right");
        final ParameterExpression result = variable(PrimitiveTypes.Integer, "result");
        final ParameterExpression counter = variable(PrimitiveTypes.Integer, "counter");

        for (final ExpressionType operator : COMPARISONS) {
            final Expression test = makeBinary(operator, left, right);
            final Expression branch = block(
                new ParameterExpression[] { result },
                assign(result, constant(0)),
                ifThenElse(test, assign(result, constant(1)), assign(result, constant(2))),
                result
            );
            final Expression guarded = block(
                new ParameterExpression[] { result },
                assign(result, constant(0)),
                ifThen(not(test), assign(result, constant(5))),
                result
            );
            final LabelTarget done = label();
            final Expression counted = block(
                new ParameterExpression[] { counter },
                assign(counter, constant(0)),
                loop(ifThenElse(
                    andAlso(test, lessThan(counter, constant(3))),
                    postIncrementAssign(counter),
                    makeBreak(done)
                ), done),
                counter
            );
            final MethodHandle branching = lambda(branch, left, right).compileHandle();
            final MethodHandle skipping = lambda(guarded, left, right).compileHandle();
            final MethodHandle looping = lambda(counted, left, right).compileHandle();

            for (final double a : VALUES) {
                for (final double b : VALUES) {
                    final boolean expected = compare(operator, a, b, PrimitiveTypes.Double);

                    assertEquals(operator + " " + a + " " + b, expected ? 1 : 2, (int) branching.invoke(a, b));
                    assertEquals(operator + " " + a + " " + b, expected ? 0 : 5, (int) skipping.invoke(a, b));
                    assertEquals(operator + " " + a + " " + b, expected ? 3 : 0, (int) looping.invoke(a, b));
                }
            }
        }
    }

    @Test
    public void testsReferencesAndBooleansInBranches() throws Throwable {
        final ParameterExpression reference = parameter(Types.Object, "reference");
        final ParameterExpression other = parameter(Types.Object, "other");
        final ParameterExpression flag = parameter(PrimitiveTypes.Boolean, "flag");
        final ParameterExpression boxed = parameter(Types.Boolean, "boxed");
        final MethodHandle isNull = lambda(condition(isNull(reference), constant(1), constant(0)), reference)
            .compileHandle();
        final MethodHandle isNotNull = lambda(condition(isNotNull(reference), constant(1), constant(0)), reference)
            .compileHandle();
        final MethodHandle same = lambda(
            condition(referenceEqual(reference, other), constant(1), constant(0)), reference, other).compileHandle();
        final MethodHandle different = lambda(
            condition(referenceNotEqual(reference, other), constant(1), constant(0)), reference, other).compileHandle();
        final MethodHandle isTrue = lambda(condition(isTrue(flag), constant(1), constant(0)), flag).compileHandle();
        final MethodHandle isFalse = lambda(condition(isFalse(flag), constant(1), constant(0)), flag).compileHandle();
        final MethodHandle unboxed = lambda(
            condition(andAlso(boxed, boxed), constant(1), constant(0)), boxed).compileHandle();
        final Object text = "text";

        assertEquals(1, (int) isNull.invoke((Object) null));
        assertEquals(0, (int) isNull.invoke(text));
        assertEquals(0, (int) isNotNull.invoke((Object) null));
        assertEquals(1, (int) isNotNull.invoke(text));
        assertEquals(1, (int) same.invoke(text, text));
        assertEquals(0, (int) same.invoke(text, new Object()));
        assertEquals(0, (int) different.invoke(text, text));
        assertEquals(1, (int) different.invoke(text, new Object()));
        assertEquals(1, (int) isTrue.invoke(true));
        assertEquals(0, (int) isTrue.invoke(false));
        assertEquals(0, (int) isFalse.invoke(true));
        assertEquals(1, (int) isFalse.invoke(false));
        assertEquals(1, (int) unboxed.invoke(Boolean.TRUE));
        assertEquals(0, (int) unboxed.invoke(Boolean.FALSE));
    }

    private static boolean compare(final ExpressionType operator, final double a, final double b, final Type<?> type) {
        final double x = narrow(type, a);
        final double y = narrow(type, b);

        switch (operator) {
            case LessThan:
                return x < y;
            case LessThanOrEqual:
                return x <= y;
            case GreaterThan:
                return x > y;
            case GreaterThanOrEqual:
                return x >= y;
            case Equal:
                return x == y;
            default:
                return x != y;
        }
    }

    /** The value which a parameter of the type actually holds, so that Java compares the same numbers. */
    private static double narrow(final Type<?> type, final double value) {
        if (type == PrimitiveTypes.Integer) {
            return (int) value;
        }
        if (type == PrimitiveTypes.Long) {
            return (long) value;
        }
        if (type == PrimitiveTypes.Float) {
            return (float) value;
        }
        return value;
    }

    private static Object convert(final Type<?> type, final double value) {
        if (type == PrimitiveTypes.Integer) {
            return (int) value;
        }
        if (type == PrimitiveTypes.Long) {
            return (long) value;
        }
        if (type == PrimitiveTypes.Float) {
            return (float) value;
        }
        return value;
    }

    private static void check(
        final List<String> failures,
        final Type<?> type,
        final ExpressionType operator,
        final double a,
        final double b,
        final String context,
        final int expected,
        final int actual) {

        if (expected != actual) {
            failures.add(type + " " + a + ' ' + operator + ' ' + b + " in " + context + ": " + actual);
        }
    }
}
