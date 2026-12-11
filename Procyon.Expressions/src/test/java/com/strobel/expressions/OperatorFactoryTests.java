package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.function.BiFunction;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class OperatorFactoryTests extends AbstractExpressionTest {
    private static void assertRejected(
        final Class<? extends Throwable> type,
        final BiFunction<Expression, Expression, ? extends Expression> factory,
        final Expression left,
        final Expression right) {

        assertThrows(type, () -> factory.apply(left, right));
    }

    @Test
    public void arithmeticFactoriesComputeResultsOfTheOperandType() throws Throwable {
        assertResultEquals(add(constant(7), constant(2)), 9);
        assertResultEquals(subtract(constant(7), constant(2)), 5);
        assertResultEquals(multiply(constant(7), constant(2)), 14);
        assertResultEquals(divide(constant(7), constant(2)), 3);
        assertResultEquals(modulo(constant(7), constant(2)), 1);

        assertResultEquals(add(constant(7L), constant(2L)), 9L);
        assertResultEquals(subtract(constant(7L), constant(2L)), 5L);
        assertResultEquals(multiply(constant(7L), constant(2L)), 14L);
        assertResultEquals(divide(constant(7L), constant(2L)), 3L);
        assertResultEquals(modulo(constant(7L), constant(2L)), 1L);

        assertResultEquals(add(constant(7f), constant(2f)), 9f);
        assertResultEquals(subtract(constant(7f), constant(2f)), 5f);
        assertResultEquals(multiply(constant(7f), constant(2f)), 14f);
        assertResultEquals(divide(constant(7f), constant(2f)), 3.5f);
        assertResultEquals(modulo(constant(7f), constant(2f)), 1f);

        assertResultEquals(add(constant(7d), constant(2d)), 9d);
        assertResultEquals(subtract(constant(7d), constant(2d)), 5d);
        assertResultEquals(multiply(constant(7d), constant(2d)), 14d);
        assertResultEquals(divide(constant(7d), constant(2d)), 3.5d);
        assertResultEquals(modulo(constant(7d), constant(2d)), 1d);
    }

    @Test
    public void arithmeticFactoriesReportTheOperatorAndOperandTypes() {
        final BinaryExpression sum = add(constant(1), constant(2));

        assertEquals(ExpressionType.Add, sum.getNodeType());
        assertEquals(PrimitiveTypes.Integer, sum.getType());
        assertEquals(ExpressionType.Subtract, subtract(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.Multiply, multiply(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.Divide, divide(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.Modulo, modulo(constant(1), constant(2)).getNodeType());
        assertSame(sum.getLeft().getType(), sum.getRight().getType());
        assertNull(sum.getMethod());
        assertNull(sum.getConversion());
    }

    @Test
    public void arithmeticFactoriesRejectOperandsWhichAreNotNumbers() {
        final Expression truth = constant(true);
        final Expression text = constant("text");
        final Expression number = constant(1);

        assertRejected(IllegalStateException.class, Expression::add, truth, truth);
        assertRejected(IllegalStateException.class, Expression::subtract, truth, truth);
        assertRejected(IllegalStateException.class, Expression::multiply, truth, truth);
        assertRejected(IllegalStateException.class, Expression::divide, truth, truth);
        assertRejected(IllegalStateException.class, Expression::modulo, truth, truth);
        assertRejected(IllegalStateException.class, Expression::subtract, text, number);
        assertRejected(IllegalStateException.class, Expression::multiply, number, text);
        assertRejected(IllegalStateException.class, Expression::divide, text, text);
        assertRejected(IllegalStateException.class, Expression::modulo, text, text);
    }

    @Test
    public void arithmeticFactoriesRequireReadableOperands() {
        final Expression number = constant(1);

        assertRejected(IllegalArgumentException.class, Expression::add, null, number);
        assertRejected(IllegalArgumentException.class, Expression::subtract, number, null);
        assertRejected(IllegalArgumentException.class, Expression::multiply, null, number);
        assertRejected(IllegalArgumentException.class, Expression::multiply, number, null);
    }

    @Test
    public void bitwiseFactoriesCombineIntegersAndBooleans() throws Throwable {
        assertResultEquals(and(constant(12), constant(10)), 8);
        assertResultEquals(or(constant(12), constant(10)), 14);
        assertResultEquals(exclusiveOr(constant(12), constant(10)), 6);

        assertResultEquals(and(constant(12L), constant(10L)), 8L);
        assertResultEquals(or(constant(12L), constant(10L)), 14L);
        assertResultEquals(exclusiveOr(constant(12L), constant(10L)), 6L);

        assertResultTrue(and(constant(true), constant(true)));
        assertResultFalse(and(constant(true), constant(false)));
        assertResultTrue(or(constant(false), constant(true)));
        assertResultFalse(or(constant(false), constant(false)));
        assertResultTrue(exclusiveOr(constant(true), constant(false)));
        assertResultFalse(exclusiveOr(constant(true), constant(true)));
    }

    @Test
    public void bitwiseFactoriesRejectFloatingPointAndTextOperands() {
        assertRejected(IllegalStateException.class, Expression::and, constant(1.5), constant(2.5));
        assertRejected(IllegalStateException.class, Expression::or, constant(1.5f), constant(2.5f));
        assertRejected(IllegalStateException.class, Expression::exclusiveOr, constant("a"), constant("b"));
        assertRejected(IllegalStateException.class, Expression::and, constant(1), constant(true));
    }

    @Test
    public void shiftFactoriesKeepTheTypeOfTheShiftedOperand() throws Throwable {
        assertEquals(PrimitiveTypes.Integer, leftShift(constant(1), constant(2)).getType());
        assertEquals(PrimitiveTypes.Long, leftShift(constant(1L), constant(2)).getType());
        assertEquals(ExpressionType.LeftShift, leftShift(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.RightShift, rightShift(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.UnsignedRightShift, unsignedRightShift(constant(1), constant(2)).getNodeType());

        assertResultEquals(leftShift(constant(3), constant(4)), 48);
        assertResultEquals(rightShift(constant(-48), constant(4)), -3);
        assertResultEquals(unsignedRightShift(constant(-1), constant(28)), 15);
        assertResultEquals(leftShift(constant(3L), constant(4)), 48L);
        assertResultEquals(rightShift(constant(-48L), constant(4)), -3L);
        assertResultEquals(unsignedRightShift(constant(-1L), constant(60)), 15L);
    }

    @Test
    public void shiftFactoriesRejectNonIntegralOperands() {
        assertRejected(IllegalStateException.class, Expression::leftShift, constant(1.5), constant(2));
        assertRejected(IllegalStateException.class, Expression::rightShift, constant(true), constant(2));
        assertRejected(IllegalStateException.class, Expression::unsignedRightShift, constant("text"), constant(2));
        assertRejected(IllegalStateException.class, Expression::leftShift, constant(1), constant(2.5));
    }

    @Test
    public void shiftsHaveTheTypeOfTheirLeftOperandWhateverTheCount() throws Throwable {
        final Expression boxed = constant(-1, Types.Integer);
        final Expression longCount = constant(1L);
        final Expression boxedCount = constant(1L, Types.Long);
        final ParameterExpression integer = variable(PrimitiveTypes.Integer, "integer");

        assertEquals(PrimitiveTypes.Integer, leftShift(constant(-1), longCount).getType());
        assertEquals(PrimitiveTypes.Integer, rightShift(constant(-1), longCount).getType());
        assertEquals(PrimitiveTypes.Integer, unsignedRightShift(constant(-1), longCount).getType());
        assertEquals(PrimitiveTypes.Integer, unsignedRightShift(boxed, boxedCount).getType());
        assertEquals(PrimitiveTypes.Long, unsignedRightShift(constant(-1L), constant(1)).getType());

        assertResultEquals(unsignedRightShift(constant(-1), longCount), Integer.MAX_VALUE);
        assertResultEquals(unsignedRightShift(boxed, boxedCount), Integer.MAX_VALUE);
        assertResultEquals(leftShift(constant(1), constant(33L)), 2);
        assertResultEquals(rightShift(constant(-8), longCount), -4);
        assertResultEquals(
            block(variables(integer), assign(integer, constant(3)), leftShiftAssign(integer, constant(2L))),
            12
        );
    }

    @Test
    public void shiftAssignmentsKeepTheTypeOfTheShiftedVariable() throws Throwable {
        final ParameterExpression integer = variable(PrimitiveTypes.Integer, "integer");
        final ParameterExpression wide = variable(PrimitiveTypes.Long, "wide");

        assertEquals(PrimitiveTypes.Long, leftShiftAssign(wide, constant(4)).getType());
        assertEquals(PrimitiveTypes.Integer, leftShiftAssign(integer, constant((short) 4)).getType());
        assertResultEquals(block(variables(integer), assign(integer, constant(3)), leftShiftAssign(integer, constant((short) 4))), 48);
        assertResultEquals(block(variables(wide), assign(wide, constant(3L)), rightShiftAssign(wide, constant(1))), 1L);
        // A count wider than the variable does not widen the result.
        assertEquals(PrimitiveTypes.Integer, leftShiftAssign(integer, constant(4L)).getType());
        assertEquals(PrimitiveTypes.Integer, rightShiftAssign(integer, constant(4L)).getType());
        assertEquals(PrimitiveTypes.Integer, unsignedRightShiftAssign(integer, constant(4L)).getType());
        assertRejected(IllegalStateException.class, Expression::leftShiftAssign, variable(PrimitiveTypes.Short, "short"), constant(4));
    }

    @Test
    public void shiftAssignmentsAcceptBoxedOperands() throws Throwable {
        final ParameterExpression boxed = variable(Types.Long, "boxed");
        final Expression three = assign(boxed, convert(constant(3L), Types.Long));

        assertResultEquals(block(variables(boxed), three, leftShiftAssign(boxed, constant(2L))), 12L);
        assertResultEquals(block(variables(boxed), three, rightShiftAssign(boxed, constant(1L))), 1L);
        assertResultEquals(block(variables(boxed), three, unsignedRightShiftAssign(boxed, constant(1L))), 1L);
        assertRejected(
            IllegalStateException.class,
            Expression::leftShiftAssign,
            variable(Types.Short, "narrow"),
            constant(2L)
        );
    }

    @Test
    public void shortCircuitFactoriesEvaluateOperandsLazily() throws Throwable {
        final ParameterExpression flag = variable(PrimitiveTypes.Boolean, "flag");
        final Expression sideEffect = block(assign(flag, constant(true)), constant(true));

        assertResultFalse(block(variables(flag), assign(flag, constant(false)), andAlso(constant(false), sideEffect)));
        assertResultFalse(block(variables(flag), assign(flag, constant(false)), andAlso(constant(false), sideEffect), flag));
        assertResultTrue(block(variables(flag), assign(flag, constant(false)), orElse(constant(true), sideEffect)));
        assertResultFalse(block(variables(flag), assign(flag, constant(false)), orElse(constant(true), sideEffect), flag));
        assertResultTrue(block(variables(flag), assign(flag, constant(false)), andAlso(constant(true), sideEffect), flag));
        assertResultTrue(block(variables(flag), assign(flag, constant(false)), orElse(constant(false), sideEffect), flag));
    }

    @Test
    public void shortCircuitFactoriesAcceptAnyNumberOfOperands() throws Throwable {
        assertResultTrue(andAlso(constant(true), constant(true), constant(true)));
        assertResultFalse(andAlso(constant(true), constant(false), constant(true)));
        assertResultTrue(orElse(constant(false), constant(false), constant(true)));
        assertResultFalse(orElse(constant(false), constant(false), constant(false)));
        final Expression truth = constant(true);
        final Expression falsehood = constant(false);

        assertThrows(IllegalArgumentException.class, () -> andAlso(truth));
        assertThrows(IllegalArgumentException.class, () -> orElse(falsehood));
        assertEquals(ExpressionType.AndAlso, andAlso(constant(true), constant(true)).getNodeType());
        assertEquals(ExpressionType.OrElse, orElse(constant(true), constant(true)).getNodeType());
        assertEquals(PrimitiveTypes.Boolean, andAlso(constant(true), constant(true)).getType());
    }

    @Test
    public void shortCircuitFactoriesRejectOperandsWhichAreNotBoolean() {
        assertRejected(IllegalStateException.class, Expression::andAlso, constant(1), constant(2));
        assertRejected(IllegalStateException.class, Expression::orElse, constant(1), constant(2));
        assertRejected(IllegalStateException.class, Expression::andAlso, constant(true), constant(2));
        assertRejected(IllegalStateException.class, Expression::orElse, constant("text"), constant(true));
        final Expression truth = constant(true);
        final Expression number = constant(3);

        assertThrows(IllegalStateException.class, () -> andAlso(truth, truth, number));
    }

    @Test
    public void comparisonFactoriesOrderNumbers() throws Throwable {
        assertResultTrue(lessThan(constant(1), constant(2)));
        assertResultFalse(lessThan(constant(2), constant(2)));
        assertResultTrue(lessThanOrEqual(constant(2), constant(2)));
        assertResultFalse(lessThanOrEqual(constant(3), constant(2)));
        assertResultTrue(greaterThan(constant(3L), constant(2L)));
        assertResultFalse(greaterThan(constant(2L), constant(2L)));
        assertResultTrue(greaterThanOrEqual(constant(2.5), constant(2.5)));
        assertResultFalse(greaterThanOrEqual(constant(2.0f), constant(2.5f)));
        assertResultTrue(lessThan(constant('a'), constant('b')));
        assertResultTrue(greaterThan(constant((short) 5), constant((short) 4)));
        assertResultTrue(lessThan(constant((byte) 1), constant((byte) 2)));
    }

    @Test
    public void comparisonFactoriesReportBooleanResults() {
        assertEquals(PrimitiveTypes.Boolean, lessThan(constant(1), constant(2)).getType());
        assertEquals(ExpressionType.LessThan, lessThan(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.LessThanOrEqual, lessThanOrEqual(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.GreaterThan, greaterThan(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.GreaterThanOrEqual, greaterThanOrEqual(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.Equal, equal(constant(1), constant(2)).getNodeType());
        assertEquals(ExpressionType.NotEqual, notEqual(constant(1), constant(2)).getNodeType());
    }

    @Test
    public void equalityFactoriesCompareNumbersBooleansAndReferences() throws Throwable {
        assertResultTrue(equal(constant(2), constant(2)));
        assertResultFalse(equal(constant(2), constant(3)));
        assertResultTrue(notEqual(constant(2), constant(3)));
        assertResultFalse(notEqual(constant(2), constant(2)));
        assertResultTrue(equal(constant(true), constant(true)));
        assertResultTrue(notEqual(constant(true), constant(false)));
        assertResultTrue(equal(constant(2.5), constant(2.5)));
        assertResultTrue(equal(constant(2L), constant(2L)));

        final Object shared = new Object();
        assertResultTrue(referenceEqual(constant(shared), constant(shared)));
        assertResultFalse(referenceEqual(constant(shared), constant(new Object())));
        assertResultTrue(referenceNotEqual(constant(shared), constant(new Object())));
        assertResultFalse(referenceNotEqual(constant(shared), constant(shared)));
        assertResultTrue(referenceEqual(constant(null, Types.Object), constant(null, Types.Object)));
    }

    @Test
    public void referenceEqualityRejectsPrimitiveOperands() {
        assertRejected(IllegalStateException.class, Expression::referenceEqual, constant(1), constant(1));
        assertRejected(IllegalStateException.class, Expression::referenceNotEqual, constant(1), constant("text"));
    }

    @Test
    public void compoundAssignmentsUpdateWideVariables() throws Throwable {
        final ParameterExpression number = variable(PrimitiveTypes.Long, "number");

        assertResultEquals(block(variables(number), assign(number, constant(10L)), addAssign(number, constant(5L))), 15L);
        assertResultEquals(block(variables(number), assign(number, constant(10L)), subtractAssign(number, constant(5L))), 5L);
        assertResultEquals(block(variables(number), assign(number, constant(10L)), multiplyAssign(number, constant(5L))), 50L);
        assertResultEquals(block(variables(number), assign(number, constant(10L)), divideAssign(number, constant(5L))), 2L);
        assertResultEquals(block(variables(number), assign(number, constant(10L)), moduloAssign(number, constant(4L))), 2L);
        assertResultEquals(block(variables(number), assign(number, constant(12L)), andAssign(number, constant(10L))), 8L);
        assertResultEquals(block(variables(number), assign(number, constant(12L)), orAssign(number, constant(10L))), 14L);
        assertResultEquals(block(variables(number), assign(number, constant(12L)), exclusiveOrAssign(number, constant(10L))), 6L);
        assertResultEquals(block(variables(number), assign(number, constant(3L)), leftShiftAssign(number, constant(4))), 48L);
        assertResultEquals(block(variables(number), assign(number, constant(-48L)), rightShiftAssign(number, constant(4))), -3L);
        assertResultEquals(block(variables(number), assign(number, constant(-1L)), unsignedRightShiftAssign(number, constant(60))), 15L);
    }

    @Test
    public void compoundAssignmentsUpdateFloatingPointVariables() throws Throwable {
        final ParameterExpression real = variable(PrimitiveTypes.Double, "real");

        assertResultEquals(block(variables(real), assign(real, constant(10d)), addAssign(real, constant(2.5))), 12.5d);
        assertResultEquals(block(variables(real), assign(real, constant(10d)), subtractAssign(real, constant(2.5))), 7.5d);
        assertResultEquals(block(variables(real), assign(real, constant(10d)), multiplyAssign(real, constant(2.5))), 25d);
        assertResultEquals(block(variables(real), assign(real, constant(10d)), divideAssign(real, constant(4d))), 2.5d);
        assertResultEquals(block(variables(real), assign(real, constant(10d)), moduloAssign(real, constant(4d))), 2d);
    }

    @Test
    public void compoundAssignmentsReportTheirOperator() {
        final ParameterExpression number = variable(PrimitiveTypes.Integer, "number");

        assertEquals(ExpressionType.AddAssign, addAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.SubtractAssign, subtractAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.MultiplyAssign, multiplyAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.DivideAssign, divideAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.ModuloAssign, moduloAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.AndAssign, andAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.OrAssign, orAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.ExclusiveOrAssign, exclusiveOrAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.LeftShiftAssign, leftShiftAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.RightShiftAssign, rightShiftAssign(number, constant(1)).getNodeType());
        assertEquals(ExpressionType.UnsignedRightShiftAssign, unsignedRightShiftAssign(number, constant(1)).getNodeType());
        assertEquals(PrimitiveTypes.Integer, addAssign(number, constant(1)).getType());
    }

    @Test
    public void compoundAssignmentsRejectTargetsWhichCannotBeWritten() {
        final Expression literal = constant(1);

        assertRejected(IllegalStateException.class, Expression::addAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::subtractAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::multiplyAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::divideAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::moduloAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::andAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::orAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::exclusiveOrAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::leftShiftAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::rightShiftAssign, literal, constant(1));
        assertRejected(IllegalStateException.class, Expression::unsignedRightShiftAssign, literal, constant(1));
    }

    @Test
    public void compoundAssignmentsRejectOperandsOfOtherKinds() {
        final ParameterExpression flag = variable(PrimitiveTypes.Boolean, "flag");
        final ParameterExpression number = variable(PrimitiveTypes.Integer, "number");

        assertRejected(IllegalStateException.class, Expression::addAssign, flag, constant(true));
        assertRejected(IllegalStateException.class, Expression::subtractAssign, flag, constant(true));
        assertRejected(IllegalStateException.class, Expression::multiplyAssign, number, constant("text"));
        assertRejected(IllegalStateException.class, Expression::divideAssign, number, constant(true));
        assertRejected(IllegalStateException.class, Expression::andAssign, number, constant(1.5));
        assertRejected(IllegalStateException.class, Expression::leftShiftAssign, number, constant(1.5));
    }

    @Test
    public void makeBinaryDispatchesEveryOperator() throws Throwable {
        final ExpressionType[] arithmetic = {
            ExpressionType.Add, ExpressionType.Subtract, ExpressionType.Multiply,
            ExpressionType.Divide, ExpressionType.Modulo
        };
        final int[] expected = {13, 7, 30, 3, 1};

        for (int index = 0; index < arithmetic.length; index++) {
            final BinaryExpression expression = makeBinary(arithmetic[index], constant(10), constant(3));
            assertEquals(arithmetic[index], expression.getNodeType());
            assertResultEquals(expression, expected[index]);
        }

        final ExpressionType[] comparisons = {
            ExpressionType.LessThan, ExpressionType.LessThanOrEqual, ExpressionType.GreaterThan,
            ExpressionType.GreaterThanOrEqual, ExpressionType.Equal, ExpressionType.NotEqual
        };
        final boolean[] outcomes = {false, false, true, true, false, true};

        for (int index = 0; index < comparisons.length; index++) {
            final BinaryExpression expression = makeBinary(comparisons[index], constant(10), constant(3));
            assertEquals(comparisons[index], expression.getNodeType());
            assertEquals(comparisons[index].name(), outcomes[index], lambda(expression).compileHandle().invoke());
        }

        assertResultTrue(makeBinary(ExpressionType.AndAlso, constant(true), constant(true)));
        assertResultTrue(makeBinary(ExpressionType.OrElse, constant(false), constant(true)));
        assertResultTrue(makeBinary(ExpressionType.ReferenceEqual, constant(null, Types.Object), constant(null, Types.Object)));
        assertResultFalse(makeBinary(ExpressionType.ReferenceNotEqual, constant(null, Types.Object), constant(null, Types.Object)));
    }

    @Test
    public void makeBinaryRejectsOperatorsWhichAreNotBinary() {
        final Expression one = constant(1);
        final Expression two = constant(2);

        assertThrows(IllegalStateException.class, () -> makeBinary(ExpressionType.Constant, one, two));
        assertThrows(IllegalStateException.class, () -> makeBinary(ExpressionType.Negate, one, two));
    }

    @Test
    public void coalesceSelectsTheFirstReferenceWhichIsNotNull() throws Throwable {
        final Expression absent = constant(null, Types.String);

        assertResultEquals(coalesce(absent, constant("fallback")), "fallback");
        assertResultEquals(coalesce(constant("value"), constant("fallback")), "value");
        assertEquals(ExpressionType.Coalesce, coalesce(absent, constant("fallback")).getNodeType());
        assertEquals(Types.String, coalesce(absent, constant("fallback")).getType());
        assertRejected(IllegalStateException.class, Expression::coalesce, constant(1), constant(2));
        assertRejected(IllegalStateException.class, Expression::coalesce, absent, constant(2));
    }

    @Test
    public void arrayIndexReadsElementsOfEveryArrayKind() throws Throwable {
        assertResultEquals(arrayIndex(constant(new int[]{4, 5, 6}), constant(1)), 5);
        assertResultEquals(arrayIndex(constant(new long[]{4L, 5L, 6L}), constant(2)), 6L);
        assertResultEquals(arrayIndex(constant(new double[]{4d, 5.5d}), constant(1)), 5.5d);
        assertResultEquals(arrayIndex(constant(new String[]{"a", "b"}), constant(0)), "a");
        assertEquals(PrimitiveTypes.Integer, arrayIndex(constant(new int[]{1}), constant(0)).getType());
        assertEquals(ExpressionType.ArrayIndex, arrayIndex(constant(new int[]{1}), constant(0)).getNodeType());
    }

    @Test
    public void typeTestsReportRuntimeTypes() throws Throwable {
        final Expression text = constant("text", Types.Object);

        assertResultTrue(instanceOf(text, Types.String));
        assertResultFalse(instanceOf(text, Type.of(Integer.class)));
        assertResultTrue(instanceOf(text, Types.Object));
        assertResultTrue(typeEqual(text, Types.String));
        assertResultFalse(typeEqual(text, Types.Object));
        assertEquals(ExpressionType.InstanceOf, instanceOf(text, Types.String).getNodeType());
        assertEquals(ExpressionType.TypeEqual, typeEqual(text, Types.String).getNodeType());
        assertEquals(Types.String, instanceOf(text, Types.String).getTypeOperand());
        assertEquals(PrimitiveTypes.Boolean, typeEqual(text, Types.String).getType());
    }
}
