package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandle;
import java.math.BigDecimal;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class DebugViewTests extends AbstractExpressionTest {
    @Test
    public void rendersTypedConstantsAndEscapedLiterals() {
        assertEquals("null", constant(null, Types.String).getDebugView());
        assertEquals("true", constant(true).getDebugView());
        assertEquals("17", constant(17).getDebugView());
        assertEquals("7b", constant((byte) 7).getDebugView());
        assertEquals("8s", constant((short) 8).getDebugView());
        assertEquals("9L", constant(9L).getDebugView());
        assertEquals("1.5f", constant(1.5f).getDebugView());
        assertEquals("2.5d", constant(2.5d).getDebugView());
        assertEquals("3.25m", constant(new BigDecimal("3.25")).getDebugView());
        assertEquals("'a'", constant('a').getDebugView());
        assertEquals("\"line\\nend\"", constant("line\nend").getDebugView());
        assertEquals("java.lang.String.class", constant(String.class).getDebugView());
    }

    @Test
    public void rendersPrimitiveAndReferenceArrayConstants() {
        assertContains(constant(new boolean[]{true, false}).getDebugView(), "[true, false]");
        assertContains(constant(new byte[]{1, 2}).getDebugView(), "[1, 2]");
        assertContains(constant(new short[]{3, 4}).getDebugView(), "[3, 4]");
        assertContains(constant(new int[]{7, 8, 9}).getDebugView(), "[7, 8, 9]");
        assertContains(constant(new long[]{5L, 6L}).getDebugView(), "[5, 6]");
        assertContains(constant(new char[]{'a', 'b'}).getDebugView(), "[a, b]");
        assertContains(constant(new float[]{1.5f, 2.5f}).getDebugView(), "[1.5, 2.5]");
        assertContains(constant(new double[]{3.5d, 4.5d}).getDebugView(), "[3.5, 4.5]");
        assertContains(constant(new String[]{"first", "second"}).getDebugView(), "[first, second]");
    }

    @Test
    public void rendersOperatorsWithPrecedenceAndNamedParameters() throws Throwable {
        final ParameterExpression left = parameter(PrimitiveTypes.Integer, "left value");
        final ParameterExpression right = parameter(PrimitiveTypes.Integer, "right");
        final Expression expression = multiply(add(left, constant(2)), subtract(right, constant(1)));
        assertEquals("($'left value' + 2) * ($right - 1)", expression.getDebugView());
        final MethodHandle handle = lambda(expression, left, right).compileHandle();
        assertEquals(20, (int) handle.invokeExact(3, 5));
        assertEquals(-12, (int) handle.invokeExact(-5, 5));
        final ParameterExpression flag = parameter(PrimitiveTypes.Boolean, "flag");
        assertContains(andAlso(flag, greaterThan(left, right)).getDebugView(), "&&", ">");
        assertContains(orElse(flag, lessThanOrEqual(left, right)).getDebugView(), "||", "<=");
        assertContains(notEqual(left, right).getDebugView(), "!=");
        assertContains(greaterThanOrEqual(left, right).getDebugView(), ">=");
    }

    @Test
    public void rendersAndExecutesSwitchCases() throws Throwable {
        final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
        final Expression expression = makeSwitch(number, constant("other"),
            switchCase(constant("small"), constant(1), constant(2)),
            switchCase(constant("large"), constant(100)));
        final String view = expression.getDebugView();
        assertContains(view, ".Switch", "$number", ".Case (1):", ".Case (2):",
            ".Case (100):", ".Default:", "\"small\"", "\"large\"", "\"other\"");
        final MethodHandle handle = lambda(expression, number).compileHandle();
        assertEquals("small", (String) handle.invokeExact(1));
        assertEquals("small", (String) handle.invokeExact(2));
        assertEquals("large", (String) handle.invokeExact(100));
        assertEquals("other", (String) handle.invokeExact(0));
    }

    @Test
    public void rendersAndExecutesForAndForEachLoops() throws Throwable {
        final ParameterExpression index = variable(PrimitiveTypes.Integer, "index");
        final ParameterExpression total = variable(PrimitiveTypes.Integer, "total");
        final Expression forLoop = makeFor(index, constant(1), lessThanOrEqual(index, constant(4)),
            preIncrementAssign(index), addAssign(total, index));
        assertContains(forLoop.getDebugView(), ".For", "$index = 1", "$index <= 4", "++", "$total +=");
        assertResultEquals(block(new ParameterExpressionList(total),
            assign(total, constant(0)), forLoop, total), 10);

        final ParameterExpression item = variable(PrimitiveTypes.Integer, "item");
        final Expression forEachLoop = forEach(item, constant(new int[]{2, 3, 5}), addAssign(total, item));
        assertContains(forEachLoop.getDebugView(), ".ForEach", "$item in", "$total +=");
        assertResultEquals(block(new ParameterExpressionList(total),
            assign(total, constant(0)), forEachLoop, total), 10);
    }

    @Test
    public void rendersAndExecutesTryCatchFinally() throws Throwable {
        final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
        final ParameterExpression exception = variable(Type.of(ArithmeticException.class), "failure");
        final Expression expression = tryCatchFinally(divide(constant(12), divisor), empty(),
            makeCatch(exception, constant(-1)));
        assertContains(expression.getDebugView(), ".Try", "/", ".Catch", "ArithmeticException", "$failure", ".Finally");
        final MethodHandle handle = lambda(expression, divisor).compileHandle();
        assertEquals(4, (int) handle.invokeExact(3));
        assertEquals(-1, (int) handle.invokeExact(0));
    }

    @Test
    public void rendersAndExecutesConcatenationAndArrays() throws Throwable {
        final Expression concatenation = concat(constant("answer="), constant(42), constant("!"));
        assertContains(concatenation.getDebugView(), "\"answer=\"", "+", "42", "\"!\"");
        assertResultEquals(concatenation, "answer=42!");
        final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(3), constant(5), constant(8));
        assertContains(array.getDebugView(), ".NewArray", "3", "5", "8");
        assertArrayEquals(new int[]{3, 5, 8}, (int[]) lambda(array).compileHandle().invoke());
        final Expression index = arrayIndex(array, constant(1));
        assertContains(index.getDebugView(), "[1]");
        assertResultEquals(index, 5);
    }

    private static void assertContains(final String view, final String... fragments) {
        for (final String fragment : fragments) {
            assertTrue("Missing " + fragment + " in " + view, view.contains(fragment));
        }
    }
}
