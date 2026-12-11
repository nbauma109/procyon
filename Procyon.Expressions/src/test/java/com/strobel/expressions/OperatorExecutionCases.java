package com.strobel.expressions;

import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import java.lang.invoke.MethodHandle;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class OperatorExecutionCases {
    private OperatorExecutionCases() {}

    public static class CharAndBoxedBooleanOperatorTests {
        @Test
        public void boxedBooleansCombineLikeUnboxedOnes() throws Throwable {
            final ParameterExpression left = parameter(Types.Boolean, "left");
            final ParameterExpression right = parameter(Types.Boolean, "right");
            final MethodHandle both = lambda(and(left, right), left, right).compileHandle();
            final MethodHandle either = lambda(or(left, right), left, right).compileHandle();

            for (final Boolean a : new Boolean[] { false, true }) {
                for (final Boolean b : new Boolean[] { false, true }) {
                    assertEquals(a && b, both.invokeWithArguments(a, b));
                    assertEquals(a || b, either.invokeWithArguments(a, b));
                }
            }
        }

        @Test
        public void appliesArithmeticAndBitOperatorsToCharacters() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Character, "left");
            final ParameterExpression right = parameter(PrimitiveTypes.Character, "right");
            final char a = 'z';
            final char b = 7;
            final BinaryExpression[] operations = {
                add(left, right), subtract(left, right), multiply(left, right), divide(left, right),
                modulo(left, right), and(left, right), or(left, right), exclusiveOr(left, right)
            };
            final int[] expected = { a + b, a - b, a * b, a / b, a % b, a & b, a | b, a ^ b };

            for (int i = 0; i < operations.length; i++) {
                final Object result = lambda(operations[i], left, right).compileHandle().invokeWithArguments(a, b);
                final int actual = result instanceof Character ? (Character) result : ((Number) result).intValue();

                assertEquals(operations[i].getNodeType().name(), expected[i], actual);
            }
        }
    }

    /** Boolean operators have to take any mix of primitive and boxed operands. */
    public static class BoxedLogicTests {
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

    public static class BooleanAndStackExecutionTests extends AbstractExpressionTest {
        @Test
        public void executesPrimitiveBooleanBitwiseOperators() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Boolean, "left");
            final ParameterExpression right = parameter(PrimitiveTypes.Boolean, "right");
            final MethodHandle conjunction = lambda(and(left, right), left, right).compileHandle();
            final MethodHandle disjunction = lambda(or(left, right), left, right).compileHandle();
            final MethodHandle exclusive = lambda(exclusiveOr(left, right), left, right).compileHandle();
            for (final boolean first : new boolean[]{false, true}) {
                for (final boolean second : new boolean[]{false, true}) {
                    assertEquals(first && second, (boolean) conjunction.invokeExact(first, second));
                    assertEquals(first || second, (boolean) disjunction.invokeExact(first, second));
                    assertEquals(first ^ second, (boolean) exclusive.invokeExact(first, second));
                }
            }
        }

        @Test
        public void evaluatesBothOperandsOfBitwiseBooleanExpressions() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Boolean, "left");
            final ParameterExpression values = parameter(PrimitiveTypes.Integer.makeArrayType(), "values");
            final Expression increment = preIncrementAssign(arrayIndex(values, constant(0)));
            final Expression right = greaterThan(increment, constant(0));
            final MethodHandle conjunction = lambda(and(left, right), left, values).compileHandle();
            final MethodHandle disjunction = lambda(or(left, right), left, values).compileHandle();

            final int[] counts = {0};
            assertFalse((boolean) conjunction.invokeExact(false, counts));
            assertEquals(1, counts[0]);
            assertTrue((boolean) disjunction.invokeExact(true, counts));
            assertEquals(2, counts[0]);
        }

        @Test
        public void unboxesBooleanShortCircuitOperands() throws Throwable {
            final ParameterExpression left = parameter(Types.Boolean, "left");
            final ParameterExpression right = parameter(Types.Boolean, "right");
            final MethodHandle conjunction = lambda(andAlso(left, right), left, right).compileHandle();
            final MethodHandle disjunction = lambda(orElse(left, right), left, right).compileHandle();

            for (final Boolean first : new Boolean[]{false, true}) {
                for (final Boolean second : new Boolean[]{false, true}) {
                    assertEquals(first && second, conjunction.invokeWithArguments(first, second));
                    assertEquals(first || second, disjunction.invokeWithArguments(first, second));
                }
            }
            assertEquals(Boolean.FALSE, conjunction.invokeWithArguments(Boolean.FALSE, null));
            assertEquals(Boolean.TRUE, disjunction.invokeWithArguments(Boolean.TRUE, null));
        }

        @Test
        public void shortCircuitsMixedBooleanOperandsInBothOrders() throws Throwable {
            final ParameterExpression primitive = parameter(PrimitiveTypes.Boolean, "primitive");
            final ParameterExpression boxed = parameter(Types.Boolean, "boxed");
            final MethodHandle primitiveAnd = lambda(andAlso(primitive, boxed), primitive, boxed).compileHandle();
            final MethodHandle primitiveOr = lambda(orElse(primitive, boxed), primitive, boxed).compileHandle();
            final MethodHandle boxedAnd = lambda(andAlso(boxed, primitive), boxed, primitive).compileHandle();
            final MethodHandle boxedOr = lambda(orElse(boxed, primitive), boxed, primitive).compileHandle();

            assertFalse((boolean) primitiveAnd.invokeExact(false, (Boolean) null));
            assertTrue((boolean) primitiveOr.invokeExact(true, (Boolean) null));
            assertTrue((boolean) primitiveAnd.invokeExact(true, Boolean.TRUE));
            assertFalse((boolean) primitiveOr.invokeExact(false, Boolean.FALSE));
            assertEquals(Boolean.FALSE, (Boolean) boxedAnd.invokeExact(Boolean.FALSE, true));
            assertEquals(Boolean.TRUE, (Boolean) boxedOr.invokeExact(Boolean.TRUE, false));
            assertEquals(Boolean.TRUE, (Boolean) boxedAnd.invokeExact(Boolean.TRUE, true));
            assertEquals(Boolean.FALSE, (Boolean) boxedOr.invokeExact(Boolean.FALSE, false));
        }

        @Test
        public void executesBoxedIntegerArithmeticAndRelations() throws Throwable {
            final ParameterExpression left = parameter(Types.Integer, "left");
            final ParameterExpression right = parameter(PrimitiveTypes.Integer, "right");
            final MethodHandle sum = lambda(add(left, right), left, right).compileHandle();
            final MethodHandle difference = lambda(subtract(right, left), left, right).compileHandle();
            final MethodHandle comparison = lambda(lessThan(left, right), left, right).compileHandle();
            assertEquals(10, (int) sum.invokeExact(Integer.valueOf(7), 3));
            assertEquals(-4, (int) difference.invokeExact(Integer.valueOf(7), 3));
            assertFalse((boolean) comparison.invokeExact(Integer.valueOf(7), 3));
            assertTrue((boolean) comparison.invokeExact(Integer.valueOf(3), 7));
        }

        @Test
        public void preservesAnEarlierOperandAcrossTryCatch() throws Throwable {
            final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
            final Expression guarded = tryCatch(divide(constant(12), divisor),
                makeCatch(Type.of(ArithmeticException.class), constant(-1)));
            final MethodHandle handle = lambda(add(constant(100), guarded), divisor).compileHandle();
            assertEquals(104, (int) handle.invokeExact(3));
            assertEquals(99, (int) handle.invokeExact(0));
            assertEquals(94, (int) handle.invokeExact(-2));
        }

        @Test
        public void preservesSideEffectsOfSpilledOperandsInOrder() throws Throwable {
            final ParameterExpression values = parameter(PrimitiveTypes.Integer.makeArrayType(), "values");
            final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
            final Expression first = preIncrementAssign(arrayIndex(values, constant(0)));
            final Expression guarded = tryCatch(
                divide(preIncrementAssign(arrayIndex(values, constant(0))), divisor),
                makeCatch(Type.of(ArithmeticException.class), constant(-1)));
            final MethodHandle handle = lambda(add(first, guarded), values, divisor).compileHandle();

            final int[] successful = {0};
            // 1 + 2 / 3: with the operands evaluated the other way round it would be 2 + 1 / 3.
            assertEquals(1, (int) handle.invokeExact(successful, 3));
            assertEquals(2, successful[0]);

            final int[] exceptional = {0};
            assertEquals(0, (int) handle.invokeExact(exceptional, 0));
            assertEquals(2, exceptional[0]);
        }

        @Test
        public void preservesSpilledArrayInitializers() throws Throwable {
            final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
            final Expression guarded = tryCatch(divide(constant(12), divisor),
                makeCatch(Type.of(ArithmeticException.class), constant(-1)));
            final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(100), guarded, constant(200));
            final MethodHandle handle = lambda(array, divisor).compileHandle();
            assertArrayEquals(new int[]{100, 4, 200}, (int[]) handle.invokeExact(3));
            assertArrayEquals(new int[]{100, -1, 200}, (int[]) handle.invokeExact(0));
        }

        @Test
        public void preservesEarlierMethodArgumentsAcrossTryCatch() throws Throwable {
            final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
            final Expression guarded = tryCatch(divide(constant(12), divisor),
                makeCatch(Type.of(ArithmeticException.class), constant(-1)));
            final Expression maximum = call(Type.of(Math.class), "max", constant(2), guarded);
            final MethodHandle handle = lambda(maximum, divisor).compileHandle();
            assertEquals(4, (int) handle.invokeExact(3));
            assertEquals(2, (int) handle.invokeExact(0));
        }
    }

    public static class NumericExecutionTests extends AbstractExpressionTest {
        private static final ExpressionType[] OPERATORS = {
            ExpressionType.Add, ExpressionType.Subtract, ExpressionType.Multiply,
            ExpressionType.Divide, ExpressionType.Modulo
        };

        @Test
        public void executesLongArithmetic() throws Throwable {
            final long left = -31L;
            final long right = 3L;
            assertOperations(PrimitiveTypes.Long, left, right,
                new Object[]{left + right, left - right, left * right, left / right, left % right});
        }

        @Test
        public void executesFloatArithmetic() throws Throwable {
            final float left = -7.5f;
            final float right = 2.0f;
            assertOperations(PrimitiveTypes.Float, left, right,
                new Object[]{left + right, left - right, left * right, left / right, left % right});
        }

        @Test
        public void executesDoubleArithmetic() throws Throwable {
            final double left = -7.5d;
            final double right = 2.0d;
            assertOperations(PrimitiveTypes.Double, left, right,
                new Object[]{left + right, left - right, left * right, left / right, left % right});
        }

        @Test
        public void executesFloatingPointDivisionByZero() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Double, "left");
            final ParameterExpression right = parameter(PrimitiveTypes.Double, "right");
            final MethodHandle handle = lambda(divide(left, right), left, right).compileHandle();
            assertEquals(Double.POSITIVE_INFINITY, (double) handle.invokeExact(1.0d, 0.0d), 0.0d);
            assertEquals(Double.NEGATIVE_INFINITY, (double) handle.invokeExact(-1.0d, 0.0d), 0.0d);
            assertTrue(Double.isNaN((double) handle.invokeExact(0.0d, 0.0d)));
        }

        private static void assertOperations(final Type<?> type, final Object leftValue,
                                             final Object rightValue, final Object[] expected) throws Throwable {
            final ParameterExpression left = parameter(type, "left");
            final ParameterExpression right = parameter(type, "right");
            for (int index = 0; index < OPERATORS.length; index++) {
                final Expression expression = makeBinary(OPERATORS[index], left, right);
                final MethodHandle handle = lambda(expression, left, right).compileHandle();
                assertEquals(OPERATORS[index].name(), expected[index], handle.invokeWithArguments(leftValue, rightValue));
            }
        }
    }

    public static class ShiftAssignmentTests {
        @Test
        public void shiftsIntsAndLongsInPlace() throws Throwable {
            final ParameterExpression integer = parameter(PrimitiveTypes.Integer, "integer");
            final ParameterExpression wide = parameter(PrimitiveTypes.Long, "wide");
            final ParameterExpression count = parameter(PrimitiveTypes.Integer, "count");
            final MethodHandle left = lambda(leftShiftAssign(integer, count), integer, count).compileHandle();
            final MethodHandle right = lambda(rightShiftAssign(wide, count), wide, count).compileHandle();

            assertEquals(-800, left.invokeWithArguments(-100, 3));
            assertEquals(-13L, right.invokeWithArguments(-100L, 3));
        }

        @Test
        public void rejectsValuesNarrowerThanAnIntWhichCannotBeStoredBack() {
            for (final Type<?> narrow : new Type<?>[] { PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Character }) {
                final ParameterExpression value = parameter(narrow, "value");
                final ParameterExpression count = parameter(PrimitiveTypes.Integer, "count");

                assertThrows(narrow.getName(), RuntimeException.class, () -> leftShiftAssign(value, count));
                assertThrows(narrow.getName(), RuntimeException.class, () -> rightShiftAssign(value, count));
                assertThrows(narrow.getName(), RuntimeException.class, () -> unsignedRightShiftAssign(value, count));
            }
        }
    }

    public static class IncrementAssignmentTests {
        @Test
        public void incrementsAndDecrementsALocalInPlace() throws Throwable {
            // A block variable has local storage, which a lambda parameter does not.
            final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
            final MethodHandle up = lambda(
                block(variables(value), assign(value, constant(10)), assign(value, increment(value)), value)).compileHandle();
            final MethodHandle down = lambda(
                block(variables(value), assign(value, constant(10)), assign(value, decrement(value)), value)).compileHandle();

            assertEquals(11, up.invokeWithArguments());
            assertEquals(9, down.invokeWithArguments());
        }

        @Test
        public void storesTheResultOfAnotherOperandNotAnIncrementOfTheVariable() throws Throwable {
            final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
            final MethodHandle decrementOther = lambda(
                block(variables(value), assign(value, constant(10)), assign(value, decrement(constant(5))), value)).compileHandle();
            final MethodHandle incrementOther = lambda(
                block(variables(value), assign(value, constant(10)), assign(value, increment(constant(5))), value)).compileHandle();

            assertEquals(4, decrementOther.invokeWithArguments());
            assertEquals(6, incrementOther.invokeWithArguments());
        }
    }

    /** Operators on types without a bytecode instruction call the methods which implement them. */
    public static class MethodOperatorTests {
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
            // Neither operand and not the same with the operands exchanged.
            final MethodInfo combine = helper("combine");
            final BigInteger expected = LEFT.multiply(BigInteger.valueOf(3)).add(RIGHT);

            check("add", () -> pair(BIG, (a, b) -> add(a, b, combine)), expected, LEFT, RIGHT);
            check("subtract", () -> pair(BIG, (a, b) -> subtract(a, b, combine)), expected, LEFT, RIGHT);
            check("multiply", () -> pair(BIG, (a, b) -> multiply(a, b, combine)), expected, LEFT, RIGHT);
            check("divide", () -> pair(BIG, (a, b) -> divide(a, b, combine)), expected, LEFT, RIGHT);
            check("modulo", () -> pair(BIG, (a, b) -> modulo(a, b, combine)), expected, LEFT, RIGHT);
            check("and", () -> pair(BIG, (a, b) -> and(a, b, combine)), expected, LEFT, RIGHT);
            check("or", () -> pair(BIG, (a, b) -> or(a, b, combine)), expected, LEFT, RIGHT);
            check("exclusive or", () -> pair(BIG, (a, b) -> exclusiveOr(a, b, combine)), expected, LEFT, RIGHT);
            check("left shift", () -> pair(BIG, (a, b) -> leftShift(a, b, combine)), expected, LEFT, RIGHT);
            check("right shift", () -> pair(BIG, (a, b) -> rightShift(a, b, combine)), expected, LEFT, RIGHT);
            check("unsigned shift", () -> pair(BIG, (a, b) -> unsignedRightShift(a, b, combine)), expected, LEFT, RIGHT);
            report();
        }

        @Test
        public void compoundAssignmentsCallAnExplicitMethodAndStoreTheResult() {
            final MethodInfo combine = helper("combine");
            final BigInteger expected = LEFT.multiply(BigInteger.valueOf(3)).add(RIGHT);

            check("add assign", () -> pair(BIG, (a, b) -> addAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("subtract assign", () -> pair(BIG, (a, b) -> subtractAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("multiply assign", () -> pair(BIG, (a, b) -> multiplyAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("divide assign", () -> pair(BIG, (a, b) -> divideAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("modulo assign", () -> pair(BIG, (a, b) -> moduloAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("and assign", () -> pair(BIG, (a, b) -> andAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("or assign", () -> pair(BIG, (a, b) -> orAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("xor assign", () -> pair(BIG, (a, b) -> exclusiveOrAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("left shift assign", () -> pair(BIG, (a, b) -> leftShiftAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("right shift assign", () -> pair(BIG, (a, b) -> rightShiftAssign(a, b, combine)), expected, LEFT, RIGHT);
            check("unsigned assign", () -> pair(BIG, (a, b) -> unsignedRightShiftAssign(a, b, combine)), expected, LEFT, RIGHT);

            // Each of them also stores its result in the left operand.
            check("addAssign stores", () -> pair(BIG, (a, b) -> block(addAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("subtractAssign stores", () -> pair(BIG, (a, b) -> block(subtractAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("multiplyAssign stores", () -> pair(BIG, (a, b) -> block(multiplyAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("divideAssign stores", () -> pair(BIG, (a, b) -> block(divideAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("moduloAssign stores", () -> pair(BIG, (a, b) -> block(moduloAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("andAssign stores", () -> pair(BIG, (a, b) -> block(andAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("orAssign stores", () -> pair(BIG, (a, b) -> block(orAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("exclusiveOrAssign stores", () -> pair(BIG, (a, b) -> block(exclusiveOrAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("leftShiftAssign stores", () -> pair(BIG, (a, b) -> block(leftShiftAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("rightShiftAssign stores", () -> pair(BIG, (a, b) -> block(rightShiftAssign(a, b, combine), a)), expected, LEFT, RIGHT);
            check("unsignedRightShiftAssign stores", () -> pair(BIG, (a, b) -> block(unsignedRightShiftAssign(a, b, combine), a)), expected, LEFT, RIGHT);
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
            unary("post-increment stores", a -> block(postIncrementAssign(a, negation), a), expected);
            unary("post-decrement stores", a -> block(postDecrementAssign(a, negation), a), expected);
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

        public static BigInteger combine(final BigInteger left, final BigInteger right) {
            return left.multiply(BigInteger.valueOf(3)).add(right);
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
}
