package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class ExpressionVisitorTests extends AbstractExpressionTest {
    private static final class IdentityVisitor extends ExpressionVisitor {
    }

    private static final class ReplaceConstantVisitor extends ExpressionVisitor {
        @Override
        protected Expression visitConstant(final ConstantExpression node) {
            if (Integer.valueOf(7).equals(node.getValue())) {
                return constant(11);
            }
            return node;
        }
    }

    @Test
    public void preservesUnchangedTreesAndRewritesOnlyAffectedChildren() throws Throwable {
        final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
        final Expression initialization = assign(value, constant(7));
        final Expression result = add(value, constant(2));
        final BlockExpression original = block(new ParameterExpressionList(value), initialization, result);
        final ExpressionVisitor identity = new IdentityVisitor();
        assertNull(identity.visit((Expression) null));
        assertSame(original, identity.visit(original));
        final BlockExpression rewritten = (BlockExpression) new ReplaceConstantVisitor().visit(original);
        assertNotSame(original, rewritten);
        assertNotSame(initialization, rewritten.getExpression(0));
        assertSame(result, rewritten.getExpression(1));
        assertSame(value, rewritten.getVariables().get(0));
        assertResultEquals(original, 9);
        assertResultEquals(rewritten, 13);
    }

    @Test
    public void rewritesSwitchBranchesWithoutChangingCaseLabels() throws Throwable {
        final SwitchExpression original = makeSwitch(constant(1), constant(0),
            switchCase(constant(7), constant(1)),
            switchCase(constant(5), constant(2)));
        assertSame(original, new IdentityVisitor().visit(original));
        final SwitchExpression rewritten = (SwitchExpression) new ReplaceConstantVisitor().visit(original);
        assertNotSame(original, rewritten);
        assertSame(original.getCases().get(1), rewritten.getCases().get(1));
        assertSame(original.getCases().get(0).getTestValues(), rewritten.getCases().get(0).getTestValues());
        assertResultEquals(original, 7);
        assertResultEquals(rewritten, 11);
    }

    @Test
    public void rewritesInvocationArgumentsAndArrayElements() throws Throwable {
        final ParameterExpression value = parameter(PrimitiveTypes.Integer, "value");
        final LambdaExpression<?> function = lambda(add(value, constant(1)), value);
        final Expression original = invoke(function, constant(7));
        assertSame(original, new IdentityVisitor().visit(original));
        final Expression rewritten = new ReplaceConstantVisitor().visit(original);
        assertResultEquals(original, 8);
        assertResultEquals(rewritten, 12);

        final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(1), constant(7), constant(3));
        assertSame(array, new IdentityVisitor().visit(array));
        final Expression rewrittenArray = new ReplaceConstantVisitor().visit(array);
        assertArrayEquals(new int[]{1, 7, 3}, (int[]) lambda(array).compileHandle().invoke());
        assertArrayEquals(new int[]{1, 11, 3}, (int[]) lambda(rewrittenArray).compileHandle().invoke());
    }

    @Test
    public void rewritesLoopBodiesAndPreservesRuntimeVariables() throws Throwable {
        final ParameterExpression index = variable(PrimitiveTypes.Integer, "index");
        final ParameterExpression total = variable(PrimitiveTypes.Integer, "total");
        final Expression loop = makeFor(index, constant(0), lessThan(index, constant(3)),
            preIncrementAssign(index), addAssign(total, constant(7)));
        final BlockExpression original = block(new ParameterExpressionList(total),
            assign(total, constant(0)), loop, total);
        assertSame(original, new IdentityVisitor().visit(original));
        assertResultEquals(original, 21);
        assertResultEquals(new ReplaceConstantVisitor().visit(original), 33);
        final Expression variables = runtimeVariables(total);
        assertSame(variables, new IdentityVisitor().visit(variables));
        assertSame(variables, new ReplaceConstantVisitor().visit(variables));
    }
}
