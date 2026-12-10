package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.util.concurrent.atomic.AtomicInteger;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** The behaviour described by the "Expressions Framework" and "Home" pages of the Procyon wiki. */
public class WikiExpressionsTests {
    public static boolean recordCall(final AtomicInteger calls) {
        calls.incrementAndGet();
        return true;
    }

    @Test
    public void theForEachExampleOfTheHomePagePrintsEachItem() throws UnsupportedEncodingException {
        final ConstantExpression items = constant(new String[] { "one", "two", "three" });
        final ParameterExpression item = variable(Types.String, "item");
        final LambdaExpression<Runnable> runnable = lambda(
            Type.of(Runnable.class),
            forEach(
                item,
                items,
                call(field(null, Types.System.getField("out")), "printf", constant("Got item: %s%n"), item)
            )
        );
        final Runnable delegate = runnable.compile();
        final PrintStream console = System.out;
        final ByteArrayOutputStream printed = new ByteArrayOutputStream();

        try (final PrintStream capture = new PrintStream(printed, true, "UTF-8")) {
            System.setOut(capture);
            delegate.run();
        }
        finally {
            System.setOut(console);
        }

        assertEquals(
            String.format("Got item: one%nGot item: two%nGot item: three%n"),
            new String(printed.toByteArray(), "UTF-8")
        );
    }

    @Test
    public void onlyTheBitwiseOperatorEvaluatesBothOperands() throws Throwable {
        final AtomicInteger calls = new AtomicInteger();
        final Expression counted = call(
            Type.of(WikiExpressionsTests.class), "recordCall", constant(calls, Type.of(AtomicInteger.class))
        );

        assertEquals(Boolean.FALSE, evaluate(andAlso(constant(false), counted)));
        assertEquals(0, calls.get());
        assertEquals(Boolean.FALSE, evaluate(and(constant(false), counted)));
        assertEquals(1, calls.get());
        assertEquals(Boolean.TRUE, evaluate(orElse(constant(true), counted)));
        assertEquals(1, calls.get());
        assertEquals(Boolean.TRUE, evaluate(or(constant(true), counted)));
        assertEquals(2, calls.get());
    }

    @Test
    public void coalesceReturnsTheRightOperandForNull() throws Throwable {
        assertEquals("right", evaluate(coalesce(constant(null, Types.String), constant("right"))));
        assertEquals("left", evaluate(coalesce(constant("left"), constant("right"))));
    }

    @Test
    public void aBlockHasTheTypeOfItsLastExpressionUnlessGiven() {
        assertEquals(Types.String, block(constant(1), constant("last")).getType());
        assertEquals(PrimitiveTypes.Void, block(PrimitiveTypes.Void, constant(1), constant("last")).getType());
    }

    @Test
    public void defaultValuesAreZeroFalseOrNull() throws Throwable {
        assertEquals(0, evaluate(defaultValue(PrimitiveTypes.Integer)));
        assertEquals(false, evaluate(defaultValue(PrimitiveTypes.Boolean)));
        assertEquals('\0', evaluate(defaultValue(PrimitiveTypes.Character)));
        assertNull(evaluate(defaultValue(Types.String)));
        assertEquals(PrimitiveTypes.Void, empty().getType());
    }

    @Test
    public void aConditionNeedsABooleanTest() {
        final Expression one = constant(1);

        assertThrows(RuntimeException.class, () -> condition(one, one, one));
    }

    @Test
    public void lambdasCompileToMethodHandles() throws Throwable {
        assertEquals(42, lambda(constant(42)).compileHandle().invokeWithArguments());
    }

    private static Object evaluate(final Expression body) throws Throwable {
        return lambda(body).compileHandle().invokeWithArguments();
    }
}
