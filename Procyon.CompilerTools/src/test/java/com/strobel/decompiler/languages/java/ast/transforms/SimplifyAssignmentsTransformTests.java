package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class SimplifyAssignmentsTransformTests {
    @Test
    public void testNegatedBooleanConditional() {
        final IdentifierExpression condition = new IdentifierExpression("condition");
        final ReturnStatement statement = new ReturnStatement(
            new ConditionalExpression(condition, new PrimitiveExpression(false), new PrimitiveExpression(true))
        );

        new SimplifyAssignmentsTransform(new DecompilerContext()).run(statement);

        assertTrue("The conditional should be replaced by logical negation.",
                   statement.getExpression() instanceof UnaryOperatorExpression);
        final UnaryOperatorExpression negation = (UnaryOperatorExpression) statement.getExpression();
        assertSame(UnaryOperatorType.NOT, negation.getOperator());
        assertSame(condition, negation.getExpression());
    }

    @Test
    public void testIdentityBooleanConditional() {
        final IdentifierExpression condition = new IdentifierExpression("condition");
        final ReturnStatement statement = new ReturnStatement(
            new ConditionalExpression(condition, new PrimitiveExpression(true), new PrimitiveExpression(false))
        );

        new SimplifyAssignmentsTransform(new DecompilerContext()).run(statement);

        assertSame(condition, statement.getExpression());
    }

    @Test
    public void testConditionalWithIdenticalBooleanAlternatives() {
        final ConditionalExpression conditional = new ConditionalExpression(
            new IdentifierExpression("condition"),
            new PrimitiveExpression(false),
            new PrimitiveExpression(false)
        );
        final ReturnStatement statement = new ReturnStatement(conditional);

        new SimplifyAssignmentsTransform(new DecompilerContext()).run(statement);

        assertSame(conditional, statement.getExpression());
    }

    @Test
    public void preservesDiscardedShortCircuitExpressions() {
        for (final BinaryOperatorType operator :
            new BinaryOperatorType[] {
                BinaryOperatorType.LOGICAL_AND,
                BinaryOperatorType.LOGICAL_OR }) {
            final BinaryOperatorExpression expression =
                new BinaryOperatorExpression(new IdentifierExpression("flag"), operator, new IdentifierExpression("other"));
            final BlockStatement body =
                new BlockStatement(new ExpressionStatement(expression));
            new SimplifyAssignmentsTransform(new DecompilerContext()).run(body);
            final IfElseStatement replacement =
                (IfElseStatement) body.getStatements().firstOrNullObject();
            assertSame(expression, replacement.getCondition());
        }
    }
}
