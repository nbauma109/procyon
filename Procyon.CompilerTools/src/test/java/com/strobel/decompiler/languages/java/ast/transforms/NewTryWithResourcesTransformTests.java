package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.*;

public class NewTryWithResourcesTransformTests {
    private static IdentifierExpression id(final String name) {
        return new IdentifierExpression(name);
    }

    private static AssignmentExpression assign(final Expression left, final Expression right) {
        return new AssignmentExpression(left, AssignmentOperatorType.ASSIGN, right);
    }

    private static String text(final BlockStatement body) {
        if (body.getParent() == null) {
            final MethodDeclaration method = new MethodDeclaration();
            method.setName("m");
            method.setReturnType(new SimpleType("void"));
            method.setBody(body);
        }
        return body.getText();
    }

    private static Statement split(final Statement statement) {
        return NewTryWithResourcesTransform.splitCopiedResource(statement, "copy");
    }

    @Test
    public void splitsTheCopyWithoutDuplicatingTheInitializer() {
        final Expression value = id("factory").invoke("create");
        final Expression variable = id("local");
        final Expression copy = id("copy");
        final AssignmentExpression outer = assign(variable, assign(copy, value));
        final Statement initialization = new ExpressionStatement(outer);
        final Statement following = new ReturnStatement(Expression.MYSTERY_OFFSET);
        final BlockStatement body = new BlockStatement(initialization, following);

        final Statement copyStatement = split(initialization);
        final AssignmentExpression assignment = (AssignmentExpression) ((ExpressionStatement) copyStatement).getExpression();

        assertSame(value, outer.getRight());
        assertSame(variable, outer.getLeft());
        assertSame(copy, assignment.getLeft());
        assertTrue(variable.matches(assignment.getRight()));
        assertNotSame(variable, assignment.getRight());
        assertSame(copyStatement, initialization.getNextStatement());
        assertSame(following, copyStatement.getNextStatement());
        assertSame(body, copyStatement.getParent());
    }

    @Test
    public void leavesUnrelatedInitializationsUnchanged() {
        final Statement[] statements = {
            new VariableDeclarationStatement(new SimpleType("Resource"), "copy", id("resource")),
            new ExpressionStatement(id("factory").invoke("create")),
            new ExpressionStatement(new AssignmentExpression(id("local"), AssignmentOperatorType.ADD, assign(id("copy"), id("value")))),
            new ExpressionStatement(assign(id("holder").member("local"), assign(id("copy"), id("value")))),
            new ExpressionStatement(assign(id("local"), id("value"))),
            new ExpressionStatement(assign(id("local"), new AssignmentExpression(id("copy"), AssignmentOperatorType.ADD, id("value")))),
            new ExpressionStatement(assign(id("local"), assign(id("unrelated"), id("value"))))
        };

        assertNull(split(null));

        for (final Statement statement : statements) {
            final BlockStatement body = new BlockStatement(statement);
            final String before = text(body);

            assertSame(statement, split(statement));
            assertEquals(before, text(body));
            assertEquals(1, body.getStatements().size());
        }
    }

    @Test
    public void doesNotRewriteAnEmptyTryInsideFinally() {
        final IfElseStatement guardedClose = new IfElseStatement(
            new BinaryOperatorExpression(id("copy"), BinaryOperatorType.INEQUALITY, new NullReferenceExpression()),
            new BlockStatement(new ExpressionStatement(id("copy").invoke("close")))
        );
        final TryCatchStatement statement = new TryCatchStatement();
        statement.setTryBlock(new BlockStatement(new ExpressionStatement(id("copy").invoke("use"))));
        statement.setFinallyBlock(new BlockStatement(guardedClose));
        final BlockStatement body = new BlockStatement(statement);
        final String before = text(body);

        new NewTryWithResourcesTransform(new DecompilerContext()).new EmptyTryWithResourcesRewriter().run(body);

        assertEquals(before, text(body));
        assertSame(statement.getFinallyBlock(), guardedClose.getParent());
    }

    private static TryCatchStatement resourceTry() {
        final TryCatchStatement close = new TryCatchStatement();
        close.setTryBlock(new BlockStatement(new ExpressionStatement(id("copy").invoke("close"))));
        final CatchClause suppressed = new CatchClause(new BlockStatement(
            new ExpressionStatement(id("error").invoke("addSuppressed", id("suppressed")))
        ));
        suppressed.setVariableName("suppressed");
        suppressed.getExceptionTypes().add(new SimpleType("Throwable"));
        close.getCatchClauses().add(suppressed);

        final CatchClause handler = new CatchClause(new BlockStatement(close, new ThrowStatement(id("error"))));
        handler.setVariableName("error");
        handler.getExceptionTypes().add(new SimpleType("Throwable"));

        final TryCatchStatement statement = new TryCatchStatement();
        statement.setTryBlock(new BlockStatement(new ExpressionStatement(id("copy").invoke("close"))));
        statement.getCatchClauses().add(handler);
        return statement;
    }

    @Test
    public void doesNotConsumeAnUnrelatedPrecedingStatement() {
        final Statement[] previousStatements = {
            new VariableDeclarationStatement(new SimpleType("Resource"), "unrelated", id("resource")),
            new ExpressionStatement(id("factory").invoke("create"))
        };

        for (final Statement previous : previousStatements) {
            final TryCatchStatement statement = resourceTry();
            final BlockStatement body = new BlockStatement(previous, statement);
            final String before = text(body);

            new NewTryWithResourcesTransform(new DecompilerContext()).visitTryCatchStatement(statement, null);

            assertEquals(before, text(body));
        }
    }

    @Test
    public void leavesAResourceWithoutAnInitializerOrParameterAlone() {
        final TryCatchStatement statement = resourceTry();
        final BlockStatement body = new BlockStatement(statement);
        final String before = text(body);

        new NewTryWithResourcesTransform(new DecompilerContext()).visitTryCatchStatement(statement, null);

        assertEquals(before, text(body));
    }
}
