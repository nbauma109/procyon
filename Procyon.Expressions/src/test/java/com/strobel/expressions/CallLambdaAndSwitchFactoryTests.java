package com.strobel.expressions;

import com.strobel.core.ReadOnlyList;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.emit.SwitchOptions;
import com.strobel.reflection.Types;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class CallLambdaAndSwitchFactoryTests extends AbstractExpressionTest {
    public static final class Helpers {
        private final String _name;

        public Helpers(final String name) {
            _name = name;
        }

        public static int twice(final int value) {
            return value * 2;
        }

        public static String join(final String separator, final Object... parts) {
            final StringBuilder builder = new StringBuilder();

            for (final Object part : parts) {
                if (builder.length() > 0) {
                    builder.append(separator);
                }
                builder.append(part);
            }

            return builder.toString();
        }

        public static <T> T echo(final T value) {
            return value;
        }

        public String greet(final String other) {
            return _name + " greets " + other;
        }
    }

    private static final Type<Helpers> HELPERS = Type.of(Helpers.class);

    // ---------------------------------------------------------------------------------------------------------------
    // lambda

    @Test
    public void createsLambdasWithEveryCombinationOfNameAndTailCall() throws Throwable {
        final ParameterExpression x = parameter(PrimitiveTypes.Integer, "x");
        final Expression body = add(x, constant(1));

        final LambdaExpression<?> plain = lambda(body, x);
        final LambdaExpression<?> named = lambda("increment", body, x);
        final LambdaExpression<?> tail = lambda(body, true, x);
        final LambdaExpression<?> namedTail = lambda("increment", body, true, x);

        for (final LambdaExpression<?> lambda : new LambdaExpression<?>[]{plain, named, tail, namedTail}) {
            assertEquals(ExpressionType.Lambda, lambda.getNodeType());
            assertSame(body, lambda.getBody());
            assertEquals(1, lambda.getParameters().size());
            assertEquals(42, (int) lambda.compileHandle().invokeExact(41));
        }

        assertEquals("increment", named.getName());
        assertEquals("increment", namedTail.getName());
        assertNull(plain.getName());
        assertTrue(tail.isTailCall());
        assertTrue(namedTail.isTailCall());
        assertFalse(plain.isTailCall());
        assertFalse(named.isTailCall());
    }

    @Test
    public void createsLambdasFromParameterLists() throws Throwable {
        final ParameterExpression x = parameter(PrimitiveTypes.Integer, "x");
        final ParameterExpression y = parameter(PrimitiveTypes.Integer, "y");
        final ParameterExpressionList parameters = new ParameterExpressionList(x, y);
        final Expression body = multiply(x, y);

        assertEquals(42, (int) lambda(body, parameters).compileHandle().invokeExact(6, 7));
        assertEquals(42, (int) lambda(body, true, parameters).compileHandle().invokeExact(6, 7));
        assertEquals(2, lambda(body, parameters).getParameters().size());
    }

    @Test
    public void createsLambdasForFunctionalInterfaces() {
        final ParameterExpression x = parameter(Types.String, "x");
        final Expression body = concat(x, constant("!"));
        final Type<?> function = Type.of(java.util.function.Function.class).makeGenericType(Types.String, Types.String);

        final LambdaExpression<java.util.function.Function<String, String>> plain = lambda(function, body, x);
        final LambdaExpression<java.util.function.Function<String, String>> named = lambda(function, "shout", body, x);
        final LambdaExpression<java.util.function.Function<String, String>> tail = lambda(function, body, true, x);
        final LambdaExpression<java.util.function.Function<String, String>> namedTail = lambda(function, "shout", body, true, x);
        final LambdaExpression<java.util.function.Function<String, String>> listed =
            lambda(function, body, new ParameterExpressionList(x));
        final LambdaExpression<java.util.function.Function<String, String>> listedTail =
            lambda(function, body, true, new ParameterExpressionList(x));

        assertEquals("hey!", plain.compile().apply("hey"));
        assertEquals("hey!", named.compile().apply("hey"));
        assertEquals("hey!", tail.compile().apply("hey"));
        assertEquals("hey!", namedTail.compile().apply("hey"));
        assertEquals("hey!", listed.compile().apply("hey"));
        assertEquals("hey!", listedTail.compile().apply("hey"));
        assertEquals(function, plain.getType());
        assertTrue(namedTail.isTailCall());
        assertFalse(named.isTailCall());
    }

    @Test
    public void rejectsLambdasWhichDoNotFitTheirInterface() {
        final ParameterExpression x = parameter(Types.String, "x");
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "n");
        final Type<?> function = Type.of(java.util.function.Function.class).makeGenericType(Types.String, Types.String);
        final Expression numeric = constant(1);

        assertThrows(IllegalStateException.class, () -> lambda(function, x));
        assertThrows(IllegalStateException.class, () -> lambda(function, numeric, x));
        assertThrows(IllegalStateException.class, () -> lambda(function, x, x, x));
        assertThrows(IllegalStateException.class, () -> lambda(function, x, number));
        assertThrows(IllegalStateException.class, () -> lambda(Types.String, x, x));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // invoke

    @Test
    public void invokesLambdaExpressions() throws Throwable {
        final ParameterExpression x = parameter(PrimitiveTypes.Integer, "x");
        final LambdaExpression<?> doubler = lambda(multiply(x, constant(2)), x);

        assertEquals(PrimitiveTypes.Integer, invoke(doubler, constant(4)).getType());
        assertEquals(ExpressionType.Invoke, invoke(doubler, constant(4)).getNodeType());
        assertEquals(8, (int) lambda(invoke(doubler, constant(4))).compileHandle().invokeExact());
        assertEquals(10, (int) lambda(invoke(doubler, new ExpressionList<>(constant(5)))).compileHandle().invokeExact());
        assertSame(doubler, invoke(doubler, constant(4)).getExpression());
        assertEquals(1, invoke(doubler, constant(4)).getArguments().size());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // call

    @Test
    public void callsStaticMethodsByReferenceAndByName() throws Throwable {
        final MethodInfo twice = HELPERS.getMethod("twice", PrimitiveTypes.Integer);

        assertEquals(14, (int) lambda(call(twice, constant(7))).compileHandle().invokeExact());
        assertEquals(14, (int) lambda(call(twice, new ExpressionList<>(constant(7)))).compileHandle().invokeExact());
        assertEquals(14, (int) lambda(call((Expression) null, twice, constant(7))).compileHandle().invokeExact());
        assertEquals(14, (int) lambda(call(HELPERS, "twice", constant(7))).compileHandle().invokeExact());
        assertEquals(14, (int) lambda(call(HELPERS, "twice", TypeList.empty(), constant(7))).compileHandle().invokeExact());
        assertEquals(
            14,
            (int) lambda(call(HELPERS, "twice", TypeList.empty(), new ExpressionList<>(constant(7)))).compileHandle().invokeExact());
        assertEquals(ExpressionType.Call, call(twice, constant(7)).getNodeType());
        assertEquals(PrimitiveTypes.Integer, call(twice, constant(7)).getType());
        assertSame(twice, call(twice, constant(7)).getMethod());
        assertNull(call(twice, constant(7)).getTarget());
    }

    @Test
    public void callsInstanceMethodsByReferenceAndByName() throws Throwable {
        final Expression target = constant(new Helpers("Ann"));
        final MethodInfo greet = HELPERS.getMethod("greet", Types.String);

        assertEquals("Ann greets Bob", lambda(call(target, greet, constant("Bob"))).compileHandle().invoke());
        assertEquals("Ann greets Bob", lambda(call(target, "greet", constant("Bob"))).compileHandle().invoke());
        assertEquals("Ann greets Bob", lambda(call(target, "greet", TypeList.empty(), constant("Bob"))).compileHandle().invoke());
        assertEquals(
            "Ann greets Bob",
            lambda(call(target, "greet", TypeList.empty(), new ExpressionList<>(constant("Bob")))).compileHandle().invoke());
        assertSame(target, call(target, greet, constant("Bob")).getTarget());
    }

    @Test
    public void callsGenericMethodsWithExplicitTypeArguments() throws Throwable {
        assertEquals(
            "same",
            lambda(call(HELPERS, "echo", Type.list(Types.String), constant("same"))).compileHandle().invoke());
        assertEquals(
            Types.String,
            call(HELPERS, "echo", Type.list(Types.String), constant("same")).getType());
    }

    @Test
    public void collectsTrailingArgumentsIntoVariableArityParameters() throws Throwable {
        final Expression comma = constant(",");

        assertEquals("a,b,c", lambda(call(HELPERS, "join", comma, constant("a"), constant("b"), constant("c"))).compileHandle().invoke());
        assertEquals("a", lambda(call(HELPERS, "join", comma, constant("a"))).compileHandle().invoke());
        assertEquals("", lambda(call(HELPERS, "join", comma)).compileHandle().invoke());

        final Expression array = newArrayInit(Types.Object, constant("x"), constant("y"));

        assertEquals("x,y", lambda(call(HELPERS, "join", comma, array)).compileHandle().invoke());
    }

    @Test
    public void rejectsInvalidCalls() {
        final MethodInfo twice = HELPERS.getMethod("twice", PrimitiveTypes.Integer);
        final MethodInfo greet = HELPERS.getMethod("greet", Types.String);
        final Expression text = constant("text");
        final Expression number = constant(1);
        final Expression target = constant(new Helpers("Ann"));

        assertThrows(IllegalArgumentException.class, () -> call((MethodInfo) null, number));
        assertThrows(IllegalStateException.class, () -> call(twice, text));
        assertThrows(IllegalStateException.class, () -> call(twice));
        assertThrows(IllegalStateException.class, () -> call(greet, text));
        assertThrows(IllegalStateException.class, () -> call(target, greet, number));
        assertThrows(IllegalStateException.class, () -> call(target, "missing", number));
        assertThrows(IllegalStateException.class, () -> call(HELPERS, "missing", number));
        assertThrows(IllegalArgumentException.class, () -> call(target, (String) null, number));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // default values

    @Test
    public void createsDefaultValues() throws Throwable {
        assertEquals(0, (int) lambda(defaultValue(PrimitiveTypes.Integer)).compileHandle().invokeExact());
        assertEquals(0L, (long) lambda(defaultValue(PrimitiveTypes.Long)).compileHandle().invokeExact());
        assertEquals(0d, (double) lambda(defaultValue(PrimitiveTypes.Double)).compileHandle().invokeExact(), 0d);
        assertFalse((boolean) lambda(defaultValue(PrimitiveTypes.Boolean)).compileHandle().invokeExact());
        assertNull(lambda(defaultValue(Types.String)).compileHandle().invoke());
        assertEquals(ExpressionType.DefaultValue, defaultValue(Types.String).getNodeType());
        assertEquals(Types.String, defaultValue(Types.String).getType());
        assertThrows(IllegalArgumentException.class, () -> defaultValue(null));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // switch

    private static Object evaluate(final Expression body, final ParameterExpression parameter, final Object argument) throws Throwable {
        return lambda(body, parameter).compileHandle().invoke(argument);
    }

    @Test
    public void createsSwitchCases() {
        final SwitchCase single = switchCase(constant("one"), constant(1));
        final SwitchCase several = switchCase(constant("few"), constant(2), constant(3));
        final SwitchCase listed = switchCase(constant("listed"), new ExpressionList<>(constant(4), constant(5)));

        assertEquals(1, single.getTestValues().size());
        assertEquals(2, several.getTestValues().size());
        assertEquals(2, listed.getTestValues().size());
        assertEquals(Types.String, several.getBody().getType());
        final Expression body = constant("none");

        assertThrows(IllegalArgumentException.class, () -> switchCase(body));
    }

    @Test
    public void switchesOverIntegersWithAndWithoutDefaultBodies() throws Throwable {
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final SwitchCase one = switchCase(constant("one"), constant(1));
        final SwitchCase two = switchCase(constant("two"), constant(2), constant(3));

        final Expression withDefault = makeSwitch(number, constant("other"), one, two);

        assertEquals(Types.String, withDefault.getType());
        assertEquals(ExpressionType.Switch, withDefault.getNodeType());
        assertEquals("one", evaluate(withDefault, number, 1));
        assertEquals("two", evaluate(withDefault, number, 2));
        assertEquals("two", evaluate(withDefault, number, 3));
        assertEquals("other", evaluate(withDefault, number, 9));

        final Expression withOptions = makeSwitch(number, SwitchOptions.PreferTable, constant("other"), one, two);

        assertEquals("two", evaluate(withOptions, number, 3));
        assertEquals("other", evaluate(withOptions, number, 0));

        final Expression typed = makeSwitch(Types.Object, number, constant("other"), one, two);

        assertEquals(Types.Object, typed.getType());
        assertEquals("one", evaluate(typed, number, 1));

        final Expression typedWithOptions = makeSwitch(Types.Object, number, SwitchOptions.PreferLookup, constant("other"), one, two);

        assertEquals("two", evaluate(typedWithOptions, number, 2));
    }

    @Test
    public void switchesWithoutDefaultBodiesOverVoidResults() throws Throwable {
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final ParameterExpression result = variable(PrimitiveTypes.Integer, "result");
        final SwitchCase one = switchCase(block(PrimitiveTypes.Void, assign(result, constant(10))), constant(1));
        final SwitchCase two = switchCase(block(PrimitiveTypes.Void, assign(result, constant(20))), constant(2));
        final Expression body = block(
            variables(result),
            assign(result, constant(0)),
            makeSwitch(number, SwitchOptions.Default, one, two),
            result);

        assertEquals(10, evaluate(body, number, 1));
        assertEquals(20, evaluate(body, number, 2));
        assertEquals(0, evaluate(body, number, 3));
    }

    @Test
    public void switchesOverStringsAndReadOnlyCaseLists() throws Throwable {
        final ParameterExpression text = parameter(Types.String, "text");
        final SwitchCase a = switchCase(constant(1), constant("a"));
        final SwitchCase b = switchCase(constant(2), constant("b"), constant("c"));

        final Expression plain = makeSwitch(text, constant(0), a, b);

        assertEquals(1, evaluate(plain, text, "a"));
        assertEquals(2, evaluate(plain, text, "c"));
        assertEquals(0, evaluate(plain, text, "z"));

        final Expression listed = makeSwitch(text, SwitchOptions.Default, constant(0), null, new ReadOnlyList<>(a, b));

        assertEquals(2, evaluate(listed, text, "b"));
        assertEquals(0, evaluate(listed, text, "q"));
    }

    @Test
    public void rejectsInvalidSwitches() {
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final Expression text = constant("text");
        final Expression other = constant("other");
        final Expression three = constant(3);
        final SwitchCase one = switchCase(constant("one"), constant(1));
        final SwitchCase mismatched = switchCase(constant(2), constant(2));
        final SwitchCase wrongTest = switchCase(constant("x"), constant("x"));

        assertThrows(IllegalArgumentException.class, () -> makeSwitch(number));
        assertThrows(IllegalStateException.class, () -> makeSwitch(number, other, one, mismatched));
        assertThrows(IllegalStateException.class, () -> makeSwitch(number, three, one));
        assertThrows(IllegalStateException.class, () -> makeSwitch(number, one, wrongTest));
        assertThrows(IllegalStateException.class, () -> makeSwitch(number, one));
        assertThrows(IllegalArgumentException.class, () -> makeSwitch(text, other, (SwitchCase) null));
    }
}
