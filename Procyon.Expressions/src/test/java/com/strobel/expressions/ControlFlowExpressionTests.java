package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import com.strobel.reflection.emit.SwitchOptions;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** Switches and exception handling give the results of the Java statements, wherever they are nested. */
public class ControlFlowExpressionTests {
    private static final MethodInfo SUM = Type.of(Integer.class).getMethod("sum", PrimitiveTypes.Integer, PrimitiveTypes.Integer);
    /** The message of the failure of parsing a text, which depends on the JDK. */
    private static String parseFailure(final String text) {
        try {
            Integer.parseInt(text);
        }
        catch (final NumberFormatException e) {
            return e.getMessage();
        }

        throw new AssertionError(text + " parses");
    }

    private static final MethodInfo PARSE = Type.of(Integer.class).getMethod("parseInt", Types.String);

    @Test
    public void switchesOnStringsIncludingCollidingHashCodes() throws Throwable {
        final ParameterExpression key = parameter(Types.String, "key");

        for (final SwitchOptions options : new SwitchOptions[] {
            SwitchOptions.Default, SwitchOptions.PreferTable, SwitchOptions.PreferLookup, SwitchOptions.PreferTrie }) {

            // "Aa" and "BB" have the same hash code.
            final Expression choice = makeSwitch(
                key,
                options,
                constant(-1),
                (MethodInfo) null,
                switchCase(constant(1), constant("Aa")),
                switchCase(constant(2), constant("BB"), constant("b")),
                switchCase(constant(3), constant(""))
            );
            final MethodHandle handle = lambda(choice, key).compileHandle();

            assertEquals(options.toString(), 1, (int) handle.invoke("Aa"));
            assertEquals(options.toString(), 2, (int) handle.invoke("BB"));
            assertEquals(options.toString(), 2, (int) handle.invoke("b"));
            assertEquals(options.toString(), 3, (int) handle.invoke(""));
            assertEquals(options.toString(), -1, (int) handle.invoke("other"));
        }
    }

    @Test
    public void switchesOnIntegersWithSeveralValuesPerCase() throws Throwable {
        final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");

        for (final SwitchOptions options : new SwitchOptions[] {
            SwitchOptions.Default, SwitchOptions.PreferTable, SwitchOptions.PreferLookup }) {

            final Expression choice = makeSwitch(
                key,
                options,
                constant("none"),
                (MethodInfo) null,
                switchCase(constant("few"), constant(1), constant(2), constant(3)),
                switchCase(constant("many"), constant(100), constant(1000)),
                switchCase(constant("negative"), constant(-5))
            );
            final MethodHandle handle = lambda(choice, key).compileHandle();

            assertEquals("few", (String) handle.invoke(2));
            assertEquals("many", (String) handle.invoke(1000));
            assertEquals("negative", (String) handle.invoke(-5));
            assertEquals("none", (String) handle.invoke(50));
        }
    }

    @Test
    public void switchesWithoutADefaultWhenTheCasesProduceNothing() throws Throwable {
        final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
        final ParameterExpression seen = variable(PrimitiveTypes.Integer, "seen");
        final Expression choice = block(
            new ParameterExpression[] { seen },
            assign(seen, constant(0)),
            makeSwitch(
                key,
                switchCase(block(PrimitiveTypes.Void, assign(seen, constant(10)), empty()), constant(1)),
                switchCase(block(PrimitiveTypes.Void, assign(seen, constant(20)), empty()), constant(2))
            ),
            seen
        );
        final MethodHandle handle = lambda(choice, key).compileHandle();

        assertEquals(10, (int) handle.invoke(1));
        assertEquals(20, (int) handle.invoke(2));
        assertEquals(0, (int) handle.invoke(3));
    }

