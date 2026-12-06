package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import com.strobel.reflection.emit.SwitchOptions;
import org.junit.Test;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** Blocks of every size and expressions of the caller's own kind have to evaluate and rewrite alike. */
public class BlockAndExtensionTests {
    /** Adds a hundred to every integer constant. */
    private static final class Raiser extends ExpressionVisitor {
        @Override
        protected Expression visitConstant(final ConstantExpression node) {
            if (node.getValue() instanceof Integer) {
                return constant((Integer) node.getValue() + 100);
            }
            return node;
        }
    }

    /** An expression which only exists in terms of others. */
    private static final class Twice extends Expression {
        private final Expression operand;
        private final Expression reduced;

        private Twice(final Expression operand) {
            this.operand = operand;
            this.reduced = null;
        }

        private Twice(final Expression operand, final Expression reduced) {
            this.operand = operand;
            this.reduced = reduced;
        }

        @Override
        public ExpressionType getNodeType() {
            return ExpressionType.Extension;
        }

        @Override
        public Type<?> getType() {
            return operand.getType();
        }

        @Override
        public boolean canReduce() {
            return true;
        }

        @Override
        public Expression reduce() {
            return reduced != null ? reduced : add(operand, operand);
        }
    }

    @Test
    public void blocksOfEverySizeEvaluateToTheirLastExpression() throws Throwable {
        for (int size = 1; size <= 7; size++) {
            final Expression[] expressions = new Expression[size];

            for (int i = 0; i < size; i++) {
                expressions[i] = constant(i + 1);
            }

            final BlockExpression block = block(expressions);

            final ExpressionList<Expression> contents = contents(block);

            assertEquals(size, block.getExpressionCount());
            assertSame(expressions[size - 1], block.getResult());

            for (int i = 0; i < size; i++) {
                assertSame(expressions[i], block.getExpression(i));
                assertSame(expressions[i], contents.get(i));
                assertEquals(i, contents.indexOf(expressions[i]));
                assertEquals(i, contents.lastIndexOf(expressions[i]));
            }

            assertEquals(-1, contents.indexOf(constant(0)));
            assertEquals(-1, contents.lastIndexOf(constant(0)));
            assertEquals(size, contents.toArray().length);
            assertEquals(size, evaluate(block));

            final Expression raised = new Raiser().visit(block);

            assertNotSame(block, raised);
            assertEquals(size + 100, evaluate(raised));
            assertEquals(size, evaluate(block));
        }
    }

    @Test
    public void everyBlockOverloadDeclaresItsVariables() throws Throwable {
        final ParameterExpression x = variable(PrimitiveTypes.Integer, "x");
        final Expression store = assign(x, constant(4));
        final ParameterExpression[] array = { x };
        final ParameterExpressionList list = new ParameterExpressionList(x);

        final BlockExpression[] blocks = {
            block(array, store, x),
            block(list, store, x),
            block(list, pair(store, x)),
            block(PrimitiveTypes.Integer, array, store, x),
            block(PrimitiveTypes.Integer, list, store, x),
            block(PrimitiveTypes.Integer, list, pair(store, x))
        };

        for (final BlockExpression block : blocks) {
            assertEquals(1, block.getVariables().size());
            assertSame(x, block.getVariables().get(0));
            assertEquals(4, evaluate(block));
            assertEquals(104, evaluate(new Raiser().visit(block)));
        }

        assertEquals(2, evaluate(block(pair(constant(1), constant(2)))));
        assertEquals(2, evaluate(block(PrimitiveTypes.Integer, constant(1), constant(2))));
        assertEquals(2, evaluate(block(PrimitiveTypes.Integer, pair(constant(1), constant(2)))));

        final Expression discarded = block(PrimitiveTypes.Void, constant(1), constant(2));

        assertSame(PrimitiveTypes.Void, discarded.getType());
        lambda(discarded).compileHandle().invoke();
        lambda(new Raiser().visit(discarded)).compileHandle().invoke();
    }

    @Test
    public void expressionsOfTheCallerAreReducedBeforeCompiling() throws Throwable {
        final Expression twice = new Twice(constant(21));
        final Expression reduced = twice.reduceExtensions();

        assertEquals(ExpressionType.Add, reduced.getNodeType());
        assertEquals(42, evaluate(reduced));
        assertEquals(42, evaluate(twice));
        assertEquals(84, evaluate(new Twice(twice).reduceExtensions()));
        assertSame(reduced, reduced.reduceExtensions());
        assertThrows(IllegalStateException.class, reduced::reduceAndCheck);

        final Twice unchanging = new Twice(constant(1));
        final Twice stuck = new Twice(constant(1), unchanging);
        final Twice mistyped = new Twice(constant(1), constant("one"));

        assertSame(unchanging, stuck.reduceAndCheck());
        assertThrows(IllegalStateException.class, mistyped::reduceAndCheck);
    }

