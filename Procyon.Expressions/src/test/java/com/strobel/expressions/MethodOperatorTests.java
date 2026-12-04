package com.strobel.expressions;

import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.Type;
import org.junit.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** Operators on types without a bytecode instruction call the methods which implement them. */
public class MethodOperatorTests {
    private static final Type<BigInteger> BIG = Type.of(BigInteger.class);
    private static final Type<BigDecimal> DECIMAL = Type.of(BigDecimal.class);
    private static final BigInteger LEFT = BigInteger.valueOf(100);
    private static final BigInteger RIGHT = BigInteger.valueOf(7);

    private final List<String> failures = new ArrayList<>();

    @Test
    public void operatorsFindTheMethodsOfTheOperandType() {
        binary(ExpressionType.Add, LEFT.add(RIGHT));
        binary(ExpressionType.Subtract, LEFT.subtract(RIGHT));
        binary(ExpressionType.Multiply, LEFT.multiply(RIGHT));
        binary(ExpressionType.Divide, LEFT.divide(RIGHT));
        binary(ExpressionType.And, LEFT.and(RIGHT));
        binary(ExpressionType.Or, LEFT.or(RIGHT));
        binary(ExpressionType.ExclusiveOr, LEFT.xor(RIGHT));
        binary(ExpressionType.AddAssign, LEFT.add(RIGHT));
        binary(ExpressionType.SubtractAssign, LEFT.subtract(RIGHT));
        binary(ExpressionType.MultiplyAssign, LEFT.multiply(RIGHT));
        binary(ExpressionType.DivideAssign, LEFT.divide(RIGHT));
        binary(ExpressionType.AndAssign, LEFT.and(RIGHT));
        binary(ExpressionType.OrAssign, LEFT.or(RIGHT));
        binary(ExpressionType.ExclusiveOrAssign, LEFT.xor(RIGHT));
        report();
    }

    @Test
    public void comparisonsUseTheNaturalOrder() {
        for (final BigInteger right : new BigInteger[] { RIGHT, LEFT, LEFT.add(RIGHT) }) {
            final int order = LEFT.compareTo(right);

            check("less than " + right, () -> pair(BIG, Expression::lessThan), order < 0, LEFT, right);
            check("at most " + right, () -> pair(BIG, Expression::lessThanOrEqual), order <= 0, LEFT, right);
            check("greater than " + right, () -> pair(BIG, Expression::greaterThan), order > 0, LEFT, right);
            check("at least " + right, () -> pair(BIG, Expression::greaterThanOrEqual), order >= 0, LEFT, right);
            check("equal " + right, () -> pair(BIG, Expression::equal), order == 0, LEFT, right);
            check("not equal " + right, () -> pair(BIG, Expression::notEqual), order != 0, LEFT, right);
            check(
                "branch on " + right,
                () -> pair(BIG, (a, b) -> condition(lessThan(a, b), constant("less"), constant("not less"))),
                order < 0 ? "less" : "not less",
                LEFT,
                right
            );
        }

        report();
    }

