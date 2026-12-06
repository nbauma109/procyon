package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class BooleanAndStackExecutionTests extends AbstractExpressionTest {
    @Test
    public void executesPrimitiveBooleanBitwiseOperators() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Boolean, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Boolean, "right");
        final MethodHandle conjunction = lambda(and(left, right), left, right).compileHandle();
        final MethodHandle disjunction = lambda(or(left, right), left, right).compileHandle();
        final MethodHandle exclusive = lambda(exclusiveOr(left, right), left, right).compileHandle();
        for (final boolean first : new boolean[]{false, true}) {
            for (final boolean second : new boolean[]{false, true}) {
                assertEquals(first && second, (boolean) conjunction.invokeExact(first, second));
                assertEquals(first || second, (boolean) disjunction.invokeExact(first, second));
                assertEquals(first ^ second, (boolean) exclusive.invokeExact(first, second));
            }
        }
    }

    @Test
    public void evaluatesBothOperandsOfBitwiseBooleanExpressions() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Boolean, "left");
        final ParameterExpression values = parameter(PrimitiveTypes.Integer.makeArrayType(), "values");
        final Expression increment = preIncrementAssign(arrayIndex(values, constant(0)));
        final Expression right = greaterThan(increment, constant(0));
        final MethodHandle conjunction = lambda(and(left, right), left, values).compileHandle();
        final MethodHandle disjunction = lambda(or(left, right), left, values).compileHandle();

        final int[] counts = {0};
        assertFalse((boolean) conjunction.invokeExact(false, counts));
        assertEquals(1, counts[0]);
        assertTrue((boolean) disjunction.invokeExact(true, counts));
        assertEquals(2, counts[0]);
    }

    @Test
    public void unboxesBooleanShortCircuitOperands() throws Throwable {
        final ParameterExpression left = parameter(Types.Boolean, "left");
        final ParameterExpression right = parameter(Types.Boolean, "right");
        final MethodHandle conjunction = lambda(andAlso(left, right), left, right).compileHandle();
        final MethodHandle disjunction = lambda(orElse(left, right), left, right).compileHandle();

        for (final Boolean first : new Boolean[]{false, true}) {
            for (final Boolean second : new Boolean[]{false, true}) {
                assertEquals(first && second, conjunction.invokeWithArguments(first, second));
                assertEquals(first || second, disjunction.invokeWithArguments(first, second));
            }
        }
        assertEquals(Boolean.FALSE, conjunction.invokeWithArguments(Boolean.FALSE, null));
        assertEquals(Boolean.TRUE, disjunction.invokeWithArguments(Boolean.TRUE, null));
    }

    @Test
    public void shortCircuitsMixedBooleanOperandsInBothOrders() throws Throwable {
        final ParameterExpression primitive = parameter(PrimitiveTypes.Boolean, "primitive");
        final ParameterExpression boxed = parameter(Types.Boolean, "boxed");
        final MethodHandle primitiveAnd = lambda(andAlso(primitive, boxed), primitive, boxed).compileHandle();
        final MethodHandle primitiveOr = lambda(orElse(primitive, boxed), primitive, boxed).compileHandle();
        final MethodHandle boxedAnd = lambda(andAlso(boxed, primitive), boxed, primitive).compileHandle();
        final MethodHandle boxedOr = lambda(orElse(boxed, primitive), boxed, primitive).compileHandle();

        assertFalse((boolean) primitiveAnd.invokeExact(false, (Boolean) null));
        assertTrue((boolean) primitiveOr.invokeExact(true, (Boolean) null));
        assertTrue((boolean) primitiveAnd.invokeExact(true, Boolean.TRUE));
        assertFalse((boolean) primitiveOr.invokeExact(false, Boolean.FALSE));
        assertEquals(Boolean.FALSE, (Boolean) boxedAnd.invokeExact(Boolean.FALSE, true));
        assertEquals(Boolean.TRUE, (Boolean) boxedOr.invokeExact(Boolean.TRUE, false));
        assertEquals(Boolean.TRUE, (Boolean) boxedAnd.invokeExact(Boolean.TRUE, true));
        assertEquals(Boolean.FALSE, (Boolean) boxedOr.invokeExact(Boolean.FALSE, false));
    }

    @Test
    public void executesBoxedIntegerArithmeticAndRelations() throws Throwable {
        final ParameterExpression left = parameter(Types.Integer, "left");
        final ParameterExpression right = parameter(PrimitiveTypes.Integer, "right");
        final MethodHandle sum = lambda(add(left, right), left, right).compileHandle();
        final MethodHandle difference = lambda(subtract(right, left), left, right).compileHandle();
        final MethodHandle comparison = lambda(lessThan(left, right), left, right).compileHandle();
        assertEquals(10, (int) sum.invokeExact(Integer.valueOf(7), 3));
        assertEquals(-4, (int) difference.invokeExact(Integer.valueOf(7), 3));
        assertFalse((boolean) comparison.invokeExact(Integer.valueOf(7), 3));
        assertTrue((boolean) comparison.invokeExact(Integer.valueOf(3), 7));
    }

    @Test
    public void preservesAnEarlierOperandAcrossTryCatch() throws Throwable {
        final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
        final Expression guarded = tryCatch(divide(constant(12), divisor),
            makeCatch(Type.of(ArithmeticException.class), constant(-1)));
        final MethodHandle handle = lambda(add(constant(100), guarded), divisor).compileHandle();
        assertEquals(104, (int) handle.invokeExact(3));
        assertEquals(99, (int) handle.invokeExact(0));
        assertEquals(94, (int) handle.invokeExact(-2));
    }

    @Test
    public void preservesSideEffectsOfSpilledOperandsInOrder() throws Throwable {
        final ParameterExpression values = parameter(PrimitiveTypes.Integer.makeArrayType(), "values");
        final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
        final Expression first = preIncrementAssign(arrayIndex(values, constant(0)));
        final Expression guarded = tryCatch(
            divide(preIncrementAssign(arrayIndex(values, constant(0))), divisor),
            makeCatch(Type.of(ArithmeticException.class), constant(-1)));
        final MethodHandle handle = lambda(add(first, guarded), values, divisor).compileHandle();

        final int[] successful = {0};
        assertEquals(2, (int) handle.invokeExact(successful, 2));
        assertEquals(2, successful[0]);

        final int[] exceptional = {0};
        assertEquals(0, (int) handle.invokeExact(exceptional, 0));
        assertEquals(2, exceptional[0]);
    }

    @Test
    public void preservesSpilledArrayInitializers() throws Throwable {
        final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
        final Expression guarded = tryCatch(divide(constant(12), divisor),
            makeCatch(Type.of(ArithmeticException.class), constant(-1)));
        final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(100), guarded, constant(200));
        final MethodHandle handle = lambda(array, divisor).compileHandle();
        assertArrayEquals(new int[]{100, 4, 200}, (int[]) handle.invokeExact(3));
        assertArrayEquals(new int[]{100, -1, 200}, (int[]) handle.invokeExact(0));
    }

    @Test
    public void preservesEarlierMethodArgumentsAcrossTryCatch() throws Throwable {
        final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
        final Expression guarded = tryCatch(divide(constant(12), divisor),
            makeCatch(Type.of(ArithmeticException.class), constant(-1)));
        final Expression maximum = call(Type.of(Math.class), "max", constant(2), guarded);
        final MethodHandle handle = lambda(maximum, divisor).compileHandle();
        assertEquals(4, (int) handle.invokeExact(3));
        assertEquals(2, (int) handle.invokeExact(0));
    }
}
