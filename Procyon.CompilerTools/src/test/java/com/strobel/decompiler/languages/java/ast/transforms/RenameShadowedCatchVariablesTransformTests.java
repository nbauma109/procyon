package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.ExpressionStatement;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.TryCatchStatement;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RenameShadowedCatchVariablesTransformTests {
    private static CatchClause catching(final String name, final Expression use) {
        final CatchClause clause = new CatchClause(new BlockStatement(new ExpressionStatement(use)));

        clause.setVariableName(name);

        return clause;
    }

    private static String nameOf(final CatchClause clause) {
        return ((IdentifierExpression) ((ExpressionStatement) clause.getBody().getStatements().firstOrNullObject()).getExpression()).getIdentifier();
    }

    @Test
    public void renamesTheInnerOfTwoNestedClausesOfOneName() {
        final IdentifierExpression innerUse = new IdentifierExpression(Expression.MYSTERY_OFFSET, "nfe2");
        final CatchClause inner = catching("nfe2", innerUse);
        final CatchClause outer = catching("nfe2", new IdentifierExpression(Expression.MYSTERY_OFFSET, "nfe2"));
        final TryCatchStatement nested = new TryCatchStatement();

        nested.setTryBlock(new BlockStatement());
        nested.getCatchClauses().add(inner);
        outer.getBody().add(nested);

        final TryCatchStatement top = new TryCatchStatement();

        top.setTryBlock(new BlockStatement());
        top.getCatchClauses().add(outer);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(top));

        assertEquals("nfe2", outer.getVariableName());
        assertEquals("nfe3", inner.getVariableName());
        assertEquals("nfe3", innerUse.getIdentifier());
        assertEquals("nfe2", nameOf(outer));
    }

    @Test
    public void keepsTheNamesOfClausesWhichDoNotNest() {
        final CatchClause first = catching("ex", new IdentifierExpression(Expression.MYSTERY_OFFSET, "ex"));
        final CatchClause second = catching("ex", new IdentifierExpression(Expression.MYSTERY_OFFSET, "ex"));
        final TryCatchStatement firstTry = new TryCatchStatement();
        final TryCatchStatement secondTry = new TryCatchStatement();

        firstTry.setTryBlock(new BlockStatement());
        firstTry.getCatchClauses().add(first);
        secondTry.setTryBlock(new BlockStatement());
        secondTry.getCatchClauses().add(second);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(firstTry, secondTry));

        assertEquals("ex", first.getVariableName());
        assertEquals("ex", second.getVariableName());
    }
}
