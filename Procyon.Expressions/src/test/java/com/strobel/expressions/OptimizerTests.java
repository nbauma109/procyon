package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class OptimizerTests extends AbstractExpressionTest {
    @Test
    public void foldsBooleanComparisons() throws Throwable {
        for (final boolean left : new boolean[]{false, true}) {
            for (final boolean right : new boolean[]{false, true}) {
                assertResultEquals(Optimizer.optimize(equal(constant(left), constant(right))), left == right);
                assertResultEquals(Optimizer.optimize(notEqual(constant(left), constant(right))), left != right);
            }
        }
    }

    @Test
    public void simplifiesBooleanComparisonsWithParameters() throws Throwable {
        final ParameterExpression value = parameter(PrimitiveTypes.Boolean, "value");
        for (final boolean literal : new boolean[]{false, true}) {
            assertBooleanComparison(value, equal(value, constant(literal)), literal);
            assertBooleanComparison(value, equal(constant(literal), value), literal);
            assertBooleanComparison(value, notEqual(value, constant(literal)), !literal);
            assertBooleanComparison(value, notEqual(constant(literal), value), !literal);
        }
        assertSame(value, Optimizer.optimize(not(not(value))));
    }

    @Test
    public void reducesNullComparisons() throws Throwable {
        final Expression nil = constant(null, Types.Object);
        final ParameterExpression value = parameter(Types.Object, "value");
        assertResultTrue(Optimizer.optimize(referenceEqual(nil, nil)));
        assertResultFalse(Optimizer.optimize(referenceNotEqual(nil, nil)));
        assertResultTrue(Optimizer.optimize(isNull(nil)));
        assertResultFalse(Optimizer.optimize(isNotNull(nil)));
        assertNullComparison(value, referenceEqual(value, nil), true);
        assertNullComparison(value, referenceEqual(nil, value), true);
        assertNullComparison(value, referenceNotEqual(value, nil), false);
        assertNullComparison(value, referenceNotEqual(nil, value), false);
    }

    @Test
    public void preservesArithmeticAndOptimizesLambdaBody() throws Throwable {
        final Expression arithmetic = add(constant(3), constant(4));
        assertResultEquals(Optimizer.optimize(arithmetic), 7);
        final ParameterExpression value = parameter(PrimitiveTypes.Boolean, "value");
        final LambdaExpression<?> optimized = Optimizer.optimize(lambda(not(not(value)), value));
        assertSame(value, optimized.getBody());
        assertTrue((boolean) optimized.compileHandle().invokeExact(true));
    }

    private static void assertBooleanComparison(final ParameterExpression value,
                                                final Expression expression,
                                                final boolean expectedForTrue) throws Throwable {
        final MethodHandle handle = lambda(Optimizer.optimize(expression), value).compileHandle();
        assertEquals(expectedForTrue, (boolean) handle.invokeExact(true));
        assertEquals(!expectedForTrue, (boolean) handle.invokeExact(false));
    }

    private static void assertNullComparison(final ParameterExpression value,
                                             final Expression expression,
                                             final boolean expectedForNull) throws Throwable {
        final MethodHandle handle = lambda(Optimizer.optimize(expression), value).compileHandle();
        assertEquals(expectedForNull, (boolean) handle.invokeExact((Object) null));
        assertEquals(!expectedForNull, (boolean) handle.invokeExact((Object) "value"));
    }
}
