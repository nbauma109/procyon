package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** Boolean operators have to take any mix of primitive and boxed operands. */
public class BoxedLogicTests {
    private static final Type<?>[] TYPES = { PrimitiveTypes.Boolean, Types.Boolean };

    private final List<String> failures = new ArrayList<>();

    @Test
    public void binaryOperatorsMatchJava() {
        final ExpressionType[] operators = {
            ExpressionType.And, ExpressionType.Or, ExpressionType.ExclusiveOr, ExpressionType.AndAlso,
            ExpressionType.OrElse, ExpressionType.Equal, ExpressionType.NotEqual
        };

        for (final Type<?> leftType : TYPES) {
            for (final Type<?> rightType : TYPES) {
                for (final ExpressionType operator : operators) {
                    for (int bits = 0; bits < 4; bits++) {
                        final boolean a = (bits & 1) != 0;
                        final boolean b = (bits & 2) != 0;
                        final boolean expected = apply(operator, a, b);
                        final String description = operator + " " + leftType.getName() + " " + a + ", " +
                                                   rightType.getName() + " " + b;

                        check(description, leftType, rightType, operator, false, expected, a, b);
                        check(description + " as test", leftType, rightType, operator, true, expected, a, b);
                    }
                }
            }
        }

        assertTrue(failures.size() + " failures:\n" +
                   String.join("\n", failures.subList(0, failures.size())), failures.isEmpty());
    }

    private static boolean apply(final ExpressionType operator, final boolean a, final boolean b) {
        switch (operator) {
            case And:
            case AndAlso:
                return a && b;
            case Or:
            case OrElse:
                return a || b;
            case Equal:
                return a == b;
            default:
                return a != b;
        }
    }

    private void check(final String description, final Type<?> leftType, final Type<?> rightType,
                       final ExpressionType operator, final boolean asTest, final boolean expected,
                       final boolean a, final boolean b) {
        try {
            final ParameterExpression left = parameter(leftType, "left");
            final ParameterExpression right = parameter(rightType, "right");
            Expression body = makeBinary(operator, left, right);

            if (asTest) {
                body = condition(
                    body.getType() == PrimitiveTypes.Boolean ? body : convert(body, PrimitiveTypes.Boolean),
                    constant(true),
                    constant(false)
                );
            }

            final LambdaExpression<?> lambda = lambda(body, left, right);
            final Object actual = lambda.compileHandle().invokeWithArguments(a, b);

            assertFalse(lambda.getDebugView().isEmpty());

            if (!Boolean.valueOf(expected).equals(actual)) {
                failures.add(description + ": expected " + expected + " but was " + actual);
            }
        }
        catch (final Throwable t) {
            final String message = String.valueOf(t);

            failures.add(description + ": " + message.substring(0, Math.min(180, message.length())));
        }
    }
}