    @Test
    public void catchesByTypeAndRunsFinallyBlocks() throws Throwable {
        final ParameterExpression text = parameter(Types.String, "text");
        final ParameterExpression error = variable(Type.of(NumberFormatException.class), "error");
        final ParameterExpression calls = variable(PrimitiveTypes.Integer, "calls");
        final Expression attempt = tryCatchFinally(
            call(PARSE, text),
            postIncrementAssign(calls),
            makeCatch(error, constant(-1)),
            makeCatch(Type.of(NullPointerException.class), constant(-2))
        );
        final Expression body = block(new ParameterExpression[] { calls }, assign(calls, constant(0)), attempt);
        final Expression counted = block(new ParameterExpression[] { calls }, assign(calls, constant(0)), attempt, calls);
        final MethodHandle value = lambda(body, text).compileHandle();
        final MethodHandle count = lambda(counted, text).compileHandle();

        assertEquals(42, (int) value.invoke("42"));
        assertEquals(-1, (int) value.invoke("forty-two"));
        // Parsing null is reported as a malformed number, not as a null reference.
        assertEquals(-1, (int) value.invoke((String) null));
        assertEquals(1, (int) count.invoke("42"));
        assertEquals(1, (int) count.invoke("forty-two"));
    }

    @Test
    public void handlesAnErrorThroughItsVariableAndRethrowsOthers() throws Throwable {
        final ParameterExpression text = parameter(Types.String, "text");
        final ParameterExpression error = variable(Type.of(NumberFormatException.class), "error");
        final Expression message = call(error, Types.Throwable.getMethod("getMessage"));
        final Expression guarded = makeTry(
            Types.String,
            convert(call(PARSE, text), Types.String),
            makeCatch(error, message)
        );
        final MethodHandle handle = lambda(guarded, text).compileHandle();
        assertEquals("42", (String) handle.invoke("42"));
        assertEquals(parseFailure("x"), (String) handle.invoke("x"));
        assertEquals(parseFailure(null), (String) handle.invoke((String) null));

        final Expression thrower = makeThrow(
            makeNew(Type.of(IllegalStateException.class).getConstructor(Types.String), constant("stop")));
        final MethodHandle failing = lambda(tryFinally(thrower, empty())).compileHandle();

        assertEquals("stop", assertThrows(IllegalStateException.class, failing::invoke).getMessage());
    }

    @Test
    public void spillsTheStackWhenTryAndSwitchAreOperands() throws Throwable {
        final ParameterExpression text = parameter(Types.String, "text");
        final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
        final Expression parsed = tryCatch(call(PARSE, text), makeCatch(Type.of(NumberFormatException.class), constant(0)));
        final Expression chosen = makeSwitch(
            key, constant(100), switchCase(constant(7), constant(1)), switchCase(constant(8), constant(2)));
        final MethodHandle inCall = lambda(call(SUM, constant(1000), parsed), text).compileHandle();
        final MethodHandle inBinary = lambda(add(constant(1), parsed), text).compileHandle();
        final MethodHandle switchInCall = lambda(call(SUM, constant(1000), chosen), key).compileHandle();
        final MethodHandle both = lambda(call(SUM, parsed, chosen), text, key).compileHandle();
        final MethodHandle conditional = lambda(
            condition(greaterThan(parsed, constant(5)), call(SUM, parsed, constant(1)), constant(-1)), text).compileHandle();

        assertEquals(1042, (int) inCall.invoke("42"));
        assertEquals(1000, (int) inCall.invoke("bad"));
        assertEquals(43, (int) inBinary.invoke("42"));
        assertEquals(1008, (int) switchInCall.invoke(2));
        assertEquals(1100, (int) switchInCall.invoke(9));
        assertEquals(49, (int) both.invoke("42", 1));
        assertEquals(100, (int) both.invoke("bad", 3));
        assertEquals(43, (int) conditional.invoke("42"));
        assertEquals(-1, (int) conditional.invoke("3"));
    }

    @Test
    public void rejectsMalformedTryAndSwitchExpressions() {
        final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
        final Expression one = constant(1);
        final Expression text = constant("text");
        final Expression nothing = empty();
        final SwitchCase caseOne = switchCase(one, one);
        final SwitchCase mixed = switchCase(one, one, constant("one"));
        final CatchBlock mistyped = makeCatch(Types.Throwable, text);

        assertThrows(IllegalStateException.class, () -> tryCatch(one));
        assertThrows(IllegalStateException.class, () -> makeTry(Types.String, one, nothing));
        assertThrows(IllegalStateException.class, () -> tryCatch(one, mistyped));
        assertThrows(IllegalStateException.class, () -> makeSwitch(key, caseOne));
        assertThrows(IllegalStateException.class, () -> makeSwitch(key, text, caseOne));
        assertThrows(IllegalStateException.class, () -> makeSwitch(key, one, mixed));
        assertThrows(IllegalArgumentException.class, () -> switchCase(one));
    }
}
