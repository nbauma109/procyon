package com.strobel.decompiler.languages.java.ast;

import com.strobel.decompiler.languages.Region;
import com.strobel.decompiler.languages.TextLocation;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class TreeOperationTests {
    @Test
    public void insertsSeveralChildrenInTheOrderGiven() {
        final BlockStatement block = new BlockStatement();
        final Statement first = labelled("first");
        final Statement last = labelled("last");

        block.getStatements().add(first);
        block.getStatements().add(last);

        block.insertChildrenBefore(last, BlockStatement.STATEMENT_ROLE, labelled("a"), labelled("b"));
        block.insertChildrenAfter(first, BlockStatement.STATEMENT_ROLE, labelled("c"), labelled("d"));
        block.insertChildrenAfter(null, BlockStatement.STATEMENT_ROLE, labelled("e"), labelled("f"));
        block.insertChildrenAfter(last, BlockStatement.STATEMENT_ROLE, labelled("g"));

        assertEquals("[e, f, first, c, d, a, b, last, g]", labels(block).toString());
    }

    @Test
    public void walksToTheNodesAroundANestedOne() {
        final BlockStatement outer = new BlockStatement();
        final BlockStatement inner = new BlockStatement();
        final Statement before = labelled("before");
        final Statement nested = labelled("nested");
        final Statement after = labelled("after");

        inner.getStatements().add(nested);
        outer.getStatements().add(before);
        outer.getStatements().add(inner);
        outer.getStatements().add(after);

        assertSame(before, inner.getPreviousSibling());
        assertSame(after, inner.getNextSibling());
        assertNull(outer.getPreviousNode());
        assertNull(outer.getNextNode());
        assertNotNull(nested.getPreviousNode());
        assertNotNull(nested.getNextNode());
    }

    @Test
    public void measuresRegionsByLineAndColumn() {
        final Region region = new Region("File.java", new TextLocation(2, 5), new TextLocation(4, 3));
        final Region open = new Region(2, -1, 5, -1);

        for (int line = 1; line <= 5; line++) {
            for (int column = 1; column <= 7; column++) {
                final boolean afterStart = line > 2 || line == 2 && column >= 5;

                assertEquals(line + ":" + column,
                             afterStart && (line < 4 || line == 4 && column <= 3),
                             region.isInside(line, column));
                assertEquals(line + ":" + column, afterStart, open.isInside(line, column));
                assertFalse(Region.EMPTY.isInside(line, column));
            }
        }

        assertTrue(region.IsInside(new TextLocation(3, 1)));
        assertFalse(region.IsInside(null));
        assertTrue(Region.EMPTY.isEmpty());
        assertFalse(region.isEmpty());

        final Region same = new Region("File.java", 2, 4, 5, 3);

        assertEquals(region, same);
        assertEquals(region.hashCode(), same.hashCode());
        assertNotEquals(region, new Region(2, 4, 5, 3));
        assertNotEquals(region, new Region("File.java", 2, 4, 5, 4));
        assertEquals("File.java", region.getFileName());
        assertEquals(2, region.getBeginLine());
        assertEquals(4, region.getEndLine());
        assertEquals(5, region.getBeginColumn());
        assertEquals(3, region.getEndColumn());
        assertTrue(region.toString(), region.toString().contains("File.java"));
        assertEquals(new Region(null, null), new Region(TextLocation.EMPTY, TextLocation.EMPTY));
    }

    private static Statement labelled(final String label) {
        return new LabelStatement(Expression.MYSTERY_OFFSET, label);
    }

    private static List<String> labels(final BlockStatement block) {
        final List<String> labels = new ArrayList<>();

        for (final Statement statement : block.getStatements()) {
            labels.add(((LabelStatement) statement).getLabel());
        }

        return labels;
    }
}
