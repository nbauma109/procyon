package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.ConditionalExpression;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import com.strobel.decompiler.languages.java.ast.ReturnStatement;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorExpression;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorType;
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
}
