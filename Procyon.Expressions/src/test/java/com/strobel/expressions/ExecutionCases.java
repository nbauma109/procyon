package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ExecutionCases {
    private ExecutionCases() {}

    public static class ReferenceExecutionTests extends AbstractExpressionTest {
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

    public static class RuntimeVariableExecutionTests {
        @Test
        public void exposesMutablePrimitiveAndReferenceArguments() {
            final Type<?>[] types = {
                PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
                PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Character,
                PrimitiveTypes.Float, PrimitiveTypes.Double, Types.String
            };
            final Object[] initial = {true, (byte) 1, (short) 2, 3, 4L, 'a', 5.5F, 6.5D, "first"};
            final Object[] replacement = {false, (byte) -1, (short) -2, -3, -4L, 'b', -5.5F, -6.5D, "second"};
            final ParameterExpression[] arguments = new ParameterExpression[types.length];
            for (int i = 0; i < types.length; i++) {
                arguments[i] = parameter(types[i], "value" + i);
            }

            final Delegate<?> compiled = lambda(runtimeVariables(arguments), arguments).compileDelegate();
            final IRuntimeVariables first = (IRuntimeVariables) compiled.invokeDynamic(initial);
            final IRuntimeVariables second = (IRuntimeVariables) compiled.invokeDynamic(initial);
            assertEquals(initial.length, first.size());
            for (int i = 0; i < initial.length; i++) {
                assertEquals(initial[i], first.get(i));
                first.set(i, replacement[i]);
                assertEquals(replacement[i], first.get(i));
                assertEquals(initial[i], second.get(i));
            }
        }

        @Test
        public void sharesVariablesBetweenNestedLambdasAndRuntimeViews() {
            final ParameterExpression parent = parameter(PrimitiveTypes.Integer, "parent");
            final ParameterExpression child = parameter(PrimitiveTypes.Long, "child");
            final Type<Supplier<IRuntimeVariables>> supplierType = supplierType();
            final LambdaExpression<Supplier<IRuntimeVariables>> view =
                lambda(supplierType, runtimeVariables(parent, child));
            final Type<LongFunction<Supplier<IRuntimeVariables>>> factoryType =
                Type.of(LongFunction.class).makeGenericType(supplierType);
            final Delegate<?> factory = lambda(lambda(factoryType, view, child), parent).compileDelegate();

            final LongFunction<?> childFactory = (LongFunction<?>) factory.invokeDynamic(12);
            final Supplier<?> supplier = (Supplier<?>) childFactory.apply(34L);
            final IRuntimeVariables first = (IRuntimeVariables) supplier.get();
            final IRuntimeVariables second = (IRuntimeVariables) supplier.get();
            assertEquals(12, first.get(0));
            assertEquals(34L, first.get(1));
            first.set(0, 56);
            second.set(1, 78L);
            assertEquals(56, second.get(0));
            assertEquals(78L, first.get(1));
        }

        private static Type<Supplier<IRuntimeVariables>> supplierType() {
            return Type.of(Supplier.class).makeGenericType(Type.of(IRuntimeVariables.class));
        }

        @Test
        public void exposesAnEmptyRuntimeVariableView() {
            final Supplier<IRuntimeVariables> supplier = Expression.<Supplier<IRuntimeVariables>>lambda(
                supplierType(),
                runtimeVariables()
            ).compile();
            final IRuntimeVariables variables = supplier.get();
            assertEquals(0, variables.size());
            assertThrows(IndexOutOfBoundsException.class, () -> variables.get(0));
            assertThrows(IndexOutOfBoundsException.class, () -> variables.set(0, 1));
        }
    }

    public static class ExpressionExecutionCoverageTests extends AbstractExpressionTest {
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

    public static class ManyCatchBlocksTests extends AbstractExpressionTest {
        private static final Type<?>[] EXCEPTIONS = {
            Type.of(ArithmeticException.class),
            Type.of(ArrayStoreException.class),
            Type.of(IllegalStateException.class),
            Type.of(UnsupportedOperationException.class),
            Type.of(ClassCastException.class),
            Type.of(NegativeArraySizeException.class)
        };

        private static Expression thrown(final Type<?> type) {
            return makeThrow(makeNew(type.getConstructor()));
        }

        @Test
        public void aTryStatementMayCatchMoreThanFourExceptionTypes() throws Throwable {
            final ParameterExpression which = parameter(PrimitiveTypes.Integer, "which");
            final SwitchCase[] raises = new SwitchCase[EXCEPTIONS.length];
            final CatchBlock[] handlers = new CatchBlock[EXCEPTIONS.length];

            for (int i = 0; i < EXCEPTIONS.length; i++) {
                raises[i] = switchCase(thrown(EXCEPTIONS[i]), constant(i));
                handlers[i] = makeCatch(EXCEPTIONS[i], constant(10 + i));
            }

            final Expression body = makeTry(
                PrimitiveTypes.Integer,
                block(makeSwitch(which, empty(), raises), constant(-1)),
                handlers);
            final MethodHandle handle = lambda(body, which).compileHandle();

            for (int i = 0; i < EXCEPTIONS.length; i++) {
                assertEquals(10 + i, handle.invokeWithArguments(i));
            }
            assertEquals(-1, handle.invokeWithArguments(EXCEPTIONS.length));
        }
    }

    /**
     * A try block empties the operand stack, so the compiler has to put aside whatever was evaluated
     * before one which appears in the middle of another expression.
     */
    public static class InterruptedStackTests {
        private final List<String> failures = new ArrayList<>();

        public static final class Counter {
            public int count = 10;
            public static int total;

            public int plus(final int first, final int second) {
                return count + first * 100 + second;
            }
        }

        public static int join(final int first, final int second) {
            return first * 100 + second;
        }

        /** An expression of value 2 which has to be evaluated with an empty stack. */
        private static Expression two() {
            return tryCatch(constant(2), makeCatch(Types.RuntimeException, constant(-1)));
        }

        private static Expression yes() {
            return tryFinally(constant(true), empty());
        }

        private static Expression text() {
            return tryFinally(constant("text"), empty());
        }

        @Test
        public void operandsEvaluatedBeforeATryBlockSurviveIt() {
            check("addition", x -> add(x, two()), 42);
            check("both operands", x -> subtract(two(), two()), 0);
            check("nested", x -> add(x, multiply(x, add(x, two()))), 40 + 40 * 42);
            check("comparison", x -> condition(greaterThan(x, two()), constant(1), constant(0)), 1);
            check("equality", x -> condition(equal(x, two()), constant(1), constant(0)), 0);
            check("short circuit", x -> condition(andAlso(greaterThan(x, constant(0)), yes()), x, two()), 40);
            check("alternative", x -> condition(orElse(lessThan(x, constant(0)), yes()), x, two()), 40);
            check("test", x -> condition(yes(), add(x, two()), x), 42);
            check("negation", x -> add(x, negate(two())), 38);
            check("conversion", x -> add(convert(x, PrimitiveTypes.Long), convert(two(), PrimitiveTypes.Long)), 42L);
            check("static call", x -> call(Type.of(InterruptedStackTests.class), "join", x, two()), 4002);
            check("instance call", x -> call(makeNew(Type.of(Counter.class)), "plus", x, two()), 4012);
            check("receiver", x -> call(text(), "substring", two()), "xt");
            check("constructed", x -> call(makeNew(Types.StringBuilder.getConstructor(Types.String), text()), "toString"),
                  "text");
            check("array elements", x -> arrayIndex(newArrayInit(PrimitiveTypes.Integer, x, two()), constant(1)), 2);
            check("array length", x -> add(x, arrayLength(newArrayBounds(PrimitiveTypes.Integer, two()))), 42);
            check("array index", x -> arrayIndex(newArrayInit(PrimitiveTypes.Integer, constant(7), constant(8), x), two()), 40);
            check("type test", x -> condition(typeEqual(text(), Types.String), x, two()), 40);
            check("instance test", x -> condition(instanceOf(text(), Types.String), x, two()), 40);
            check("invocation", x -> {
                final ParameterExpression a = parameter(PrimitiveTypes.Integer, "a");
                final ParameterExpression b = parameter(PrimitiveTypes.Integer, "b");

                return invoke(lambda(subtract(a, b), a, b), x, two());
            }, 38);
            report();
        }

        @Test
        public void assignmentsSurviveATryBlock() {
            check("variable", x -> {
                final ParameterExpression v = variable(PrimitiveTypes.Integer, "v");

                return block(new ParameterExpression[] { v }, assign(v, x), addAssign(v, two()), v);
            }, 42);
            check("array element", x -> {
                final ParameterExpression v = variable(PrimitiveTypes.Integer.makeArrayType(), "v");

                return block(
                    new ParameterExpression[] { v },
                    assign(v, newArrayInit(PrimitiveTypes.Integer, x, x, x)),
                    assign(arrayIndex(v, two()), add(x, two())),
                    addAssign(arrayIndex(v, constant(0)), two()),
                    add(multiply(arrayIndex(v, constant(2)), constant(100)), arrayIndex(v, constant(0)))
                );
            }, 4242);
            check("field", x -> {
                final ParameterExpression v = variable(Type.of(Counter.class), "v");

                return block(
                    new ParameterExpression[] { v },
                    assign(v, makeNew(Type.of(Counter.class))),
                    assign(field(v, "count"), add(x, two())),
                    addAssign(field(v, "count"), two()),
                    field(v, "count")
                );
            }, 44);
            check("static field", x -> block(
                assign(field(Type.of(Counter.class), "total"), x),
                addAssign(field(Type.of(Counter.class), "total"), two()),
                field(Type.of(Counter.class), "total")
            ), 42);
            report();
        }

        @Test
        public void jumpsAndSwitchesSurviveATryBlock() {
            check("return", x -> {
                final LabelTarget end = label(PrimitiveTypes.Integer, "end");

                return block(makeReturn(end, add(x, two())), label(end, constant(0)));
            }, 42);
            check("loop", x -> {
                final LabelTarget done = label(PrimitiveTypes.Integer, "done");

                return add(x, loop(makeBreak(done, two()), done));
            }, 42);
            check("switch value", x -> add(x, makeSwitch(
                two(),
                constant(0),
                switchCase(constant(5), constant(1)),
                switchCase(constant(7), constant(2))
            )), 47);
            check("switch case", x -> add(x, makeSwitch(
                x,
                constant(0),
                switchCase(two(), constant(40))
            )), 42);
            check("catch", x -> add(x, tryCatch(
                makeThrow(makeNew(Types.RuntimeException.getConstructor()), PrimitiveTypes.Integer),
                makeCatch(Types.RuntimeException, two())
            )), 42);
            // The sum, 42, and then the variable the finally block doubled, 80.
            check("finally", x -> {
                final ParameterExpression v = variable(PrimitiveTypes.Integer, "v");
                final ParameterExpression sum = variable(PrimitiveTypes.Integer, "sum");

                return block(
                    new ParameterExpression[] { v, sum },
                    assign(v, x),
                    assign(sum, add(v, tryFinally(two(), addAssign(v, v)))),
                    add(multiply(sum, constant(1000)), v));
            }, 42080);
            report();
        }

        @Test
        public void constantArraysKeepTheirElements() {
            final Object[] arrays = {
                new boolean[] { true, false }, new byte[] { 1, -1 }, new short[] { 300, -300 }, new char[] { 'a', 'z' },
                new int[] { 100000, -1 }, new long[] { 1L << 40, -1L }, new float[] { 1.5f, -1f },
                new double[] { 2.5d, -1d }, new String[] { "a", null }, new Integer[] { 7, null },
                new int[][] { { 1 }, { 2, 3 } }
            };

            for (final Object array : arrays) {
                try {
                    final Object result = lambda(constant(array)).compileHandle().invokeWithArguments();

                    assertTrue(Arrays.deepEquals(new Object[] { array }, new Object[] { result }));
                }
                catch (final Throwable t) {
                    failures.add(array.getClass().getSimpleName() + ": " + t);
                }
            }

            report();
        }

        private void report() {
            assertTrue(String.join("\n", failures), failures.isEmpty());
        }

        private void check(final String description, final Function<ParameterExpression, Expression> body,
                           final Object expected) {
            check(description, () -> {
                final ParameterExpression x = parameter(PrimitiveTypes.Integer, "x");

                return lambda(body.apply(x), x);
            }, expected);
        }

        private void check(final String description, final Supplier<LambdaExpression<?>> factory, final Object expected) {
            try {
                final LambdaExpression<?> lambda = factory.get();

                assertFalse(lambda.toString().isEmpty());
                assertFalse(lambda.getDebugView().isEmpty());

                final Object actual = lambda.compileHandle().invokeWithArguments(40);

                if (!expected.equals(actual)) {
                    failures.add(description + ": expected " + expected + " but was " + actual);
                }
            }
            catch (final Throwable t) {
                final String message = String.valueOf(t);

                failures.add(description + ": " + message.substring(0, Math.min(250, message.length())) + " @ " +
                             (t.getStackTrace().length > 0 ? t.getStackTrace()[0] : "") + " / " +
                             (t.getStackTrace().length > 2 ? t.getStackTrace()[2] : ""));
            }
        }
    }
}
