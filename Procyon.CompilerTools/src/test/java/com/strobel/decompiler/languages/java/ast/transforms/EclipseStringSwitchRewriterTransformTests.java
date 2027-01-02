package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.*;

public class EclipseStringSwitchRewriterTransformTests {
    private static SwitchStatement statement(final Statement... body) {
        final SwitchStatement statement = new SwitchStatement(new IdentifierExpression("value"));
        final SwitchSection section = new SwitchSection();
        section.getCaseLabels().add(new CaseLabel(new PrimitiveExpression("a")));
        section.getStatements().addAll(java.util.Arrays.asList(body));
        statement.getSwitchSections().add(section);
        return statement;
    }

    private static void assertKeepsDefault(final SwitchStatement statement, final BreakStatement jump) {
        final ReturnStatement following = new ReturnStatement(new PrimitiveExpression(2));
        final BlockStatement block = new BlockStatement(statement, following);
        assertSame(jump, EclipseStringSwitchRewriterTransform.defaultBody(statement, jump));
        assertSame(block, following.getParent());
    }

    @Test
    public void movesReturnOnlyForUnlabelledBreakWithReturningCases() {
        final SwitchStatement statement = statement(new BlockStatement(new ReturnStatement(new PrimitiveExpression(1))));
        final ReturnStatement following = new ReturnStatement(new PrimitiveExpression(2));
        final BlockStatement block = new BlockStatement(statement, following);
        final Statement result = EclipseStringSwitchRewriterTransform.defaultBody(statement, new BreakStatement(0));
        assertTrue(result instanceof BlockStatement);
        assertSame(following, ((BlockStatement) result).getStatements().firstOrNullObject());
        assertSame(statement, block.getStatements().lastOrNullObject());
    }

    @Test
    public void keepsLabelledBreakAndNonReturningCases() {
        assertKeepsDefault(statement(new BlockStatement(new ReturnStatement())), new BreakStatement(0, "outer"));
        assertKeepsDefault(statement(new BlockStatement(new BreakStatement(0))), new BreakStatement(0));
        assertKeepsDefault(statement(new ReturnStatement()), new BreakStatement(0));
        assertKeepsDefault(statement(new BlockStatement(new ReturnStatement()), new ReturnStatement()), new BreakStatement(0));
        assertKeepsDefault(statement(new BlockStatement(new ExpressionStatement(new IdentifierExpression("work")), new ReturnStatement())),
                           new BreakStatement(0));
    }

    @Test
    public void keepsDefaultWhenFollowingStatementIsNotAReturn() {
        final SwitchStatement statement = statement(new BlockStatement(new ReturnStatement()));
        final BlockStatement block = new BlockStatement(statement, new ThrowStatement(new IdentifierExpression("failure")));
        final BreakStatement jump = new BreakStatement(0);
        assertSame(jump, EclipseStringSwitchRewriterTransform.defaultBody(statement, jump));
        assertTrue(block.getStatements().lastOrNullObject() instanceof ThrowStatement);
    }
}