    @Test
    public void jumpsMadeFromTheirPartsReachTheirTargets() throws Throwable {
        final LabelTarget valued = label(PrimitiveTypes.Integer);
        final Expression[] jumps = {
            makeReturn(valued, constant(1)),
            makeReturn(valued, constant(1), PrimitiveTypes.Void),
            makeGoto(valued, constant(1)),
            makeGoto(valued, constant(1), PrimitiveTypes.Void),
            makeGoto(GotoExpressionKind.Goto, valued, constant(1), PrimitiveTypes.Void)
        };

        for (final Expression jump : jumps) {
            assertEquals(1, evaluate(block(jump, label(valued, constant(2)))));
        }

        final LabelTarget bare = label();
        final ParameterExpression x = variable(PrimitiveTypes.Integer, "x");

        for (final Expression jump : new Expression[] {
            makeReturn(bare), makeReturn(bare, PrimitiveTypes.Void),
            makeGoto(bare), makeGoto(bare, PrimitiveTypes.Void) }) {

            assertEquals(5, evaluate(block(new ParameterExpression[] { x },
                                           assign(x, constant(5)), jump, assign(x, constant(6)), label(bare), x)));
        }
    }

    @Test
    public void switchesMadeFromTheirPartsChooseTheSameCase() throws Throwable {
        final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
        final ParameterExpression result = variable(PrimitiveTypes.Integer, "result");
        final SwitchCase one = switchCase(assign(result, constant(10)), constant(1));
        final SwitchCase two = switchCase(assign(result, constant(20)), constant(2));
        final Expression otherwise = assign(result, constant(-1));
        final List<Expression> switches = new ArrayList<>();

        switches.add(makeSwitch(key, otherwise, one, two));
        switches.add(makeSwitch(key, SwitchOptions.PreferLookup, otherwise, one, two));
        switches.add(makeSwitch(key, otherwise, (MethodInfo) null, one, two));
        switches.add(makeSwitch(key, SwitchOptions.PreferTable, otherwise, (MethodInfo) null, one, two));
        switches.add(makeSwitch(PrimitiveTypes.Integer, key, otherwise, one, two));

        for (final Expression choice : switches) {
            final MethodHandle handle = lambda(block(new ParameterExpression[] { result }, choice, result), key)
                .compileHandle();

            assertEquals(10, (int) handle.invoke(1));
            assertEquals(20, (int) handle.invoke(2));
            assertEquals(-1, (int) handle.invoke(3));
        }

        // Without a default, the cases cannot produce a value.
        final SwitchCase first = switchCase(block(PrimitiveTypes.Void, assign(result, constant(10)), empty()), constant(1));
        final SwitchCase second = switchCase(block(PrimitiveTypes.Void, assign(result, constant(20)), empty()), constant(2));

        for (final Expression choice : new Expression[] {
            makeSwitch(key, first, second), makeSwitch(key, SwitchOptions.Default, first, second) }) {

            final MethodHandle handle = lambda(
                block(new ParameterExpression[] { result }, assign(result, constant(0)), choice, result), key
            ).compileHandle();

            assertEquals(20, (int) handle.invoke(2));
            assertEquals(0, (int) handle.invoke(3));
        }
    }

    @Test
    public void boxingAndMethodBasedConversionsKeepTheValue() throws Throwable {
        final Expression boxed = box(constant(7));
        final Expression text = constant("text");

        assertSame(Types.Integer, boxed.getType());
        assertSame(text, box(text));
        assertEquals(7, evaluate(boxed));
        assertEquals(7, evaluate(unbox(boxed)));
        assertEquals(7, evaluate(convert(boxed, PrimitiveTypes.Integer, Types.Integer.getMethod("intValue"))));

        final MethodInfo intValue = Types.Integer.getMethod("intValue");

        assertThrows(RuntimeException.class, () -> convert(boxed, Types.String, intValue));
    }

    @SuppressWarnings("unchecked")
    private static ExpressionList<Expression> contents(final BlockExpression block) {
        return (ExpressionList<Expression>) block.getExpressions();
    }

    private static ExpressionList<Expression> pair(final Expression first, final Expression second) {
        return new ExpressionList<>(first, second);
    }

    private static Object evaluate(final Expression expression) throws Throwable {
        return lambda(expression).compileHandle().invokeWithArguments();
    }
}
