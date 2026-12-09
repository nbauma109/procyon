package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;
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
    public void testValuesOnlyNeedToFitTheComparisonsSecondParameter() {
        final ParameterExpression text = parameter(Types.String, "text");
        final MethodInfo comparison = method("sameLengthObjects", Types.String, Types.Object);

        assertEquals(comparison, makeSwitch(text, constant(0), comparison, switchCase(constant(5), constant(12345))).getComparison());
        assertThrows(RuntimeException.class, () -> makeSwitch(
            text, constant(0), method("sameLength", Types.String, Types.String),
            switchCase(constant(1), constant(1))));
    }

    @Test
    public void rejectsComparisonsAndCasesWhichCannotWork() {
        final ParameterExpression text = parameter(Types.String, "text");
        final SwitchCase stringCase = switchCase(constant(1), constant("a"));

        assertThrows(RuntimeException.class, () -> makeSwitch(
            text, constant(0), method("oneArgument", Types.String), stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(
            text, constant(0), method("notABoolean", Types.String, Types.String), stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, constant(0)));
        assertThrows(RuntimeException.class, () -> makeSwitch(text, stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(null, constant(0), stringCase));
        assertThrows(RuntimeException.class, () -> makeSwitch(
            text, constant(0), switchCase(constant(1), constant("a")), switchCase(constant(2), constant(2))));
        assertEquals(PrimitiveTypes.Integer, makeSwitch(text, constant(0), stringCase).getType());
    }
}
