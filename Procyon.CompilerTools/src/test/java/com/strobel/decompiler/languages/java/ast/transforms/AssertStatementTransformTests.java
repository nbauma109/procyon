package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AssertStatement;
import com.strobel.decompiler.languages.java.ast.BinaryOperatorExpression;
import com.strobel.decompiler.languages.java.ast.BinaryOperatorType;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.BreakStatement;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.ObjectCreationExpression;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import com.strobel.decompiler.languages.java.ast.ThrowStatement;
import com.strobel.decompiler.languages.java.ast.TypeReferenceExpression;
import com.strobel.decompiler.languages.java.ast.WhileStatement;
import org.junit.Test;

import static com.strobel.core.CollectionUtilities.any;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class AssertStatementTransformTests {
    @Test
    public void transformsWhileWithAssertionsDisabledCheckAndTrailingThrow() {
        final WhileStatement loop = new WhileStatement(
            new BinaryOperatorExpression(
                new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType("Sample"))
                    .member("$assertionsDisabled"),
                BinaryOperatorType.LOGICAL_OR,
                new IdentifierExpression("cond")
            )
        );
        loop.setEmbeddedStatement(
            new BlockStatement(
                new BreakStatement(Expression.MYSTERY_OFFSET, "L_outer")
            )
        );

        final ThrowStatement trailingThrow = new ThrowStatement(
            new ObjectCreationExpression(
                Expression.MYSTERY_OFFSET,
                new SimpleType("AssertionError"),
                new PrimitiveExpression(Expression.MYSTERY_OFFSET, "msg")
            )
        );

        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(loop, trailingThrow));

        new AssertStatementTransform(new DecompilerContext()).run(method);

        assertNull(trailingThrow.getParent());
        assertTrue(loop.getCondition() instanceof PrimitiveExpression);
        assertTrue(any(loop.getEmbeddedStatement().getDescendantsAndSelf(), AssertStatement.class::isInstance));
    }

    @Test
    public void keepsWhileAssertPatternWhenBreakTargetsLoop() {
        final WhileStatement loop = new WhileStatement(
            new BinaryOperatorExpression(
                new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType("Sample"))
                    .member("$assertionsDisabled"),
                BinaryOperatorType.LOGICAL_OR,
                new IdentifierExpression("cond")
            )
        );
        loop.setEmbeddedStatement(
            new BlockStatement(
                new BreakStatement(Expression.MYSTERY_OFFSET)
            )
        );

        final ThrowStatement trailingThrow = new ThrowStatement(
            new ObjectCreationExpression(
                Expression.MYSTERY_OFFSET,
                new SimpleType("AssertionError")
            )
        );

        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(loop, trailingThrow));

        new AssertStatementTransform(new DecompilerContext()).run(method);

        assertSame(method.getBody(), trailingThrow.getParent());
        assertFalse(any(loop.getEmbeddedStatement().getDescendantsAndSelf(), AssertStatement.class::isInstance));
    }

    @Test
    public void ignoresWhileWithoutTrailingAssertionError() {
        final WhileStatement loop = new WhileStatement(
            new BinaryOperatorExpression(
                new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType("Sample"))
                    .member("$assertionsDisabled"),
                BinaryOperatorType.LOGICAL_OR,
                new IdentifierExpression("cond")
            )
        );
        loop.setEmbeddedStatement(new BlockStatement());

        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(loop));

        new AssertStatementTransform(new DecompilerContext()).run(method);

        assertFalse(any(loop.getEmbeddedStatement().getDescendantsAndSelf(), AssertStatement.class::isInstance));

        final WhileStatement singleStmtLoop = new WhileStatement(
            new BinaryOperatorExpression(
                new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType("Sample"))
                    .member("$assertionsDisabled"),
                BinaryOperatorType.LOGICAL_OR,
                new IdentifierExpression("cond")
            )
        );
        singleStmtLoop.setEmbeddedStatement(new BreakStatement(Expression.MYSTERY_OFFSET));
        final MethodDeclaration m2 = new MethodDeclaration();
        m2.setBody(new BlockStatement(singleStmtLoop));
        new AssertStatementTransform(new DecompilerContext()).run(m2);
        assertFalse(any(singleStmtLoop.getEmbeddedStatement().getDescendantsAndSelf(), AssertStatement.class::isInstance));
    }
}
