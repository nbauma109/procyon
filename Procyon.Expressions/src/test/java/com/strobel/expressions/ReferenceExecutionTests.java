package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class ReferenceExecutionTests extends AbstractExpressionTest {
    @Test
    public void coalescesReferencesWithoutEvaluatingTheUnusedBranch() throws Throwable {
        final ParameterExpression left = parameter(Types.String, "left");
        final ParameterExpression right = parameter(Types.String, "right");
        final MethodHandle handle = lambda(coalesce(left, right), left, right).compileHandle();
        assertEquals("left", (String) handle.invokeExact("left", "right"));
        assertEquals("right", (String) handle.invokeExact((String) null, "right"));
        assertNull((String) handle.invokeExact((String) null, (String) null));

        final Expression failure = call(Type.of(ReferenceExecutionTests.class), "unexpectedFallback");
        final MethodHandle lazy = lambda(coalesce(left, failure), left).compileHandle();
        assertEquals("present", (String) lazy.invokeExact("present"));
    }

    @Test
    public void invokesCoalesceConversionOnlyForNonNullValues() throws Throwable {
        final ParameterExpression left = parameter(Types.String, "left");
        final ParameterExpression input = parameter(Types.String, "input");
        final LambdaExpression<?> conversion = lambda(call(input, "length"), input);
        final Expression expression = coalesce(left, constant(-1), conversion);
        final MethodHandle handle = lambda(expression, left).compileHandle();
        assertEquals(0, (int) handle.invokeExact(""));
        assertEquals(5, (int) handle.invokeExact("value"));
        assertEquals(-1, (int) handle.invokeExact((String) null));
    }

    @Test
    public void distinguishesExactTypesFromAssignableTypes() throws Throwable {
        final ParameterExpression value = parameter(Types.Object, "value");
        final Type<?> parent = Type.of(Number.class);
        final MethodHandle exact = lambda(typeEqual(value, parent), value).compileHandle();
        final MethodHandle assignable = lambda(instanceOf(value, parent), value).compileHandle();
        assertFalse((boolean) exact.invokeExact((Object) Integer.valueOf(3)));
        assertTrue((boolean) assignable.invokeExact((Object) Integer.valueOf(3)));
        assertFalse((boolean) exact.invokeExact((Object) null));
        assertFalse((boolean) assignable.invokeExact((Object) null));
        assertFalse((boolean) assignable.invokeExact((Object) "text"));

        final MethodHandle exactString = lambda(typeEqual(value, Types.String), value).compileHandle();
        assertTrue((boolean) exactString.invokeExact((Object) "text"));
        assertFalse((boolean) exactString.invokeExact((Object) Integer.valueOf(3)));
    }

    @Test
    public void checksKnownAssignableTypesForNullAtRuntime() throws Throwable {
        final ParameterExpression number = parameter(Types.Integer, "number");
        final MethodHandle handle = lambda(instanceOf(number, Types.Number), number).compileHandle();
        assertTrue((boolean) handle.invokeExact(Integer.valueOf(3)));
        assertFalse((boolean) handle.invokeExact((Integer) null));
    }

    @Test
    public void executesBooleanTestsAndArrayLength() throws Throwable {
        final ParameterExpression value = parameter(PrimitiveTypes.Boolean, "value");
        final MethodHandle truth = lambda(isTrue(value), value).compileHandle();
        final MethodHandle falsity = lambda(isFalse(value), value).compileHandle();
        assertTrue((boolean) truth.invokeExact(true));
        assertFalse((boolean) truth.invokeExact(false));
        assertFalse((boolean) falsity.invokeExact(true));
        assertTrue((boolean) falsity.invokeExact(false));

        final ParameterExpression array = parameter(PrimitiveTypes.Integer.makeArrayType(), "array");
        final MethodHandle length = lambda(arrayLength(array), array).compileHandle();
        assertEquals(0, (int) length.invokeExact(new int[0]));
        assertEquals(3, (int) length.invokeExact(new int[]{1, 2, 3}));
    }

    public static String unexpectedFallback() {
        throw new AssertionError("The fallback must not be evaluated.");
    }
}
