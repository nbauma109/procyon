package com.strobel.decompiler.languages.java;

import com.strobel.decompiler.PlainTextOutput;
import com.strobel.decompiler.languages.java.ast.Comment;
import com.strobel.decompiler.languages.java.ast.CommentType;
import com.strobel.decompiler.languages.java.ast.CompilationUnit;
import com.strobel.decompiler.languages.java.ast.IntersectionType;
import com.strobel.decompiler.languages.java.ast.Roles;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CommentFormattingTests {
    private static String write(final CommentType type, final String... lines) {
        final PlainTextOutput output = new PlainTextOutput();
        final TextOutputFormatter formatter = new TextOutputFormatter(output, TextOutputFormatter.LineNumberMode.WITHOUT_DEBUG_LINE_NUMBERS);
        final CompilationUnit unit = new CompilationUnit();

        for (final String line : lines) {
            unit.addChild(new Comment(line, type), Roles.COMMENT);
        }

        formatter.startNode(unit);

        for (final Comment comment : unit.getChildrenByRole(Roles.COMMENT).toArray(new Comment[0])) {
            formatter.startNode(comment);
            formatter.writeComment(type, comment.getContent());
            formatter.endNode(comment);
        }

        formatter.endNode(unit);

        return output.toString().replace("\r\n", "\n");
    }

    @Test
    public void writesSingleAndMultiLineComments() {
        assertEquals("//one\n", write(CommentType.SingleLine, "one"));
        assertEquals("/*two*/", write(CommentType.MultiLine, "two"));
    }

    @Test
    public void foldsDocumentationCommentsWhichSpanLines() {
        final String text = write(CommentType.Documentation, "first line", "second line");

        assertTrue(text, text.startsWith("/**\n * first line\n * second line\n */"));
    }

    @Test
    public void writesAnOneLineDocumentationComment() {
        assertEquals("/**\n * only line\n */\n", write(CommentType.Documentation, "only line"));
    }

    @Test
    public void describesIntersectionTypes() {
        final SimpleType base = new SimpleType("Base");
        final SimpleType first = new SimpleType("First");
        final SimpleType second = new SimpleType("Second");

        assertEquals("Base & First & Second", new IntersectionType(base, first, second).toString());
        assertEquals("First", new IntersectionType(new SimpleType("First")).toString());
    }
}
