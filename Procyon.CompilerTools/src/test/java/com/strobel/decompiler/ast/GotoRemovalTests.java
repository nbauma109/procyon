package com.strobel.decompiler.ast;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** How code which follows a loop, and labels which start a try block, are moved to where Java can express them. */
public class GotoRemovalTests {
    private final Label exit = new Label("exit");
    private final Label after = new Label("after");
    private final Variable variable = new Variable();

    @Test
    public void movesTheExitOfALoopToItsOnlyJump() {
        final Expression store = store();
        final Loop loop = loop(store(), jump(exit));
        final Block method = around(loop, exit, store);

        new GotoRemoval().removeGotos(method);

        assertFalse(method.getSelfAndChildrenRecursive(Label.class).contains(exit));
        assertTrue(loop.getBody().getBody().contains(store));
    }

    @Test
    public void movesAnExitWhichReturnsWithoutAJumpAfterIt() {
        final Expression result = returnValue();
        final Loop loop = loop(store(), jump(exit));
        final Block method = around(loop, exit, store(), result);

        new GotoRemoval().removeGotos(method);

        assertSame(result, loop.getBody().getBody().get(loop.getBody().getBody().size() - 1));
    }

    @Test
    public void keepsAnExitWhichTwoJumpsReach() {
        final Block method = around(loop(sometimes(jump(exit)), sometimes(jump(exit)), store()), exit, store(), returnValue());

        new GotoRemoval().removeGotos(method);

        assertTrue(method.getSelfAndChildrenRecursive(Label.class).contains(exit));
    }

    @Test
    public void keepsAnExitWhichLeavesWhatEnclosesIt() {
        final Block method = around(loop(store(), jump(exit)), exit, new Expression(AstCode.LoopContinue, null, 0));

        new GotoRemoval().removeGotos(method);

        assertTrue(method.getSelfAndChildrenRecursive(Label.class).contains(exit));
    }

    @Test
    public void keepsAnExitWhoseJumpIsUnderATryBlock() {
        final Block method = around(loop(protect(store(), jump(exit)), store()), exit, store(), returnValue());

        new GotoRemoval().removeGotos(method);

        assertTrue(method.getSelfAndChildrenRecursive(Label.class).contains(exit));
    }

    @Test
    public void movesTheLabelOfALoopWhichStartsATryBlockInFrontOfIt() {
        final TryCatchBlock tryCatch = protect(loop(exit, store()));
        final Block method = new Block(jump(exit), store(), tryCatch);

        new GotoRemoval().removeGotos(method);

        assertFalse(tryCatch.getSelfAndChildrenRecursive(Label.class).contains(exit));
    }

    @Test
    public void keepsTheLabelOfATryBlockWhichItJumpsToItself() {
        final TryCatchBlock tryCatch = protect(exit, store(), jump(exit));
        final Block method = new Block(jump(exit), store(), tryCatch);

        new GotoRemoval().removeGotos(method);

        assertEquals(1, tryCatch.getSelfAndChildrenRecursive(Label.class).size());
    }

    private Block around(final Loop loop, final Label label, final Node... exitCode) {
        final Block inner = new Block(loop, jump(after), label);

        for (final Node node : exitCode) {
            inner.getBody().add(node);
        }

        return new Block(protect(inner.getBody().toArray(new Node[0])), after, store(), returnValue());
    }

    private static Loop loop(final Node... body) {
        final Loop loop = new Loop();
        loop.setBody(new Block(body));
        return loop;
    }

    private static TryCatchBlock protect(final Node... body) {
        final TryCatchBlock tryCatch = new TryCatchBlock();
        tryCatch.setTryBlock(new Block(body));
        return tryCatch;
    }

    private Condition sometimes(final Node... body) {
        final Condition condition = new Condition();
        condition.setCondition(new Expression(AstCode.Load, variable, 0));
        condition.setTrueBlock(new Block(body));
        condition.setFalseBlock(new Block());
        return condition;
    }

    private Expression store() {
        return new Expression(AstCode.Store, variable, 0, new Expression(AstCode.LdC, 1, 0));
    }

    private static Expression jump(final Label target) {
        return new Expression(AstCode.Goto, target, 0);
    }

    private static Expression returnValue() {
        return new Expression(AstCode.Return, null, 0);
    }
}
