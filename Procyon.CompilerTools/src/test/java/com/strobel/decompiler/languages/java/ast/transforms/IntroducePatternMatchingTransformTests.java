package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.assembler.metadata.MetadataParser;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.*;

public class IntroducePatternMatchingTransformTests {
    private static IntroducePatternMatchingTransform transform() {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(MetadataSystem.instance().lookupType("java/lang/String").resolve());
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
        context.setCurrentMethod(new MetadataParser().parseMethod(context.getCurrentType(), "substring", "(I)Ljava/lang/String;").resolve());
        return new IntroducePatternMatchingTransform(context);
    }

    private static InstanceOfExpression pattern() {
        final InstanceOfExpression pattern = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("String"));
        pattern.setIdentifier(Identifier.create("s"));
        return pattern;
    }

    private static ExpressionStatement assign(final String name, final boolean value) {
        return new ExpressionStatement(new AssignmentExpression(new IdentifierExpression(name), new PrimitiveExpression(value)));
    }

    private static LabeledStatement materialize(final InstanceOfExpression pattern, final Expression condition,
                                                final String falseName, final String breakLabel) {
        final IfElseStatement inner = new IfElseStatement(condition,
            new BlockStatement(assign("flag", true), new BreakStatement(0, breakLabel)));
        final IfElseStatement outer = new IfElseStatement(pattern, new BlockStatement(inner));
        return new LabeledStatement("done", new BlockStatement(outer, assign(falseName, false)));
    }

    private static VariableDeclarationStatement temporary() {
        return new VariableDeclarationStatement(new SimpleType("boolean"), "flag", new PrimitiveExpression(false));
    }

    private static InvocationExpression call(final Expression preceding) {
        return new InvocationExpression(new MemberReferenceExpression(new ThisReferenceExpression(), "accept"),
                                        preceding, new IdentifierExpression("flag"));
    }

    private static IdentifierExpression local() {
        final IdentifierExpression local = new IdentifierExpression("value");
        local.putUserData(Keys.VARIABLE, new Variable());
        return local;
    }

    @Test
    public void inlinesOnlyWhenEvaluationOrderAndUsesPermitIt() {
        final InvocationExpression call = call(local());
        final LabeledStatement label = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
        final BlockStatement block = new BlockStatement(temporary(), label, new ExpressionStatement(call));
        transform().run(block);
        assertEquals(1, block.getStatements().size());
        assertTrue(call.getArguments().lastOrNullObject() instanceof BinaryOperatorExpression);
    }

    @Test
    public void retainsAssignmentsForUnsafeInlining() {
        final Expression[] preceding = { new PrimitiveExpression(1), new IdentifierExpression("value") };
        for (final Expression arg : preceding) {
            final LabeledStatement label = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
            final InvocationExpression call = call(arg);
            final BlockStatement block = new BlockStatement(temporary(), label, new ExpressionStatement(call));
            transform().run(block);
            assertEquals(3, block.getStatements().size());
            assertTrue(block.getStatements().firstOrNullObject().getNextSibling(BlockStatement.STATEMENT_ROLE) instanceof ExpressionStatement);
        }
    }

    @Test
    public void doesNotMoveMutationOrAValueThatIsReadAgain() {
        final LabeledStatement mutation = materialize(pattern(),
            new UnaryOperatorExpression(UnaryOperatorType.POST_INCREMENT, new IdentifierExpression("count")), "flag", "done");
        final BlockStatement first = new BlockStatement(temporary(), mutation, new ExpressionStatement(call(local())));
        transform().run(first);
        assertEquals(3, first.getStatements().size());

        final LabeledStatement laterRead = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
        final BlockStatement second = new BlockStatement(temporary(), laterRead, new ExpressionStatement(call(local())),
                                                         new ReturnStatement(new IdentifierExpression("flag")));
        transform().run(second);
        assertEquals(4, second.getStatements().size());
    }

    @Test
    public void doesNotRewriteMismatchedLabelsOrStores() {
        final LabeledStatement[] labels = {
            materialize(pattern(), new IdentifierExpression("condition"), "other", "done"),
            materialize(pattern(), new IdentifierExpression("condition"), "flag", "outer"),
            new LabeledStatement("done", new BlockStatement(assign("flag", false))),
            new LabeledStatement("done", new BlockStatement(assign("flag", true), assign("flag", false)))
        };
        for (final LabeledStatement label : labels) {
            final BlockStatement block = new BlockStatement(label);
            transform().run(block);
            assertSame(label, block.getStatements().firstOrNullObject());
        }
    }

    @Test
    public void doesNotTurnOrdinaryLoopsIntoRecordPatterns() {
        final InstanceOfExpression nonRecord = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("String"));
        nonRecord.getType().putUserData(Keys.TYPE_REFERENCE, MetadataSystem.instance().lookupType("java/lang/String"));
        final Statement[] bodies = {
            new BlockStatement(new IfElseStatement(nonRecord, new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(pattern(), new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(new IdentifierExpression("flag"), new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new ContinueStatement(0), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(pattern(), new BlockStatement()), new BreakStatement(0))
        };
        for (final Statement body : bodies) {
            final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
            loop.setEmbeddedStatement(body);
            final BlockStatement block = new BlockStatement(loop);
            transform().run(block);
            assertSame(loop, block.getStatements().firstOrNullObject());
        }
    }

    @Test
    public void leavesMaterializationWithoutMatchingInnerTest() {
        final InstanceOfExpression pattern = pattern();
        final LabeledStatement label = new LabeledStatement("done", new BlockStatement(
            new IfElseStatement(pattern, new BlockStatement(assign("flag", true))), assign("flag", false)));
        final BlockStatement block = new BlockStatement(label);
        transform().run(block);
        assertSame(label, block.getStatements().firstOrNullObject());
    }

    @Test
    public void leavesRecordPatternCandidatesWithoutBytecodeUnchanged() {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(MetadataSystem.instance().lookupType("java/lang/Runnable").resolve());
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
        final MethodDefinition abstractMethod = new MetadataParser().parseMethod(context.getCurrentType(), "run", "()V").resolve();
        assertNotNull(abstractMethod);
        assertNull(abstractMethod.getBody());

        for (final MethodDefinition method : new MethodDefinition[] { null, abstractMethod }) {
            context.setCurrentMethod(method);
            final InstanceOfExpression condition = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("Pair"));
            final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
            loop.setEmbeddedStatement(new BlockStatement(
                new IfElseStatement(condition, new BlockStatement(new ReturnStatement())), new ContinueStatement(0)));
            final BlockStatement block = new BlockStatement(loop);

            new IntroducePatternMatchingTransform(context).run(block);

            assertSame(loop, block.getStatements().firstOrNullObject());
            assertTrue(condition.getRecordComponents().isEmpty());
        }
    }
}
