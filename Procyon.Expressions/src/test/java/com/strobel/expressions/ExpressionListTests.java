package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;

import static org.junit.Assert.*;

/** Expression lists are immutable counterparts of {@link List}, which serves as the oracle here. */
public class ExpressionListTests {
    private static final Expression A = Expression.constant("a");
    private static final Expression B = Expression.constant("b");
    private static final Expression C = Expression.constant("c");
    private static final Expression D = Expression.constant("d");

    @Test
    public void addsAndRemovesLikeAList() {
        final ExpressionList<Expression> list = new ExpressionList<>(A, B);
        final ExpressionList<Expression> other = new ExpressionList<>(C, D);

        assertElements(list.add(C), A, B, C);
        assertElements(list.add(1, C), A, C, B);
        assertElements(list.addAll(C, D), A, B, C, D);
        assertElements(list.addAll(other), A, B, C, D);
        assertElements(list.addAll(1, C, D), A, C, D, B);
        assertElements(list.addAll(0, other), C, D, A, B);
        assertElements(list.remove(A), B);
        assertElements(list.remove(1), A);
        assertElements(list.remove(C), A, B);
        assertElements(list.replace(0, D), D, B);
        assertElements(list.addAll(), A, B);
        assertElements(list.addAll(ExpressionList.empty()), A, B);
        assertElements(list.addAll(0, ExpressionList.empty()), A, B);
        assertElements(new ExpressionList<>(A).remove(A));
        assertElements(list, A, B);
    }

    @Test
    public void removesAndRetainsSeveralElements() {
        final ExpressionList<Expression> list = new ExpressionList<>(A, B, C, B, D);

        // Removal takes away one occurrence for each element given.
        assertElements(list.removeAll(B, D), A, C, B);
        assertElements(list.removeAll(new ExpressionList<>(A, C)), B, B, D);
        assertElements(list.retainAll(D, B), B, B, D);
        assertElements(list.retainAll(new ExpressionList<>(C, A)), A, C);
        assertElements(list.retainAll(ExpressionList.<Expression>empty()));
        assertElements(list.removeAll(ExpressionList.<Expression>empty()), A, B, C, B, D);
    }

    @Test
    public void readsTheLogicalContentsOfAListItIsGiven() {
        // The list of a block is virtual: its elements are not held in an array of its own.
        @SuppressWarnings("unchecked")
        final ExpressionList<Expression> blockElements = (ExpressionList<Expression>) Expression.block(A, B).getExpressions();

        assertElements(new ExpressionList<>(A, C).retainAll(blockElements), A);
        assertElements(new ExpressionList<>(A, B, C).removeAll(blockElements), C);
        assertElements(new ExpressionList<>(C).addAll(blockElements), C, A, B);
        assertElements(new ExpressionList<>(C).addAll(0, blockElements), A, B, C);
    }

    @Test
    public void finds() {
        final ExpressionList<Expression> list = new ExpressionList<>(A, B, A);

        assertTrue(list.contains(B));
        assertFalse(list.contains(C));
        assertEquals(0, list.indexOf(A));
        assertEquals(2, list.lastIndexOf(A));
        assertElements(list.getRange(1, 3), B, A);
        assertArrayEquals(new Object[] { A, B, A }, list.toArray());
        assertArrayEquals(new Object[] { A, B, A }, list.toArray(new Expression[0]));
        assertEquals(0, ExpressionList.empty().toArray().length);
    }

    @Test
    public void iteratesInBothDirections() {
        final ExpressionList<Expression> list = new ExpressionList<>(A, B, C);
        final List<Expression> oracle = Arrays.asList(A, B, C);

        for (int start = 0; start <= oracle.size(); start++) {
            final ListIterator<Expression> expected = oracle.listIterator(start);
            final ListIterator<Expression> actual = list.iterator(start);
            final List<Boolean> moves = new ArrayList<>(Arrays.asList(true, true, false, false, false, false, true));

            for (final boolean forward : moves) {
                assertEquals(expected.hasNext(), actual.hasNext());
                assertEquals(expected.hasPrevious(), actual.hasPrevious());
                assertEquals(expected.nextIndex(), actual.nextIndex());
                assertEquals(expected.previousIndex(), actual.previousIndex());

                if (forward && expected.hasNext()) {
                    assertSame(expected.next(), actual.next());
                }
                else if (!forward && expected.hasPrevious()) {
                    assertSame(expected.previous(), actual.previous());
                }
            }
        }

        final ListIterator<Expression> iterator = list.iterator();

        assertThrows(NoSuchElementException.class, iterator::previous);
        assertThrows(NoSuchElementException.class, list.iterator(3)::next);
        // The library reports changes to its unmodifiable collections as illegal states.
        assertThrows(IllegalStateException.class, iterator::remove);
        assertThrows(IllegalStateException.class, () -> iterator.add(D));
        assertThrows(IllegalStateException.class, () -> iterator.set(D));
    }

    @Test
    public void keepsTheKindOfAParameterList() {
        final ParameterExpression x = Expression.parameter(PrimitiveTypes.Integer, "x");
        final ParameterExpression y = Expression.parameter(PrimitiveTypes.Long, "y");
        final ParameterExpressionList list = new ParameterExpressionList(x, y);

        assertSame(y, list.get("y"));
        assertThrows(IllegalArgumentException.class, () -> list.get("z"));
        assertEquals(0, new ParameterExpressionList(x).remove(x).size());
        assertEquals(1, list.remove(x).size());
        assertEquals(1, list.remove(1).size());
        assertEquals(3, list.add(x).size());
        assertEquals(3, list.add(0, y).size());
        assertEquals(4, list.addAll(list).size());
        assertEquals(4, list.addAll(1, list).size());
        assertEquals(0, list.removeAll(list).size());
        assertEquals(2, list.retainAll(list).size());
        assertSame(y, list.replace(0, y).get(0));
        assertSame(y, list.getRange(1, 2).get(0));
        assertEquals("[int, long]", list.getParameterTypes().toString().replace("TypeList", ""));
    }

    private static void assertElements(final ExpressionList<?> actual, final Expression... expected) {
        final List<Expression> elements = new ArrayList<>();

        for (final Expression element : actual) {
            elements.add(element);
        }

        assertEquals(Arrays.asList(expected), elements);
        assertEquals(expected.length, actual.size());
        assertEquals(expected.length == 0, actual.isEmpty());
    }
}
