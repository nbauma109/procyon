package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.BreakStatement;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.ExpressionStatement;
import com.strobel.decompiler.languages.java.ast.ThrowStatement;
import com.strobel.decompiler.languages.java.ast.TryCatchStatement;
import com.strobel.decompiler.languages.java.ast.SwitchSection;
import com.strobel.decompiler.languages.java.ast.ReturnStatement;
import com.strobel.decompiler.languages.java.ast.Statement;
import com.strobel.decompiler.languages.java.ast.IfElseStatement;
import com.strobel.decompiler.languages.java.ast.CaseLabel;
import com.strobel.decompiler.languages.java.ast.DoWhileStatement;
import com.strobel.decompiler.languages.java.ast.ContinueStatement;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.GotoStatement;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.LabelStatement;
import com.strobel.decompiler.languages.java.ast.LabeledStatement;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import com.strobel.decompiler.languages.java.ast.SwitchStatement;
import com.strobel.decompiler.languages.java.ast.WhileStatement;
import org.junit.Test;

import static com.strobel.core.CollectionUtilities.any;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class BreakTargetRelocationTests {
    @Test
    public void keepsTheBreakAfterASwitchWithoutSections() {
        final SwitchStatement emptySwitch = new SwitchStatement(new IdentifierExpression("value"));
        final BreakStatement breakStatement = new BreakStatement(Expression.MYSTERY_OFFSET);
        final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
        final MethodDeclaration method = new MethodDeclaration();

        loop.setEmbeddedStatement(new BlockStatement(emptySwitch, breakStatement));
        method.setBody(new BlockStatement(loop));

        // An empty switch completes normally, so what follows it is reachable.
        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertSame(emptySwitch.getNextSibling(), breakStatement);
    }

    @Test
    public void removesTheBreakAfterASwitchEndingInAnIfElseWhichAlwaysLeaves() {
        final SwitchStatement switchStatement = new SwitchStatement(new IdentifierExpression("value"));
        final SwitchSection section = new SwitchSection();
        final BreakStatement breakStatement = new BreakStatement(Expression.MYSTERY_OFFSET);
        final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
        final MethodDeclaration method = new MethodDeclaration();

        section.getCaseLabels().add(new CaseLabel());
        section.getStatements().add(new IfElseStatement(
            Expression.MYSTERY_OFFSET,
            new IdentifierExpression("flag"),
            new ReturnStatement(Expression.MYSTERY_OFFSET),
            new ReturnStatement(Expression.MYSTERY_OFFSET)));
        switchStatement.getSwitchSections().add(section);
        loop.setEmbeddedStatement(new BlockStatement(switchStatement, breakStatement));
        method.setBody(new BlockStatement(loop));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(breakStatement.getParent());
    }

    @Test
    public void removesTheBreakAfterAnIfElseWhichAlwaysLeaves() {
        final IfElseStatement ifElse = new IfElseStatement(
            Expression.MYSTERY_OFFSET,
            new IdentifierExpression("flag"),
            new BlockStatement(new BreakStatement(Expression.MYSTERY_OFFSET)),
            new BlockStatement(new BreakStatement(Expression.MYSTERY_OFFSET))
        );
        final BreakStatement trailingBreak = new BreakStatement(Expression.MYSTERY_OFFSET);
        final SwitchStatement switchStatement = new SwitchStatement(new IdentifierExpression("value"));
        final SwitchSection section = new SwitchSection();
        final MethodDeclaration method = new MethodDeclaration();

        section.getCaseLabels().add(new CaseLabel());
        section.getStatements().add(ifElse);
        section.getStatements().add(trailingBreak);
        switchStatement.getSwitchSections().add(section);
        method.setBody(new BlockStatement(switchStatement));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(trailingBreak.getParent());
    }

    @Test
    public void inlinesAbruptTailWithOuterGotoInsteadOfInfiniteLoop() {
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final GotoStatement outerGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_outer");
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final LabelStatement outerLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_outer");
        final ReturnStatement ret = new ReturnStatement(Expression.MYSTERY_OFFSET);
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(
            new BlockStatement(
                nestedLabel,
                outerGoto,
                new ReturnStatement(Expression.MYSTERY_OFFSET)
            )
        );
        method.setBody(new BlockStatement(innerLoop, backwardGoto, outerLabel, ret));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(nestedLabel.getParent());
        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
        assertTrue(any(method.getDescendantsAndSelf(), BreakStatement.class::isInstance));
    }

    @Test
    public void doesNotInlineTailContainingUnlabeledLoopJump() {
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final ContinueStatement unlabeledContinue = new ContinueStatement(Expression.MYSTERY_OFFSET);
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(new BlockStatement(nestedLabel, unlabeledContinue));
        method.setBody(new BlockStatement(innerLoop, backwardGoto));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));

        final WhileStatement breakLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement breakLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_break");
        final BreakStatement unlabeledBreak = new BreakStatement(Expression.MYSTERY_OFFSET);
        final GotoStatement breakBackwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_break");
        final MethodDeclaration breakMethod = new MethodDeclaration();

        breakLoop.setEmbeddedStatement(new BlockStatement(breakLabel, unlabeledBreak));
        breakMethod.setBody(new BlockStatement(breakLoop, breakBackwardGoto));

        new BreakTargetRelocation(new DecompilerContext()).run(breakMethod);

        assertFalse(any(breakMethod.getDescendantsAndSelf(), GotoStatement.class::isInstance));
    }

    @Test
    public void doesNotInlineTailWhenBackwardGotoParentIsNotBlock() {
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final IfElseStatement ifStmt = new IfElseStatement(new IdentifierExpression("flag"), backwardGoto);
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(
            new BlockStatement(
                nestedLabel,
                new ReturnStatement(Expression.MYSTERY_OFFSET)
            )
        );
        method.setBody(new BlockStatement(innerLoop, ifStmt, new ReturnStatement(Expression.MYSTERY_OFFSET)));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
    }

    @Test
    public void inlinesTailForBackwardGotoAndRelocatesRemainingForwardGoto() {
        final GotoStatement forwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(
            new BlockStatement(
                nestedLabel,
                new BreakStatement(Expression.MYSTERY_OFFSET, "L_outer"),
                new ReturnStatement(Expression.MYSTERY_OFFSET)
            )
        );
        method.setBody(
            new BlockStatement(
                new LabeledStatement(
                    "L_outer",
                    new BlockStatement(forwardGoto, innerLoop, backwardGoto)
                )
            )
        );

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(nestedLabel.getParent());
        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
    }

    @Test
    public void doesNotInlineTailWithLabeledBreakToEnclosingLoop() {
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabeledStatement labeledLoop = new LabeledStatement("L_loop", innerLoop);
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final BreakStatement labeledBreak = new BreakStatement(Expression.MYSTERY_OFFSET, "L_loop");
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(new BlockStatement(nestedLabel, labeledBreak));
        method.setBody(new BlockStatement(labeledLoop, backwardGoto));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
        assertSame(innerLoop, labeledBreak.getParent().getParent());
    }

    @Test
    public void doesNotStackOverflowOnSelfReferentialTail() {
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("cond"));
        final LabelStatement nestedLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final IfElseStatement selfLoopIf = new IfElseStatement(
            new IdentifierExpression("flag"),
            new BlockStatement(new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail"))
        );
        final GotoStatement backwardGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_tail");
        final MethodDeclaration method = new MethodDeclaration();

        innerLoop.setEmbeddedStatement(
            new BlockStatement(
                nestedLabel,
                selfLoopIf,
                new ReturnStatement(Expression.MYSTERY_OFFSET)
            )
        );
        method.setBody(new BlockStatement(innerLoop, backwardGoto));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
    }

    @Test
    public void removesUnreachableReturnAfterAbruptTryCatch() {
        final TryCatchStatement tryCatch = new TryCatchStatement(Expression.MYSTERY_OFFSET);
        tryCatch.setTryBlock(new BlockStatement(new ReturnStatement(Expression.MYSTERY_OFFSET)));
        final CatchClause catchClause = new CatchClause(new BlockStatement(new ThrowStatement(new IdentifierExpression("e"))));
        tryCatch.getCatchClauses().add(catchClause);

        final ReturnStatement unreachableReturn = new ReturnStatement(Expression.MYSTERY_OFFSET);
        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(tryCatch, unreachableReturn));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(unreachableReturn.getParent());
    }

    @Test
    public void keepsTrailingStatementWhenTryOrCatchCanCompleteNormally() {
        final TryCatchStatement normalTry = new TryCatchStatement(Expression.MYSTERY_OFFSET);
        normalTry.setTryBlock(new BlockStatement(new ExpressionStatement(new IdentifierExpression("x"))));
        normalTry.getCatchClauses().add(new CatchClause(new BlockStatement(new ThrowStatement(new IdentifierExpression("e")))));

        final ReturnStatement reachableAfterTry = new ReturnStatement(Expression.MYSTERY_OFFSET);
        final MethodDeclaration m1 = new MethodDeclaration();
        m1.setBody(new BlockStatement(normalTry, reachableAfterTry));
        new BreakTargetRelocation(new DecompilerContext()).run(m1);
        assertSame(m1.getBody(), reachableAfterTry.getParent());

        final TryCatchStatement normalCatch = new TryCatchStatement(Expression.MYSTERY_OFFSET);
        normalCatch.setTryBlock(new BlockStatement(new ReturnStatement(Expression.MYSTERY_OFFSET)));
        normalCatch.getCatchClauses().add(new CatchClause(new BlockStatement(new ExpressionStatement(new IdentifierExpression("x")))));

        final ReturnStatement reachableAfterCatch = new ReturnStatement(Expression.MYSTERY_OFFSET);
        final MethodDeclaration m2 = new MethodDeclaration();
        m2.setBody(new BlockStatement(normalCatch, reachableAfterCatch));
        new BreakTargetRelocation(new DecompilerContext()).run(m2);
        assertSame(m2.getBody(), reachableAfterCatch.getParent());
    }

    @Test
    public void keepsTrailingStatementContainingLabelAfterAbruptTryCatch() {
        final TryCatchStatement tryCatch = new TryCatchStatement(Expression.MYSTERY_OFFSET);
        tryCatch.setTryBlock(new BlockStatement(new ReturnStatement(Expression.MYSTERY_OFFSET)));
        tryCatch.getCatchClauses().add(new CatchClause(new BlockStatement(new ThrowStatement(new IdentifierExpression("e")))));

        final BlockStatement labeledBlock = new BlockStatement(
            new LabelStatement(Expression.MYSTERY_OFFSET, "L_target"),
            new ReturnStatement(Expression.MYSTERY_OFFSET)
        );
        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(tryCatch, labeledBlock));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertSame(method.getBody(), labeledBlock.getParent());
    }

    @Test
    public void relocatesDanglingContinueToLabeledLoop() {
        final WhileStatement outerLoop = new WhileStatement(new IdentifierExpression("outer"));
        final LabeledStatement labeledOuter = new LabeledStatement("L_outer", outerLoop);
        final LabelStatement danglingLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_cont");
        final ContinueStatement danglingContinue = new ContinueStatement(Expression.MYSTERY_OFFSET, "L_cont");
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("inner"));
        innerLoop.setEmbeddedStatement(new BlockStatement(danglingContinue));

        final IfElseStatement ifElse = new IfElseStatement(
            new IdentifierExpression("flag"),
            new BlockStatement(danglingLabel),
            new BlockStatement(innerLoop)
        );
        outerLoop.setEmbeddedStatement(new BlockStatement(ifElse));

        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(labeledOuter));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(danglingLabel.getParent());
        assertSame("L_outer", danglingContinue.getLabel());
    }

    @Test
    public void wrapsUnlabeledLoopWhenRelocatingDanglingContinue() {
        final WhileStatement outerLoop = new WhileStatement(new IdentifierExpression("outer"));
        final LabelStatement danglingLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_cont");
        final ContinueStatement danglingContinue = new ContinueStatement(Expression.MYSTERY_OFFSET, "L_cont");
        final WhileStatement innerLoop = new WhileStatement(new IdentifierExpression("inner"));
        innerLoop.setEmbeddedStatement(new BlockStatement(danglingContinue));

        final IfElseStatement ifElse = new IfElseStatement(
            new IdentifierExpression("flag"),
            new BlockStatement(danglingLabel),
            new BlockStatement(innerLoop)
        );
        outerLoop.setEmbeddedStatement(new BlockStatement(ifElse));

        final MethodDeclaration method = new MethodDeclaration();
        method.setBody(new BlockStatement(outerLoop));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertNull(danglingLabel.getParent());
        assertTrue(outerLoop.getParent() instanceof LabeledStatement);
        assertSame("L_cont", ((LabeledStatement) outerLoop.getParent()).getLabel());
        assertSame("L_cont", danglingContinue.getLabel());
    }

    @Test
    public void doesNotRelocateContinueWhenLabelDoesNotFallThroughToLoop() {
        final WhileStatement outerLoop = new WhileStatement(new IdentifierExpression("outer"));
        final LabelStatement nonTailLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_mid");
        final ContinueStatement midContinue = new ContinueStatement(Expression.MYSTERY_OFFSET, "L_mid");
        final ContinueStatement missingContinue = new ContinueStatement(Expression.MYSTERY_OFFSET, "L_missing");
        final MethodDeclaration method = new MethodDeclaration();

        outerLoop.setEmbeddedStatement(
            new BlockStatement(
                nonTailLabel,
                new ReturnStatement(Expression.MYSTERY_OFFSET),
                midContinue,
                missingContinue
            )
        );
        method.setBody(new BlockStatement(outerLoop));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertSame("L_mid", midContinue.getLabel());
        assertSame("L_missing", missingContinue.getLabel());

        final LabelStatement nonBlockLabel = new LabelStatement(Expression.MYSTERY_OFFSET, "L_direct");
        final ContinueStatement directContinue = new ContinueStatement(Expression.MYSTERY_OFFSET, "L_direct");
        final WhileStatement directLoop = new WhileStatement(new IdentifierExpression("cond"));
        directLoop.setEmbeddedStatement(nonBlockLabel);
        final MethodDeclaration m2 = new MethodDeclaration();
        m2.setBody(new BlockStatement(directLoop, directContinue));
        new BreakTargetRelocation(new DecompilerContext()).run(m2);
        assertSame("L_direct", directContinue.getLabel());
    }

    @Test
    public void entersADoLoopFromOutsideItsWhileLoopWithoutJumpingToTheWrongPlace() {
        final LabelStatement entry = new LabelStatement(Expression.MYSTERY_OFFSET, "L_entry");
        final GotoStatement outerGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_entry");
        final DoWhileStatement doLoop = new DoWhileStatement(Expression.MYSTERY_OFFSET);
        final WhileStatement whileLoop = new WhileStatement(new IdentifierExpression("cond"));
        final MethodDeclaration method = new MethodDeclaration();

        doLoop.setCondition(new IdentifierExpression("again"));
        doLoop.setEmbeddedStatement(new BlockStatement(entry, new ExpressionStatement(new IdentifierExpression("work"))));
        whileLoop.setEmbeddedStatement(new BlockStatement(new IfElseStatement(
            Expression.MYSTERY_OFFSET,
            new IdentifierExpression("found"),
            new BlockStatement(doLoop, new ReturnStatement(Expression.MYSTERY_OFFSET)))));
        method.setBody(new BlockStatement(whileLoop, new ExpressionStatement(new IdentifierExpression("flag")), outerGoto));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        // The code after the loop does what the jump did: the loop is run from its start, and nothing loops back to the top.
        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
        assertFalse(any(method.getDescendantsAndSelf(), ContinueStatement.class::isInstance));
        assertTrue(any(method.getBody().getStatements(), DoWhileStatement.class::isInstance));
    }

    @Test
    public void keepsTheLabelInTheBodyOfADoLoopWhenTheLoopJumpsToIt() {
        final LabelStatement entry = new LabelStatement(Expression.MYSTERY_OFFSET, "L_entry");
        final GotoStatement innerGoto = new GotoStatement(Expression.MYSTERY_OFFSET, "L_entry");
        final DoWhileStatement doLoop = new DoWhileStatement(Expression.MYSTERY_OFFSET);
        final MethodDeclaration method = new MethodDeclaration();

        doLoop.setCondition(new IdentifierExpression("again"));
        doLoop.setEmbeddedStatement(new BlockStatement(entry, new ExpressionStatement(new IdentifierExpression("work")), innerGoto));
        method.setBody(new BlockStatement(doLoop));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertTrue(any(method.getDescendantsAndSelf(), DoWhileStatement.class::isInstance));
        assertSame(doLoop, method.getBody().getStatements().firstOrNullObject());
    }

    @Test
    public void labelsTheWholeSectionWhenStatementsFollowTheJumps() {
        final ExpressionStatement after = new ExpressionStatement(new IdentifierExpression("after"));

        // The section holds its statements directly in the first case, and in a block of their own in the second.
        assertLabelsTheWholeSection(after, new BlockStatement(jumpsFromBothArms()), after);

        final ExpressionStatement stillAfter = new ExpressionStatement(new IdentifierExpression("after"));

        assertLabelsTheWholeSection(stillAfter, new BlockStatement(new BlockStatement(jumpsFromBothArms()), stillAfter));
    }

    private static IfElseStatement jumpsFromBothArms() {
        return new IfElseStatement(
            new IdentifierExpression("flag"),
            new BlockStatement(new GotoStatement(Expression.MYSTERY_OFFSET, "L_next")),
            new BlockStatement(new GotoStatement(Expression.MYSTERY_OFFSET, "L_next")));
    }

    @Test
    public void labelsTheWholeSectionWhenTheIfCannotBeRearranged() {
        final ExpressionStatement after = new ExpressionStatement(new IdentifierExpression("after"));

        assertLabelsTheWholeSection(
            after,
            new IfElseStatement(
                new IdentifierExpression("flag"),
                new BlockStatement(new GotoStatement(Expression.MYSTERY_OFFSET, "L_next"))),
            after);

        final ExpressionStatement afterLoop = new ExpressionStatement(new IdentifierExpression("after"));
        final WhileStatement loop = new WhileStatement(new IdentifierExpression("cond"));

        loop.setEmbeddedStatement(new BlockStatement(new GotoStatement(Expression.MYSTERY_OFFSET, "L_next")));

        assertLabelsTheWholeSection(afterLoop, loop, afterLoop);
    }

    private static void assertLabelsTheWholeSection(final Statement last, final Statement... statements) {
        final SwitchStatement switchStatement = new SwitchStatement(new IdentifierExpression("value"));
        final SwitchSection first = new SwitchSection();
        final SwitchSection next = new SwitchSection();
        final MethodDeclaration method = new MethodDeclaration();

        first.getCaseLabels().add(new CaseLabel());

        for (final Statement statement : statements) {
            first.getStatements().add(statement);
        }

        next.getCaseLabels().add(new CaseLabel());
        next.getStatements().add(new BlockStatement(
            new LabelStatement(Expression.MYSTERY_OFFSET, "L_next"),
            new ReturnStatement(Expression.MYSTERY_OFFSET)));
        switchStatement.getSwitchSections().add(first);
        switchStatement.getSwitchSections().add(next);
        method.setBody(new BlockStatement(switchStatement));

        new BreakTargetRelocation(new DecompilerContext()).run(method);

        assertFalse(any(method.getDescendantsAndSelf(), GotoStatement.class::isInstance));
        assertTrue(any(method.getDescendantsAndSelf(), BreakStatement.class::isInstance));

        final Statement labeled = first.getStatements().firstOrNullObject();

        assertTrue(labeled instanceof LabeledStatement);
        assertTrue(any(labeled.getDescendantsAndSelf(), node -> node == last));
    }
}
