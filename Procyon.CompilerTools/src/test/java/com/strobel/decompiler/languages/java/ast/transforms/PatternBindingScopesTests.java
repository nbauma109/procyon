package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.BreakStatement;
import com.strobel.decompiler.languages.java.ast.ContinueStatement;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.ExpressionStatement;
import com.strobel.decompiler.languages.java.ast.Identifier;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.IfElseStatement;
import com.strobel.decompiler.languages.java.ast.InstanceOfExpression;
import com.strobel.decompiler.languages.java.ast.ReturnStatement;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import com.strobel.decompiler.languages.java.ast.Statement;
import com.strobel.decompiler.languages.java.ast.ThrowStatement;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorExpression;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorType;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PatternBindingScopesTests {
    private static InstanceOfExpression test(final String name) {
        final InstanceOfExpression test = new InstanceOfExpression(new IdentifierExpression(Expression.MYSTERY_OFFSET, "input"), new SimpleType("Integer"));

        test.setIdentifier(Identifier.create(name));

        return test;
    }

    private static Expression not(final Expression expression) {
        return new UnaryOperatorExpression(UnaryOperatorType.NOT, expression);
    }

    private static Statement use() {
        return new ExpressionStatement(new IdentifierExpression(Expression.MYSTERY_OFFSET, "x"));
    }

    @Test
    public void aTestWhichIsTrueBindsTheVariableForTheThenBranchAndLeavesTheElseBranchOutside() {
        final InstanceOfExpression test = test("i");
        final Statement then = new BlockStatement(use());
        final Statement otherwise = new BlockStatement(use());
        final IfElseStatement statement = new IfElseStatement(test, then, otherwise);

        assertSame(test, PatternBindingScopes.binding(statement, "i"));
        assertNull(PatternBindingScopes.binding(statement, "j"));
        assertFalse(PatternBindingScopes.boundWhenFalse(statement, test));
        assertFalse(PatternBindingScopes.reachesFollowingStatements(statement, test));
        assertSame(otherwise, PatternBindingScopes.outsideScope(statement, test));
    }

    @Test
    public void aNegatedTestBindsTheVariableWhenItIsFalseAndLeavesTheThenBranchOutside() {
        final InstanceOfExpression test = test("i");
        final Statement then = new BlockStatement(new ReturnStatement());
        final IfElseStatement statement = new IfElseStatement(not(test), then);

        assertSame(test, PatternBindingScopes.binding(statement, "i"));
        assertTrue(PatternBindingScopes.boundWhenFalse(statement, test));
        assertSame(then, PatternBindingScopes.outsideScope(statement, test));
        assertTrue(PatternBindingScopes.reachesFollowingStatements(statement, test));
    }

    @Test
    public void twoNegationsBindTheVariableWhenTheTestIsTrue() {
        final InstanceOfExpression test = test("i");
        final IfElseStatement statement = new IfElseStatement(not(not(test)), new BlockStatement(new ReturnStatement()));

        assertFalse(PatternBindingScopes.boundWhenFalse(statement, test));
    }

    @Test
    public void aNegationInsideTheBranchIsNotTheNegationOfTheTest() {
        final InstanceOfExpression test = test("i");
        final Statement then = new BlockStatement(new ExpressionStatement(not(new IdentifierExpression(Expression.MYSTERY_OFFSET, "flag"))));
        final IfElseStatement statement = new IfElseStatement(test, then);

        assertFalse(PatternBindingScopes.reachesFollowingStatements(statement, test));
        assertNull(PatternBindingScopes.binding(new BlockStatement(statement), "i"));
        assertNull(PatternBindingScopes.binding(new IfElseStatement(new IdentifierExpression(Expression.MYSTERY_OFFSET, "flag"), new BlockStatement(new IfElseStatement(test("i"), use()))), "i"));
    }

    @Test
    public void theVariableOfANegatedTestReachesTheFollowingStatementsOnlyWhenTheThenBranchLeavesTheBlock() {
        for (final Statement leaving : new Statement[] {
            new ReturnStatement(),
            new ThrowStatement(new IdentifierExpression(Expression.MYSTERY_OFFSET, "failure")),
            new BreakStatement(Expression.MYSTERY_OFFSET),
            new ContinueStatement(Expression.MYSTERY_OFFSET),
            new BlockStatement(use(), new ReturnStatement())
        }) {
            final InstanceOfExpression test = test("i");

            assertTrue(PatternBindingScopes.reachesFollowingStatements(new IfElseStatement(not(test), leaving), test));
        }

        final InstanceOfExpression completing = test("i");
        final InstanceOfExpression empty = test("i");

        assertFalse(PatternBindingScopes.reachesFollowingStatements(new IfElseStatement(not(completing), new BlockStatement(use())), completing));
        assertFalse(PatternBindingScopes.reachesFollowingStatements(new IfElseStatement(not(empty), new BlockStatement()), empty));
    }

    @Test
    public void aStatementWhichIsNotAConditionalBindsTheVariableOfItsOwnTest() {
        final InstanceOfExpression test = test("i");
        final Statement statement = new ExpressionStatement(not(test));

        assertSame(test, PatternBindingScopes.binding(statement, "i"));
        assertNull(PatternBindingScopes.outsideScope(statement, test));
        assertTrue(PatternBindingScopes.reachesFollowingStatements(statement, test));
    }
}
