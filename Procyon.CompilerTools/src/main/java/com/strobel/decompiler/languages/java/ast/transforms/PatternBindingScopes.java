package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.BreakStatement;
import com.strobel.decompiler.languages.java.ast.ContinueStatement;
import com.strobel.decompiler.languages.java.ast.IfElseStatement;
import com.strobel.decompiler.languages.java.ast.InstanceOfExpression;
import com.strobel.decompiler.languages.java.ast.ReturnStatement;
import com.strobel.decompiler.languages.java.ast.Statement;
import com.strobel.decompiler.languages.java.ast.ThrowStatement;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorExpression;
import com.strobel.decompiler.languages.java.ast.UnaryOperatorType;

/** Where a pattern variable of a statement is in scope: the part of the statement which the test lets through, and what follows when the other part leaves the block. */
final class PatternBindingScopes {
    private PatternBindingScopes() {
    }

    /** The test of the statement which binds a pattern variable of the name, outside the blocks which the statement contains, or {@code null}. */
    static InstanceOfExpression binding(final AstNode statement, final String name) {
        return statement instanceof BlockStatement ? null : find(testsOf(statement), name);
    }

    private static InstanceOfExpression find(final AstNode node, final String name) {
        if (node instanceof InstanceOfExpression && name.equals(((InstanceOfExpression) node).getIdentifier().getName())) {
            return (InstanceOfExpression) node;
        }

        for (final AstNode child : node.getChildren()) {
            final InstanceOfExpression nested = child instanceof BlockStatement ? null : find(child, name);

            if (nested != null) {
                return nested;
            }
        }

        return null;
    }

    /** Tells whether the variable is bound when the test is false, as it is under an odd number of negations. */
    static boolean boundWhenFalse(final AstNode statement, final InstanceOfExpression test) {
        boolean negated = false;

        for (AstNode node = test.getParent(); node != null && node != statement; node = node.getParent()) {
            if (node instanceof UnaryOperatorExpression && ((UnaryOperatorExpression) node).getOperator() == UnaryOperatorType.NOT) {
                negated = !negated;
            }
        }

        return negated;
    }

    /** Tells whether the variable is in scope in the statements which follow, as after an {@code if} which leaves the block when the test is true. */
    static boolean reachesFollowingStatements(final AstNode statement, final InstanceOfExpression test) {
        if (!boundWhenFalse(statement, test)) {
            return false;
        }

        return !(statement instanceof IfElseStatement) || leavesTheBlock(((IfElseStatement) statement).getTrueStatement());
    }

    /** The part of the statement which is outside the scope of the variable, as the other branch of an {@code if}. */
    static AstNode outsideScope(final AstNode statement, final InstanceOfExpression test) {
        if (!(statement instanceof IfElseStatement)) {
            return null;
        }

        final IfElseStatement conditional = (IfElseStatement) statement;

        return boundWhenFalse(statement, test) ? conditional.getTrueStatement() : conditional.getFalseStatement();
    }

    private static AstNode testsOf(final AstNode statement) {
        return statement instanceof IfElseStatement ? ((IfElseStatement) statement).getCondition() : statement;
    }

    private static boolean leavesTheBlock(final Statement statement) {
        Statement last = statement;

        if (statement instanceof BlockStatement) {
            last = null;

            for (final Statement inner : ((BlockStatement) statement).getStatements()) {
                last = inner;
            }
        }

        return last instanceof ReturnStatement || last instanceof ThrowStatement || last instanceof BreakStatement || last instanceof ContinueStatement;
    }
}
