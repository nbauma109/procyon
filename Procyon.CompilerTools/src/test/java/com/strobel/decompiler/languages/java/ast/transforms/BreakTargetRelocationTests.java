package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.BreakStatement;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import com.strobel.decompiler.languages.java.ast.SwitchStatement;
import com.strobel.decompiler.languages.java.ast.WhileStatement;
import org.junit.Test;

import static org.junit.Assert.assertSame;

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
}
