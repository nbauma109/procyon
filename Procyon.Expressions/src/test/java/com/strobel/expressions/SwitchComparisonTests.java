package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class SwitchComparisonTests {
    public static final class Comparisons {
        public static boolean sameLength(final String left, final String right) {
            return left.length() == right.length();
        }

        public static boolean sameLengthObjects(final String left, final Object right) {
            return left.length() == right.toString().length();
        }

        public static int notABoolean(final String left, final String right) {
            return left.compareTo(right);
        }

        public static boolean sameParity(final int left, final int right) {
            return (left & 1) == (right & 1);
        }

        public static Object objectResult(final String left, final String right) {
            return left.equals(right);
        }

        public static boolean oneArgument(final String left) {
            return left.isEmpty();
        }
    }

    private static final Type<Comparisons> COMPARISONS = Type.of(Comparisons.class);

    private static MethodInfo method(final String name, final Type<?>... parameters) {
        return COMPARISONS.getMethod(name, parameters);
    }

    @Test
    public void aSwitchRemembersItsComparisonMethod() {
        final ParameterExpression text = parameter(Types.String, "text");
        final MethodInfo comparison = method("sameLength", Types.String, Types.String);
        final SwitchExpression body = makeSwitch(
            text,
            constant(-1),
            comparison,
            switchCase(constant(1), constant("a")),
            switchCase(constant(2), constant("bb"), constant("cc")));

        assertEquals(comparison, body.getComparison());
        assertEquals(2, body.getCases().size());
        assertEquals(PrimitiveTypes.Integer, body.getType());
    }

    @Test
    public void aStringSwitchMatchesCasesWithItsComparisonMethod() throws Throwable {
        final ParameterExpression text = parameter(Types.String, "text");
        final Expression body = makeSwitch(
            text,
            constant(-1),
            method("sameLength", Types.String, Types.String),
            switchCase(constant(1), constant("a")),
            switchCase(constant(2), constant("bb"), constant("cc")));
        final MethodHandle handle = lambda(body, text).compileHandle();

        assertEquals(1, handle.invokeWithArguments("x"));
        assertEquals(2, handle.invokeWithArguments("zz"));
        assertEquals(-1, handle.invokeWithArguments("zzz"));
    }

    @Test
    public void anIntegerSwitchMatchesCasesWithItsComparisonMethod() throws Throwable {
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final Expression body = makeSwitch(
            number,
            constant("none"),
            method("sameParity", PrimitiveTypes.Integer, PrimitiveTypes.Integer),
            switchCase(constant("even"), constant(0)),
            switchCase(constant("odd"), constant(1)));
        final MethodHandle handle = lambda(body, number).compileHandle();

        assertEquals("even", handle.invokeWithArguments(10));
        assertEquals("odd", handle.invokeWithArguments(7));
    }

    @Test
    public void aSwitchWithoutAComparisonMethodUsesTheDefaultEquality() {
        final ParameterExpression text = parameter(Types.String, "text");
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");

        assertEquals("equals", makeSwitch(text, constant(0), switchCase(constant(1), constant("a"))).getComparison().getName());
        assertNull(makeSwitch(number, constant(0), switchCase(constant(1), constant(1))).getComparison());
    }

    @Test
    public void testValuesOnlyNeedToFitTheComparisonsSecondParameter() {
        final ParameterExpression text = parameter(Types.String, "text");
        final MethodInfo comparison = method("sameLengthObjects", Types.String, Types.Object);

        final Expression zero = constant(0);
        final MethodInfo strict = method("sameLength", Types.String, Types.String);
        final SwitchCase integerCase = switchCase(constant(1), constant(1));

        assertEquals(comparison, makeSwitch(text, zero, comparison, switchCase(constant(5), constant(12345))).getComparison());
        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, strict, integerCase));
    }

    @Test
    public void rejectsComparisonsAndCasesWhichCannotWork() {
        final ParameterExpression text = parameter(Types.String, "text");
        final SwitchCase stringCase = switchCase(constant(1), constant("a"));
        final SwitchCase integerCase = switchCase(constant(2), constant(2));
        final Expression zero = constant(0);
        final MethodInfo oneArgument = method("oneArgument", Types.String);
        final MethodInfo notABoolean = method("notABoolean", Types.String, Types.String);

        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, oneArgument, stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, notABoolean, stringCase));
        final MethodInfo objectResult = method("objectResult", Types.String, Types.String);

        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, objectResult, stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(null, zero, stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, stringCase, integerCase));
        assertEquals(PrimitiveTypes.Integer, makeSwitch(text, zero, stringCase).getType());
    }
}
