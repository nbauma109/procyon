package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class EclipseTryWithResourcesTransformTests {
    private static final int NO_OFFSET = Expression.MYSTERY_OFFSET;

    private static IdentifierExpression id(final String name) {
        return new IdentifierExpression(NO_OFFSET, name);
    }

    private static Expression binary(final Expression left, final BinaryOperatorType operator, final Expression right) {
        return new BinaryOperatorExpression(left, operator, right);
    }

    private static Expression nul() {
        return new NullReferenceExpression(NO_OFFSET);
    }

    private static Statement call(final String target, final String method, final Expression... arguments) {
        return new ExpressionStatement(new InvocationExpression(NO_OFFSET, id(target).member(method), arguments));
    }

    private static BlockStatement block(final Statement... statements) {
        return new BlockStatement(statements);
    }

    private static IfElseStatement ifNotNull(final String name, final Statement... statements) {
        return new IfElseStatement(binary(id(name), BinaryOperatorType.INEQUALITY, nul()), block(statements));
    }

    private static IfElseStatement close(final String name) {
        return ifNotNull(name, call(name, "close"));
    }

    private static VariableDeclarationStatement declare(final String name, final Expression initializer) {
        return new VariableDeclarationStatement(new SimpleType("Res"), name, initializer);
    }

    private static VariableDeclarationStatement resource(final String name) {
        return declare(name, new ObjectCreationExpression(NO_OFFSET, new SimpleType("Res")));
    }

    private static TryCatchStatement tryFinally(final BlockStatement body, final Statement... cleanup) {
        final TryCatchStatement statement = new TryCatchStatement(NO_OFFSET);
        statement.setTryBlock(body);
        statement.setFinallyBlock(block(cleanup));
        return statement;
    }

    private static Statement assign(final String left, final String right) {
        return new ExpressionStatement(new AssignmentExpression(id(left), id(right)));
    }

    private static IfElseStatement bookkeeping(final Statement whenNull, final Statement otherwise) {
        return new IfElseStatement(
            binary(id("p"), BinaryOperatorType.EQUALITY, nul()),
            block(declare("s", Expression.NULL), whenNull),
            block(declare("s", Expression.NULL), otherwise)
        );
    }

    private static Statement suppress(final Statement call) {
        return new IfElseStatement(binary(id("p"), BinaryOperatorType.INEQUALITY, id("s")), block(call));
    }

    private static IfElseStatement bookkeeping() {
        return bookkeeping(assign("p", "s"), suppress(call("p", "addSuppressed", id("s"))));
    }

    /** {@code Throwable p; try { statements } finally { bookkeeping }} followed by the given statements. */
    private static BlockStatement method(final Statement[] statements, final Statement... after) {
        final BlockStatement body = block(declare("p", nul()), tryFinally(block(statements), bookkeeping()));

        for (final Statement statement : after) {
            body.add(statement);
        }

        return body;
    }

    private static Statement[] list(final Statement... statements) {
        return statements;
    }

    private static String transform(final BlockStatement body) {
        return transform(body, new DecompilerContext());
    }

    private static String transform(final BlockStatement body, final DecompilerContext context) {
        final MethodDeclaration declaration = declaring(body);
        new EclipseTryWithResourcesTransform(context).run(declaration);
        return text(declaration.getBody());
    }

    private static MethodDeclaration declaring(final BlockStatement body) {
        if (body.getParent() instanceof MethodDeclaration) {
            return (MethodDeclaration) body.getParent();
        }

        final MethodDeclaration declaration = new MethodDeclaration();
        declaration.setName("m");
        declaration.setReturnType(new SimpleType("void"));
        declaration.setBody(body);
        return declaration;
    }

    private static String text(final AstNode node) {
        return node.getText().replaceAll("\\s+", " ");
    }

    private static void assertRebuilt(final Statement... statements) {
        final String code = transform(method(statements));
        assertEquals(code, -1, code.indexOf("addSuppressed"));
    }

    private static void assertKept(final Statement... statements) {
        final BlockStatement body = method(statements);
        final String before = text(declaring(body).getBody());
        assertEquals(before, transform(body));
    }

    private static int count(final String code, final String part) {
        return code.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    /** {@code try (variable)} needs a target which the tests' default, the running JVM, may not be. */
    private static DecompilerContext java9() {
        final DecompilerContext context = new DecompilerContext();
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK9);
        return context;
    }

    @Test
    public void rebuildsATryOnAnExistingVariable() {
        final String code = transform(method(list(tryFinally(block(call("a", "read")), close("a")))), java9());

        assertEquals(code, " { try (a) { a.read(); } } ", code);
    }

    @Test
    public void acceptsAPrimaryExceptionDeclaredWithinTheHandler() {
        final TryCatchStatement outer = tryFinally(
            block(tryFinally(block(call("a", "read")), close("a"))),
            declare("p", nul()),
            bookkeeping()
        );

        final String code = transform(block(outer), java9());

        assertEquals(code, " { try (a) { a.read(); } } ", code);
    }

    @Test
    public void rebuildsATryOnSeveralExistingVariables() {
        final String code = transform(method(list(
            tryFinally(block(tryFinally(block(call("b", "read")), close("b")), close("a")), bookkeeping(), close("a"))
        )), java9());

        assertEquals(code, -1, code.indexOf("finally"));
        assertNotEquals(code, -1, code.indexOf("try (b)"));
    }

    @Test
    public void keepsATryOnAnExistingVariableForOlderTargets() {
        final DecompilerContext context = new DecompilerContext();
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK1_8);

        final BlockStatement body = method(list(tryFinally(block(call("a", "read")), close("a"))));
        final String before = text(declaring(body).getBody());

        assertEquals(before, transform(body, context));
    }

    private static void assertKeptForJava9(final Statement... statements) {
        final BlockStatement body = method(statements);
        final String before = text(declaring(body).getBody());

        assertEquals(before, transform(body, java9()));
    }

    @Test
    public void keepsUnrecognizedExistingResourceHandlers() {
        assertKeptForJava9();
        assertKeptForJava9(tryFinally(block(), call("a", "close")));
        assertKeptForJava9(tryFinally(block(), new IfElseStatement(id("condition"), block(call("a", "close")))));
        assertKeptForJava9(tryFinally(block(), new IfElseStatement(
            binary(nul(), BinaryOperatorType.INEQUALITY, id("a")), block(call("a", "close"))
        )));
        assertKeptForJava9(tryFinally(block()));
        assertKeptForJava9(resource("a"), tryFinally(block(), bookkeeping(), close("b")));
    }

    @Test
    public void keepsAnAlreadyRebuiltExternalResourceBeforeAnotherStatement() {
        final TryCatchStatement rebuilt = new TryCatchStatement(NO_OFFSET);
        rebuilt.getExternalResources().add(id("a"));
        rebuilt.setTryBlock(block(call("a", "use")));

        assertKeptForJava9(rebuilt, call("a", "flush"));
    }

    @Test
    public void rebuildsOneResourceAndRemovesThePrimaryException() {
        final String code = transform(method(list(resource("a"), tryFinally(block(call("a", "use")), close("a")))));
        assertEquals(code, -1, code.indexOf("Throwable"));
        assertEquals(code, -1, code.indexOf("Res p"));
        assertEquals(code, -1, code.indexOf("finally"));
        assertEquals(code, 1, count(code, "try (Res a = new Res()"));
    }

    @Test
    public void keepsAPrimaryExceptionWhichIsStillRead() {
        final String code = transform(method(
            list(resource("a"), tryFinally(block(call("a", "use")), close("a"))),
            call("p", "toString")
        ));
        assertNotEquals(code, -1, code.indexOf("Res p = null"));
    }

    @Test
    public void doesNothingForATargetWithoutTheStatement() {
        final DecompilerSettings settings = DecompilerSettings.legacyDefaults();
        settings.setForcedCompilerTarget(CompilerTarget.JDK1_6);
        final DecompilerContext context = new DecompilerContext();
        context.setSettings(settings);
        final BlockStatement body = method(list(resource("a"), tryFinally(block(), close("a"))));
        final String before = text(declaring(body).getBody());
        assertEquals(before, transform(body, context));
    }

    @Test
    public void rebuildsResourcesInTheMiddle() {
        // the middle level keeps a copy of the bookkeeping
        assertRebuilt(
            resource("a"),
            tryFinally(
                block(resource("b"), tryFinally(block(call("b", "use")), close("b")), close("a")),
                bookkeeping(), close("a")
            )
        );
        // or its finally block is empty
        assertRebuilt(
            resource("a"),
            tryFinally(block(resource("b"), tryFinally(block(), close("b")), close("a")))
        );
    }

    @Test
    public void removesACloseWhichCarriesACopyOfWhatFollows() {
        final String code = transform(method(list(
            resource("a"),
            tryFinally(
                block(
                    resource("b"),
                    tryFinally(block(), close("b")),
                    ifNotNull("a", call("a", "close"), new ReturnStatement(NO_OFFSET)),
                    new ReturnStatement(NO_OFFSET)
                ),
                bookkeeping(), close("a")
            )
        )));
        assertEquals(code, 0, count(code, "close"));
        assertEquals(code, 1, count(code, "return"));
    }

    @Test
    public void keepsAMiddleLevelWhoseTrailingCloseDoesSomethingElse() {
        final Statement[] trailing = {
            // a copy which does not match what follows
            ifNotNull("a", call("a", "close"), new ReturnStatement(NO_OFFSET)),
            // an else branch
            new IfElseStatement(binary(id("a"), BinaryOperatorType.INEQUALITY, nul()), block(call("a", "close")), block(call("a", "use"))),
            // no block
            new IfElseStatement(binary(id("a"), BinaryOperatorType.INEQUALITY, nul()), call("a", "close"))
        };

        for (final Statement statement : trailing) {
            assertKept(resource("a"), tryFinally(block(resource("b"), tryFinally(block(), close("b")), statement), bookkeeping(), close("a")));
        }
    }

    @Test
    public void keepsATestOfAResourceWhichDoesNotCloseIt() {
        final String code = transform(method(list(
            resource("a"),
            tryFinally(
                block(resource("b"), tryFinally(block(), close("b")), ifNotNull("a", call("a", "use"))),
                bookkeeping(), close("a")
            )
        )));
        assertEquals(code, 1, count(code, "a.use()"));
    }

    @Test
    public void removesTheClosesBeforeJumps() {
        final String code = transform(method(list(
            resource("a"),
            tryFinally(
                block(
                    close("a"), new ReturnStatement(NO_OFFSET),
                    close("a"), new BreakStatement(NO_OFFSET),
                    close("a"), ifNotNull("x", call("x", "use")), new ContinueStatement(NO_OFFSET),
                    new IfElseStatement(binary(id("a"), BinaryOperatorType.EQUALITY, nul()), block(new ContinueStatement(NO_OFFSET))),
                    call("a", "close"),
                    new ContinueStatement(NO_OFFSET)
                ),
                close("a")
            )
        )));
        assertEquals(code, 0, count(code, "close"));
        assertEquals(code, 2, count(code, "continue"));
    }

    @Test
    public void keepsClosesWhichDoNotLeaveTheBody() {
        final String code = transform(method(list(
            resource("a"),
            tryFinally(
                block(
                    close("a"), call("a", "use"),
                    new IfElseStatement(binary(id("a"), BinaryOperatorType.EQUALITY, nul()), block(new ContinueStatement(NO_OFFSET))),
                    call("a", "close"),
                    new BreakStatement(NO_OFFSET),
                    new IfElseStatement(binary(id("a"), BinaryOperatorType.EQUALITY, nul()), call("a", "use")),
                    new IfElseStatement(id("x"), block(new ContinueStatement(NO_OFFSET)))
                ),
                close("a")
            )
        )));
        assertEquals(code, 2, count(code, "close"));
    }

    @Test
    public void keepsWhatIsNotALevelOfResources() {
        final Statement inner = tryFinally(block(), close("a"));
        assertKept(resource("a"));
        assertKept(call("a", "use"), tryFinally(block(), close("a")));
        assertKept(resource("a"), call("a", "use"));
        assertKept(declare("a", Expression.NULL), tryFinally(block(), close("a")));
        assertKept(resource("a"), tryFinally(block(), call("a", "close")));
        assertKept(resource("a"), tryFinally(block(), close("b")));
        assertKept(resource("a"), tryFinally(block(), close("a"), close("a")));
        assertKept(resource("a"), tryFinally(block()));
        assertKept(resource("a"), tryFinally(block(call("a", "use")), bookkeeping(), close("a")));

        final VariableDeclarationStatement two = resource("a");
        two.getVariables().add(new VariableInitializer("b", nul()));
        assertKept(two, inner);

        final TryCatchStatement caught = tryFinally(block(), close("a"));
        caught.getCatchClauses().add(new CatchClause(block()));
        assertKept(resource("a"), caught);
    }

    @Test
    public void keepsAHandlerWhichIsNotTheBookkeeping() {
        final Statement[] handlers = {
            call("p", "use"),
            new IfElseStatement(id("x"), block()),
            new IfElseStatement(binary(id("p"), BinaryOperatorType.INEQUALITY, nul()), block()),
            new IfElseStatement(binary(nul(), BinaryOperatorType.EQUALITY, nul()), block()),
            new IfElseStatement(binary(id("p"), BinaryOperatorType.EQUALITY, id("s")), block()),
            new IfElseStatement(binary(id("p"), BinaryOperatorType.EQUALITY, nul()), call("p", "use")),
            bookkeeping(call("p", "use"), suppress(call("p", "addSuppressed", id("s")))),
            bookkeeping(assign("q", "s"), suppress(call("p", "addSuppressed", id("s")))),
            bookkeeping(assign("p", "s"), call("p", "use")),
            bookkeeping(assign("p", "s"), suppress(call("p", "use", id("s")))),
            bookkeeping(assign("p", "s"), suppress(call("p", "addSuppressed"))),
            bookkeeping(assign("p", "s"), suppress(call("q", "addSuppressed", id("s")))),
            bookkeeping(assign("p", "s"), suppress(assign("p", "s")))
        };

        for (final Statement handler : handlers) {
            final BlockStatement body = block(
                declare("p", nul()),
                tryFinally(block(resource("a"), tryFinally(block(), close("a"))), handler)
            );
            final String before = text(declaring(body).getBody());
            assertEquals(before, transform(body));
        }
    }

    @Test
    public void removesTheHandlerAroundAStatementWithResources() {
        final TryCatchStatement statement = tryFinally(block(), bookkeeping());
        statement.getDeclaredResources().add(resource("a"));
        final String code = transform(block(declare("p", nul()), statement));
        assertEquals(code, -1, code.indexOf("addSuppressed"));
        assertEquals(code, -1, code.indexOf("Res p"));
    }

    @Test
    public void unwrapsAStatementWithAnEmptyBody() {
        final TryCatchStatement statement = new TryCatchStatement(NO_OFFSET);
        statement.setTryBlock(block());
        statement.getDeclaredResources().add(resource("a"));
        final BlockStatement body = method(list(statement));
        transform(body);
        assertSame(body, statement.getParent());
        assertNull(statement.getPreviousSibling());
    }

    @Test
    public void rebuildsAStatementNestedInAnother() {
        final TryCatchStatement outer = new TryCatchStatement(NO_OFFSET);
        outer.getDeclaredResources().add(resource("a"));
        outer.setTryBlock(block(
            tryFinally(block(resource("b"), tryFinally(block(call("b", "use")), close("b")))),
            tryFinally(block(call("a", "use"))),
            tryFinally(block(call("a", "use")), call("a", "flush"))
        ));
        final String code = transform(block(outer));
        assertEquals(code, 1, count(code, "try (Res b"));
        assertEquals(code, 1, count(code, "a.flush()"));
    }
}
