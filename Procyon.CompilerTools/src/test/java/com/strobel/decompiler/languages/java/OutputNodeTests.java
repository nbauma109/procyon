package com.strobel.decompiler.languages.java;

import com.strobel.decompiler.ast.AstCode;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.BytecodeConstant;
import com.strobel.decompiler.languages.java.ast.EmptyStatement;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.GotoStatement;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.InlinedBytecodeExpression;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import org.junit.Test;

import static org.junit.Assert.*;

public class OutputNodeTests {
    @Test
    public void printsStatementsWhichAreNotJava() {
        assertEquals(";", new EmptyStatement().getText().trim());
        assertEquals("goto done;", new GotoStatement(Expression.MYSTERY_OFFSET, "done").getText().trim());
    }

    @Test
    public void printsTheConstantsOfInlinedBytecode() {
        assertEquals("5", text(new BytecodeConstant(5)));
        assertEquals("\"text\"", text(new BytecodeConstant("text")));
        assertEquals("name", text(new BytecodeConstant(new IdentifierExpression("name"))));
    }

    @Test
    public void printsInlinedBytecodeWithItsOperands() {
        final String bare = text(new InlinedBytecodeExpression(Expression.MYSTERY_OFFSET, AstCode.Nop));
        final String operands = text(new InlinedBytecodeExpression(
            Expression.MYSTERY_OFFSET, AstCode.Add, new PrimitiveExpression(1), new PrimitiveExpression(2)));

        assertTrue(bare, bare.startsWith(AstCode.Nop.getName()));
        assertFalse(bare, bare.contains("("));
        assertTrue(operands, operands.startsWith(AstCode.Add.getName() + '('));
        assertTrue(operands, operands.contains("1") && operands.contains("2"));
    }

    @Test
    public void escapesWhatCannotBeWrittenInASourceFile() {
        assertEquals("plain text", JavaOutputVisitor.escapeUnicode("plain text"));
        assertEquals("", JavaOutputVisitor.escapeUnicode(""));
        assertEquals("caf\\u00e9", JavaOutputVisitor.escapeUnicode("café"));
        assertEquals("tab\\u0009and\\u000anewline", JavaOutputVisitor.escapeUnicode("tab\tand\nnewline"));
        assertEquals("keeps spaces", JavaOutputVisitor.escapeUnicode("keeps spaces"));
        assertEquals("\\ud83d\\ude00", JavaOutputVisitor.escapeUnicode("😀"));
        // A no-break space is not whitespace to Java, so it is written as it is.
        assertEquals("a" + (char) 0xa0 + "b", JavaOutputVisitor.escapeUnicode("a" + (char) 0xa0 + "b"));
    }

    private static String text(final AstNode node) {
        return node.getText().trim();
    }
}
