package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/**
 * A try block empties the operand stack, so the compiler has to put aside whatever was evaluated
 * before one which appears in the middle of another expression.
 */
public class InterruptedStackTests {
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
        check("array index", x -> arrayIndex(newArrayInit(PrimitiveTypes.Integer, x, x, x), two()), 40);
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
        check("finally", x -> {
            final ParameterExpression v = variable(PrimitiveTypes.Integer, "v");

            return block(new ParameterExpression[] { v }, assign(v, x), add(v, tryFinally(two(), addAssign(v, v))));
        }, 42);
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
