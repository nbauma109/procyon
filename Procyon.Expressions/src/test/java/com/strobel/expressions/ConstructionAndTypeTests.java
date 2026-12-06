package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class ConstructionAndTypeTests {
    public static final class Fixture {
        private final int number;
        private final String text;

        public Fixture() {
            this(0, "");
        }

        public Fixture(final int number) {
            this(number, "single");
        }

        public Fixture(final int number, final String text) {
            this.number = number;
            this.text = text;
        }

        public int getNumber() {
            return number;
        }

        public String getText() {
            return text;
        }
    }

    @Test
    public void preservesConstructorArgumentsAfterTypeBasedResolution() throws Throwable {
        final Type<Fixture> type = Type.of(Fixture.class);
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final ParameterExpression text = parameter(Types.String, "text");
        final NewExpression creation = makeNew(type, number, text);
        assertEquals(2, creation.getArgumentCount());
        assertSame(number, creation.getArgument(0));
        assertSame(text, creation.getArgument(1));

        final MethodHandle handle = lambda(creation, number, text).compileHandle();
        final Fixture result = (Fixture) handle.invokeExact(42, "value");
        assertEquals(42, result.getNumber());
        assertEquals("value", result.getText());
    }

    @Test
    public void resolvesZeroAndSingleArgumentConstructors() throws Throwable {
        final Type<Fixture> type = Type.of(Fixture.class);
        final MethodHandle empty = lambda(makeNew(type)).compileHandle();
        final Fixture defaultValue = (Fixture) empty.invokeExact();
        assertEquals(0, defaultValue.getNumber());
        assertEquals("", defaultValue.getText());

        final MethodHandle single = lambda(makeNew(type, constant(17))).compileHandle();
        final Fixture supplied = (Fixture) single.invokeExact();
        assertEquals(17, supplied.getNumber());
        assertEquals("single", supplied.getText());
    }

    @Test
    public void updatesConstructorArgumentsWithoutChangingConstructor() throws Throwable {
        final NewExpression original = makeNew(Type.of(Fixture.class), constant(3), constant("old"));
        assertSame(original, original.update(original.getArguments()));
        final ExpressionList<Expression> arguments = new ExpressionList<>(constant(8), constant("new"));
        final NewExpression updated = original.update(arguments);
        assertSame(original.getConstructor(), updated.getConstructor());
        assertSame(arguments.get(0), updated.getArgument(0));
        assertSame(arguments.get(1), updated.getArgument(1));

        final MethodHandle handle = lambda(updated).compileHandle();
        final Fixture result = (Fixture) handle.invokeExact();
        assertEquals(8, result.getNumber());
        assertEquals("new", result.getText());
    }

    @Test
    public void distinguishesExactConstantTypesFromAssignableTypes() throws Throwable {
        final Expression value = constant(Integer.valueOf(7), Types.Number);
        assertBooleanResult(true, typeEqual(value, Types.Integer));
        assertBooleanResult(false, typeEqual(value, Types.Number));
        assertBooleanResult(false, typeEqual(value, Types.Object));
        assertBooleanResult(true, instanceOf(value, Types.Number));
        assertBooleanResult(true, instanceOf(value, Types.Object));
        assertBooleanResult(false, typeEqual(constant(null, Types.Number), Types.Number));
    }

    @Test
    public void agreesWithExactTypeChecksOnParameters() throws Throwable {
        final ParameterExpression number = parameter(Types.Number, "number");
        final MethodHandle handle = lambda(typeEqual(number, Types.Number), number).compileHandle();
        final boolean parameterResult = (boolean) handle.invokeExact((Number) Integer.valueOf(7));
        assertBooleanResult(parameterResult, typeEqual(constant(Integer.valueOf(7), Types.Number), Types.Number));
        assertBooleanResult(true, typeEqual(constant(7), Types.Integer));
        assertBooleanResult(false, typeEqual(constant(7), Types.Number));
        assertBooleanResult(true, typeEqual(constant("text"), Types.String));
        assertBooleanResult(false, typeEqual(constant("text"), Types.Object));
    }

    @Test
    public void rendersTestedTypesRatherThanBooleanResultTypes() {
        final ParameterExpression value = parameter(Types.Object, "value");
        final TypeBinaryExpression assignable = instanceOf(value, Types.String);
        final TypeBinaryExpression exact = typeEqual(value, Types.Number);
        assertSame(PrimitiveTypes.Boolean, assignable.getType());
        assertSame(PrimitiveTypes.Boolean, exact.getType());
        assertTypeView(assignable, ".InstanceOf", Types.String);
        assertTypeView(exact, ".TypeEqual", Types.Number);
    }

    @Test
    public void createsArraysFromIntegralBounds() throws Throwable {
        final ParameterExpression length = parameter(PrimitiveTypes.Long, "length");
        final MethodHandle integers = lambda(newArrayBounds(PrimitiveTypes.Integer, length), length).compileHandle();
        final MethodHandle strings = lambda(newArrayBounds(Types.String, length), length).compileHandle();
        assertArrayEquals(new int[3], (int[]) integers.invokeExact(3L));
        assertArrayEquals(new String[2], (String[]) strings.invokeExact(2L));
        assertArrayEquals(new int[0], (int[]) integers.invokeExact(0L));
    }

    private static void assertTypeView(final TypeBinaryExpression expression, final String operation,
                                       final Type<?> testedType) {
        final String view = expression.getDebugView().replaceAll("\\s+", " ");
        assertTrue(view, view.contains(operation + " " + testedType));
    }

    private static void assertBooleanResult(final boolean expected, final Expression expression) throws Throwable {
        final MethodHandle handle = lambda(expression).compileHandle();
        assertEquals(expected, (boolean) handle.invokeExact());
    }
}