    @Test
    public void operatorsCallAnExplicitMethod() {
        final MethodInfo larger = helper("larger");
        final BigInteger expected = LEFT.max(RIGHT);

        check("add", () -> pair(BIG, (a, b) -> add(a, b, larger)), expected, LEFT, RIGHT);
        check("subtract", () -> pair(BIG, (a, b) -> subtract(a, b, larger)), expected, LEFT, RIGHT);
        check("multiply", () -> pair(BIG, (a, b) -> multiply(a, b, larger)), expected, LEFT, RIGHT);
        check("divide", () -> pair(BIG, (a, b) -> divide(a, b, larger)), expected, LEFT, RIGHT);
        check("modulo", () -> pair(BIG, (a, b) -> modulo(a, b, larger)), expected, LEFT, RIGHT);
        check("and", () -> pair(BIG, (a, b) -> and(a, b, larger)), expected, LEFT, RIGHT);
        check("or", () -> pair(BIG, (a, b) -> or(a, b, larger)), expected, LEFT, RIGHT);
        check("exclusive or", () -> pair(BIG, (a, b) -> exclusiveOr(a, b, larger)), expected, LEFT, RIGHT);
        check("left shift", () -> pair(BIG, (a, b) -> leftShift(a, b, larger)), expected, LEFT, RIGHT);
        check("right shift", () -> pair(BIG, (a, b) -> rightShift(a, b, larger)), expected, LEFT, RIGHT);
        check("unsigned shift", () -> pair(BIG, (a, b) -> unsignedRightShift(a, b, larger)), expected, LEFT, RIGHT);
        check("add assign", () -> pair(BIG, (a, b) -> addAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("subtract assign", () -> pair(BIG, (a, b) -> subtractAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("multiply assign", () -> pair(BIG, (a, b) -> multiplyAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("divide assign", () -> pair(BIG, (a, b) -> divideAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("modulo assign", () -> pair(BIG, (a, b) -> moduloAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("and assign", () -> pair(BIG, (a, b) -> andAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("or assign", () -> pair(BIG, (a, b) -> orAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("xor assign", () -> pair(BIG, (a, b) -> exclusiveOrAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("left shift assign", () -> pair(BIG, (a, b) -> leftShiftAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("right shift assign", () -> pair(BIG, (a, b) -> rightShiftAssign(a, b, larger)), expected, LEFT, RIGHT);
        check("unsigned assign", () -> pair(BIG, (a, b) -> unsignedRightShiftAssign(a, b, larger)), expected, LEFT, RIGHT);
        report();
    }

    @Test
    public void unaryOperatorsCallAnExplicitMethodOfTheOperand() {
        final MethodInfo negation = BIG.getMethod("negate");
        final BigInteger expected = LEFT.negate();

        unary("negate", a -> negate(a, negation), expected);
        unary("unary plus", a -> unaryPlus(a, negation), expected);
        unary("not", a -> not(a, negation), expected);
        unary("ones complement", a -> onesComplement(a, negation), expected);
        unary("increment", a -> increment(a, negation), expected);
        unary("decrement", a -> decrement(a, negation), expected);
        unary("pre-increment", a -> preIncrementAssign(a, negation), expected);
        unary("pre-decrement", a -> preDecrementAssign(a, negation), expected);
        unary("post-increment", a -> postIncrementAssign(a, negation), LEFT);
        unary("post-decrement", a -> postDecrementAssign(a, negation), LEFT);
        report();
    }

    @Test
    public void unaryOperatorsFindTheMethodsOfTheOperandType() {
        unary("negate", a -> negate(a), LEFT.negate());
        unary("ones complement", a -> onesComplement(a), LEFT.not());
        assertEquals(ExpressionType.OnesComplement, onesComplement(constant(1)).getNodeType());
        report();
    }

    @Test
    public void staticMethodsDoNotImplementUnaryOperators() {
        final ParameterExpression a = parameter(BIG, "a");
        final MethodInfo doubled = helper("doubled");

        assertThrows(IllegalStateException.class, () -> negate(a, doubled));
    }

    @Test
    public void decimalsAreAddedAndOrdered() {
        final BigDecimal left = new BigDecimal("2.50");
        final BigDecimal right = new BigDecimal("0.75");

        check("add", () -> pair(DECIMAL, Expression::add), left.add(right), left, right);
        check("multiply", () -> pair(DECIMAL, Expression::multiply), left.multiply(right), left, right);
        check("greater", () -> pair(DECIMAL, Expression::greaterThan), true, left, right);
        check("text", () -> pair(Type.of(String.class), Expression::lessThan), true, "abc", "abd");
        report();
    }

    public static BigInteger larger(final BigInteger left, final BigInteger right) {
        return left.max(right);
    }

    public static BigInteger doubled(final BigInteger value) {
        return value.add(value);
    }

    private static MethodInfo helper(final String name) {
        return Type.of(MethodOperatorTests.class).getMethods(BindingFlags.PublicStatic)
                   .stream()
                   .filter(m -> m.getName().equals(name))
                   .findFirst()
                   .orElseThrow(AssertionError::new);
    }

    private interface Binary {
        Expression apply(ParameterExpression left, ParameterExpression right);
    }

    private static LambdaExpression<?> pair(final Type<?> type, final Binary body) {
        final ParameterExpression a = parameter(type, "a");
        final ParameterExpression b = parameter(type, "b");

        return lambda(body.apply(a, b), a, b);
    }

    private void binary(final ExpressionType operator, final Object expected) {
        check(operator.name(), () -> pair(BIG, (a, b) -> makeBinary(operator, a, b)), expected, LEFT, RIGHT);
    }

    private void unary(final String description, final Function<ParameterExpression, Expression> body,
                       final Object expected) {
        check(description, () -> {
            final ParameterExpression a = parameter(BIG, "a");

            return lambda(body.apply(a), a);
        }, expected, LEFT);
    }

    private void report() {
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private void check(final String description, final Supplier<LambdaExpression<?>> factory,
                       final Object expected, final Object... arguments) {
        try {
            final LambdaExpression<?> lambda = factory.get();
            final Object actual = lambda.compileHandle().invokeWithArguments(arguments);

            assertFalse(lambda.toString().isEmpty());
            assertFalse(lambda.getDebugView().isEmpty());

            if (!expected.equals(actual)) {
                failures.add(description + ": expected " + expected + " but was " + actual);
            }
        }
        catch (final Throwable t) {
            failures.add(description + ": " + t);
        }
    }
}
