package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class GuardedTypeSwitchRewriterTests {
    private static final MetadataParser PARSER = new MetadataParser();
    private static final TypeReference STRING = PARSER.parseTypeDescriptor("java/lang/String");

    /** The loop javac builds around {@code case String s when c -> ...; default -> ...}. */
    private static final class Fixture {
        final VariableDeclarationStatement restart = new VariableDeclarationStatement(type(), "r", new PrimitiveExpression(0));
        final IfElseStatement guard = new IfElseStatement(0, identifier("c"), new BlockStatement(
            new ExpressionStatement(new AssignmentExpression(identifier("r"), new PrimitiveExpression(1))),
            new ContinueStatement(0)));
        final SwitchSection first = section(new PrimitiveExpression(0),
            new VariableDeclarationStatement(type(), "s", new CastExpression(type(), identifier("value"))),
            guard, new BreakStatement(0, "out"));
        final SwitchSection fallback = section(null, new BreakStatement(0, "out"));
        final SwitchStatement statement;
        final WhileStatement loop;
        final LabeledStatement labeled;
        final BlockStatement block;

        Fixture() {
            final MethodReference bootstrap = PARSER.parseMethod(
                PARSER.parseTypeDescriptor("java/lang/runtime/SwitchBootstraps"), "typeSwitch", "()V");
            final InvocationExpression call = new InvocationExpression(identifier("typeSwitch"), identifier("value"), identifier("r"));
            call.putUserData(Keys.DYNAMIC_CALL_SITE, new DynamicCallSite(0, new MethodHandle(bootstrap, MethodHandleType.InvokeStatic),
                             Arrays.<Object>asList(STRING), "typeSwitch", PARSER.parseMethodSignature("(Ljava/lang/Object;I)I")));
            statement = new SwitchStatement(call);
            statement.getSwitchSections().add(first);
            statement.getSwitchSections().add(fallback);
            loop = new WhileStatement(new PrimitiveExpression(true));
            loop.setEmbeddedStatement(new BlockStatement(statement));
            labeled = new LabeledStatement("out", loop);
            block = new BlockStatement(restart, labeled);
        }

        void add(final Statement afterGuard) {
            first.getStatements().insertAfter(guard, afterGuard);
        }

        void addToLoop(final Statement statement) {
            ((BlockStatement) loop.getEmbeddedStatement()).getStatements().add(statement);
        }

        /** Declares the variables ahead of the loop, as they are when its jumps reach enclosing loops. */
        void hoist() {
            restart.remove();
            block.getStatements().insertBefore(labeled, new VariableDeclarationStatement(type(), "s", Expression.NULL));
            block.getStatements().insertBefore(labeled, new VariableDeclarationStatement(type(), "r", Expression.NULL));
            block.getStatements().insertBefore(labeled, new ExpressionStatement(
                new AssignmentExpression(identifier("r"), new PrimitiveExpression(0))));
            first.getStatements().firstOrNullObject().replaceWith(new ExpressionStatement(
                new AssignmentExpression(identifier("s"), new CastExpression(type(), identifier("value")))));
        }

        void hoistSelector() {
            block.getStatements().insertBefore(restart, new VariableDeclarationStatement(type(), "value", Expression.NULL));
            block.getStatements().insertBefore(labeled, new ExpressionStatement(
                new AssignmentExpression(identifier("value"), identifier("source"))));
        }

        boolean rewrite() {
            final DecompilerContext context = new DecompilerContext();
            context.setCurrentType(STRING.resolve());
            context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
            context.putUserData(Keys.AST_BUILDER, new AstBuilder(context));
            new RewriteTypeSwitchTransform(context).run(block);
            return statement.getParent() == block || statement.getParent() == labeled;
        }

        Expression when() {
            return first.getCaseLabels().firstOrNullObject().getGuard();
        }
    }

    private interface Change {
        void apply(Fixture fixture);
    }

    private static SimpleType type() {
        final SimpleType type = new SimpleType("String");
        type.putUserData(Keys.TYPE_REFERENCE, STRING);
        return type;
    }

    private static IdentifierExpression identifier(final String name) {
        return new IdentifierExpression(name);
    }

    private static SwitchSection section(final Expression label, final Statement... body) {
        final SwitchSection section = new SwitchSection();
        section.getCaseLabels().add(label == null ? new CaseLabel() : new CaseLabel(label));
        section.getStatements().addAll(Arrays.asList(body));
        return section;
    }

    private static ForStatement forever(final Statement body) {
        final ForStatement loop = new ForStatement(0);
        loop.setEmbeddedStatement(body);
        return loop;
    }

    @Test
    public void rewritesTheLoopIntoAGuardedSwitch() {
        final Fixture fixture = new Fixture();
        assertTrue(fixture.rewrite());
        assertEquals(1, fixture.block.getStatements().size());
        assertSame(fixture.statement, fixture.block.getStatements().firstOrNullObject());
        assertEquals("s", fixture.first.getCaseLabels().firstOrNullObject().getPattern().getName());
        assertTrue(fixture.when() instanceof UnaryOperatorExpression);
    }

    @Test
    public void acceptsJumpsWhichKeepTheirMeaning() {
        final Change[] changes = {
            f -> f.add(forever(new BlockStatement(new BreakStatement(0, null)))),
            f -> f.add(forever(new BlockStatement(new ContinueStatement(0)))),
            f -> f.add(new ExpressionStatement(identifier("work"))),
            f -> f.addToLoop(new BreakStatement(0, null)),
            f -> f.first.getStatements().lastOrNullObject().replaceWith(new ReturnStatement(identifier("s"))),
            f -> f.first.getStatements().lastOrNullObject().replaceWith(new BreakStatement(0, "elsewhere")),
            f -> f.first.getStatements().lastOrNullObject().replaceWith(new ContinueStatement(0, "elsewhere")),
            f -> f.first.getStatements().firstOrNullObject().remove()
        };
        for (int i = 0; i < changes.length; ++i) {
            final Fixture fixture = new Fixture();
            changes[i].apply(fixture);
            assertTrue("change " + i, fixture.rewrite());
        }
    }

    @Test
    public void keepsALabelWhichInnerLoopsStillName() {
        final Fixture fixture = new Fixture();
        fixture.add(forever(new BlockStatement(new BreakStatement(0, "out"))));
        assertTrue(fixture.rewrite());
        assertSame(fixture.statement, fixture.labeled.getStatement());
    }

    @Test
    public void addsADefaultAfterATotalRewrite() {
        final Fixture fixture = new Fixture();
        fixture.fallback.remove();
        assertTrue(fixture.rewrite());
        assertEquals(2, fixture.statement.getSwitchSections().size());
    }

    @Test
    public void movesBindingsDeclaredFurtherOutIntoTheirLabels() {
        final Fixture fixture = new Fixture();
        fixture.hoist();
        assertTrue(fixture.rewrite());
        assertEquals(1, fixture.block.getStatements().size());
        assertEquals("s", fixture.first.getCaseLabels().firstOrNullObject().getPattern().getName());
    }

    @Test
    public void declaresAHoistedSelectorWhereItIsAssigned() {
        final Fixture fixture = new Fixture();
        fixture.hoistSelector();
        assertTrue(fixture.rewrite());
        assertEquals(2, fixture.block.getStatements().size());
        final VariableDeclarationStatement selector = (VariableDeclarationStatement) fixture.block.getStatements().firstOrNullObject();
        assertEquals("value", selector.getVariables().firstOrNullObject().getName());
        assertFalse(selector.getVariables().firstOrNullObject().getInitializer().isNull());
    }

    @Test
    public void leavesAloneAGuardOverASelectorWhichCannotBeDeclaredThere() {
        final Fixture reused = new Fixture();
        reused.hoistSelector();
        reused.block.getStatements().add(new ExpressionStatement(identifier("value")));
        reused.guard.setCondition(identifier("value"));
        assertFalse(reused.rewrite());

        // Without a guard which names it, the selector may stay where it is.
        final Fixture unnamed = new Fixture();
        unnamed.hoistSelector();
        unnamed.block.getStatements().add(new ExpressionStatement(identifier("value")));
        assertTrue(unnamed.rewrite());
    }

    @Test
    public void leavesHoistedVariablesWhichCannotMoveAlone() {
        final Change[] changes = {
            f -> f.block.getStatements().add(new ExpressionStatement(identifier("s"))),
            f -> f.block.getStatements().add(new ExpressionStatement(identifier("r"))),
            f -> declaration(f, "s").remove(),
            f -> declaration(f, "r").remove(),
            f -> declaration(f, "s").getVariables().firstOrNullObject().setInitializer(identifier("x")),
            f -> ((ExpressionStatement) f.labeled.getPreviousSibling()).setExpression(
                new AssignmentExpression(identifier("r"), new PrimitiveExpression(1))),
            f -> f.first.getStatements().firstOrNullObject().replaceWith(
                new ExpressionStatement(new AssignmentExpression(identifier("s"), identifier("value")))),
            f -> f.first.getStatements().firstOrNullObject().replaceWith(new ExpressionStatement(
                new AssignmentExpression(identifier("s"), AssignmentOperatorType.ADD, new CastExpression(type(), identifier("value")))))
        };
        for (int i = 0; i < changes.length; ++i) {
            final Fixture fixture = new Fixture();
            fixture.hoist();
            changes[i].apply(fixture);
            assertFalse("change " + i, fixture.rewrite());
        }
    }

    private static VariableDeclarationStatement declaration(final Fixture fixture, final String name) {
        for (final Statement statement : fixture.block.getStatements()) {
            if (statement instanceof VariableDeclarationStatement &&
                name.equals(((VariableDeclarationStatement) statement).getVariables().firstOrNullObject().getName())) {
                return (VariableDeclarationStatement) statement;
            }
        }
        throw new AssertionError(name);
    }

    @Test
    public void negatesGuardConditions() {
        final Object[][] cases = {
            { BinaryOperatorType.EQUALITY, BinaryOperatorType.INEQUALITY },
            { BinaryOperatorType.INEQUALITY, BinaryOperatorType.EQUALITY },
            { BinaryOperatorType.LOGICAL_AND, BinaryOperatorType.LOGICAL_OR },
            { BinaryOperatorType.LOGICAL_OR, BinaryOperatorType.LOGICAL_AND }
        };
        for (final Object[] pair : cases) {
            final Fixture fixture = new Fixture();
            fixture.guard.setCondition(new BinaryOperatorExpression(identifier("a"), (BinaryOperatorType) pair[0], identifier("b")));
            assertTrue(fixture.rewrite());
            assertEquals(pair[1], ((BinaryOperatorExpression) fixture.when()).getOperator());
        }
        // Without integral operands an ordering cannot be inverted, because NaN fails both ways.
        for (final BinaryOperatorType operator : new BinaryOperatorType[] {
            BinaryOperatorType.GREATER_THAN, BinaryOperatorType.GREATER_THAN_OR_EQUAL,
            BinaryOperatorType.LESS_THAN, BinaryOperatorType.LESS_THAN_OR_EQUAL, BinaryOperatorType.ADD }) {
            final Fixture fixture = new Fixture();
            fixture.guard.setCondition(new BinaryOperatorExpression(identifier("a"), operator, identifier("b")));
            assertTrue(fixture.rewrite());
            assertEquals(UnaryOperatorType.NOT, ((UnaryOperatorExpression) fixture.when()).getOperator());
        }
        final Fixture fixture = new Fixture();
        fixture.guard.setCondition(new UnaryOperatorExpression(UnaryOperatorType.NOT, identifier("a")));
        assertTrue(fixture.rewrite());
        assertTrue(fixture.when() instanceof IdentifierExpression);
    }

    /** ECJ carries a fresh copy of the selector and the next index on the operand stack. */
    private static void ecjCopies(final Fixture fixture, final boolean positiveGuard) {
        fixture.block.getStatements().insertBefore(fixture.restart,
            new VariableDeclarationStatement(type(), "value", identifier("source")));
        ((VariableDeclarationStatement) fixture.first.getStatements().firstOrNullObject()).getVariables().firstOrNullObject()
            .setInitializer(new CastExpression(type(), identifier("source")));
        final BlockStatement failure = (BlockStatement) fixture.guard.getTrueStatement();
        failure.getStatements().insertBefore(failure.getStatements().firstOrNullObject(),
            new ExpressionStatement(new AssignmentExpression(identifier("value"), identifier("source"))));
        if (positiveGuard) {
            final Statement success = fixture.first.getStatements().lastOrNullObject();
            success.remove();
            final Statement[] tail = failure.getStatements().toArray(new Statement[0]);
            fixture.guard.setTrueStatement(new BlockStatement(success));
            for (final Statement statement : tail) {
                statement.remove();
                fixture.first.getStatements().add(statement);
            }
        }
    }

    @Test
    public void recoversBothEcjGuardLayoutsAndOrdersTheirCases() {
        for (final boolean positive : new boolean[] { false, true }) {
            final Fixture fixture = new Fixture();
            ecjCopies(fixture, positive);
            final SwitchSection nullCase = section(new PrimitiveExpression(-1), new BreakStatement(0, "out"));
            fixture.statement.getSwitchSections().add(nullCase);
            assertTrue(fixture.rewrite());
            assertSame(nullCase, fixture.statement.getSwitchSections().firstOrNullObject());
            assertEquals("s", fixture.first.getCaseLabels().firstOrNullObject().getPattern().getName());
            assertTrue(positive ? fixture.when() instanceof IdentifierExpression : fixture.when() instanceof UnaryOperatorExpression);
        }
    }

    @Test
    public void capturesAHoistedEcjSelectorCopyForTheGuard() {
        final Fixture fixture = new Fixture();
        ecjCopies(fixture, true);
        final Statement declaration = fixture.restart.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
        declaration.replaceWith(new ExpressionStatement(new AssignmentExpression(identifier("source"),
            new AssignmentExpression(identifier("value"), identifier("input")))));
        fixture.block.getStatements().insertBefore(fixture.restart, new VariableDeclarationStatement(type(), "guardValue", identifier("input")));
        fixture.block.getStatements().insertBefore(fixture.block.getStatements().firstOrNullObject(),
            new VariableDeclarationStatement(type(), "source", Expression.NULL));
        fixture.block.getStatements().insertBefore(fixture.block.getStatements().firstOrNullObject(),
            new VariableDeclarationStatement(type(), "value", Expression.NULL));
        fixture.guard.setCondition(identifier("source"));
        assertTrue(fixture.rewrite());
        assertEquals("guardValue2", ((IdentifierExpression) fixture.when()).getIdentifier());
        assertEquals("guardValue2", ((VariableDeclarationStatement) fixture.statement.getPreviousSibling(BlockStatement.STATEMENT_ROLE))
            .getVariables().firstOrNullObject().getName());
    }

    @Test
    public void rejectsChangingEcjSelectorCopiesAndRestartPaths() {
        final Change[] changes = {
            f -> f.block.getStatements().insertBefore(f.labeled, new ExpressionStatement(new AssignmentExpression(identifier("source"), identifier("other")))),
            f -> f.block.getStatements().insertBefore(f.labeled, new ExpressionStatement(new UnaryOperatorExpression(UnaryOperatorType.INCREMENT, identifier("source")))),
            f -> ((BlockStatement) f.guard.getTrueStatement()).getStatements().firstOrNullObject().replaceWith(
                new ExpressionStatement(new AssignmentExpression(identifier("value"), identifier("other")))),
            f -> f.add(new ExpressionStatement(new AssignmentExpression(identifier("source"), identifier("other")))),
            f -> f.add(new ExpressionStatement(new UnaryOperatorExpression(UnaryOperatorType.POST_INCREMENT, identifier("source")))),
            f -> f.statement.getSwitchSections().add(section(new PrimitiveExpression(0), new BreakStatement(0, "out")))
        };
        for (int i = 0; i < changes.length; ++i) {
            final Fixture fixture = new Fixture();
            ecjCopies(fixture, false);
            changes[i].apply(fixture);
            assertFalse("change " + i, fixture.rewrite());
        }
    }

    @Test
    public void leavesOtherLoopShapesAlone() {
        final Change[] changes = {
            f -> f.loop.setCondition(new PrimitiveExpression(false)),
            f -> f.loop.setCondition(identifier("more")),
            f -> f.addToLoop(new ExpressionStatement(identifier("work"))),
            f -> f.addToLoop(new BreakStatement(0, "elsewhere")),
            f -> f.restart.remove(),
            f -> f.restart.getVariables().firstOrNullObject().setInitializer(new PrimitiveExpression(1)),
            f -> f.block.getStatements().add(new ExpressionStatement(identifier("r"))),
            f -> f.first.getCaseLabels().add(new CaseLabel(new PrimitiveExpression(1))),
            f -> f.first.getCaseLabels().firstOrNullObject().setExpression(new PrimitiveExpression(1)),
            f -> f.first.getCaseLabels().firstOrNullObject().setExpression(identifier("label")),
            f -> f.first.getCaseLabels().firstOrNullObject().setExpression(new PrimitiveExpression("label")),
            f -> f.statement.getSwitchSections().add(section(null, new BreakStatement(0, "out"))),
            f -> f.guard.remove(),
            f -> f.guard.setFalseStatement(new BlockStatement()),
            f -> f.guard.setTrueStatement(new BlockStatement(new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(
                new ExpressionStatement(new AssignmentExpression(identifier("r"), new PrimitiveExpression(2))), new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(
                new ExpressionStatement(new AssignmentExpression(identifier("r"), new PrimitiveExpression(1))),
                new ContinueStatement(0, "elsewhere"))),
            f -> f.first.getStatements().lastOrNullObject().remove(),
            f -> f.first.getStatements().lastOrNullObject().replaceWith(new BreakStatement(0, null)),
            f -> f.add(new ContinueStatement(0)),
            f -> f.add(new ContinueStatement(0, "out")),
            f -> f.add(new IfElseStatement(0, identifier("x"), new BlockStatement(new BreakStatement(0, null)))),
            f -> f.labeled.replaceWith(node -> new IfElseStatement(0, identifier("x"), (Statement) node)),
            f -> f.loop.setEmbeddedStatement(new BlockStatement()),
            f -> f.loop.setEmbeddedStatement(new BlockStatement(new ExpressionStatement(identifier("work")))),
            f -> {
                f.addToLoop(new BreakStatement(0, null));
                f.addToLoop(new BreakStatement(0, null));
            },
            f -> f.statement.setExpression(identifier("value")),
            f -> ((InvocationExpression) f.statement.getExpression()).getArguments().lastOrNullObject()
                                                                     .replaceWith(new PrimitiveExpression(0)),
            f -> f.restart.getVariables().firstOrNullObject().setInitializer(identifier("zero")),
            f -> f.restart.getVariables().firstOrNullObject().setName("other"),
            f -> f.restart.getVariables().add(new VariableInitializer("other")),
            f -> {
                f.statement.getSwitchSections().add(section(new PrimitiveExpression(-1), new BreakStatement(0, "out")));
                f.statement.getSwitchSections().add(section(new PrimitiveExpression(-1), new BreakStatement(0, "out")));
            },
            f -> f.first.getStatements().firstOrNullObject().replaceWith(
                new VariableDeclarationStatement(type(), "s", new CastExpression(type(), identifier("other")))),
            f -> f.guard.replaceWith(new ExpressionStatement(identifier("work"))),
            f -> f.guard.setTrueStatement(new BlockStatement(new ContinueStatement(0), new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(
                new ExpressionStatement(identifier("work")), new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(new ExpressionStatement(new AssignmentExpression(
                identifier("r"), AssignmentOperatorType.ADD, new PrimitiveExpression(1))), new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(new ExpressionStatement(new AssignmentExpression(
                identifier("other"), new PrimitiveExpression(1))), new ContinueStatement(0))),
            f -> f.guard.setTrueStatement(new BlockStatement(new ExpressionStatement(new AssignmentExpression(
                identifier("r"), identifier("one"))), new ContinueStatement(0))),
            f -> f.first.getStatements().clear()
        };
        for (int i = 0; i < changes.length; ++i) {
            final Fixture fixture = new Fixture();
            changes[i].apply(fixture);
            assertFalse("change " + i, fixture.rewrite());
        }
    }
}
