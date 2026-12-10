package com.strobel.expressions;

import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import java.lang.invoke.MethodHandle;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ExpressionStructureCases {
    private ExpressionStructureCases() {}

    public static class ConstructionAndTypeTests {
        public static final class Fixture {
            private final int number;
            private final String text;

            public Fixture() {
                this(0, "");
            }

            public Fixture(final int number) {
                this(number, "single");
            }

            public Fixture(final int number, final String text) {
                this.number = number;
                this.text = text;
            }

            public int getNumber() {
                return number;
            }

            public String getText() {
                return text;
            }
        }

        @Test
        public void preservesConstructorArgumentsAfterTypeBasedResolution() throws Throwable {
            final Type<Fixture> type = Type.of(Fixture.class);
            final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
            final ParameterExpression text = parameter(Types.String, "text");
            final NewExpression creation = makeNew(type, number, text);
            assertEquals(2, creation.getArgumentCount());
            assertSame(number, creation.getArgument(0));
            assertSame(text, creation.getArgument(1));

            final MethodHandle handle = lambda(creation, number, text).compileHandle();
            final Fixture result = (Fixture) handle.invokeExact(42, "value");
            assertEquals(42, result.getNumber());
            assertEquals("value", result.getText());
        }

        @Test
        public void resolvesZeroAndSingleArgumentConstructors() throws Throwable {
            final Type<Fixture> type = Type.of(Fixture.class);
            final MethodHandle empty = lambda(makeNew(type)).compileHandle();
            final Fixture defaultValue = (Fixture) empty.invokeExact();
            assertEquals(0, defaultValue.getNumber());
            assertEquals("", defaultValue.getText());

            final MethodHandle single = lambda(makeNew(type, constant(17))).compileHandle();
            final Fixture supplied = (Fixture) single.invokeExact();
            assertEquals(17, supplied.getNumber());
            assertEquals("single", supplied.getText());
        }

        @Test
        public void updatesConstructorArgumentsWithoutChangingConstructor() throws Throwable {
            final NewExpression original = makeNew(Type.of(Fixture.class), constant(3), constant("old"));
            assertSame(original, original.update(original.getArguments()));
            final ExpressionList<Expression> arguments = new ExpressionList<>(constant(8), constant("new"));
            final NewExpression updated = original.update(arguments);
            assertSame(original.getConstructor(), updated.getConstructor());
            assertSame(arguments.get(0), updated.getArgument(0));
            assertSame(arguments.get(1), updated.getArgument(1));

            final MethodHandle handle = lambda(updated).compileHandle();
            final Fixture result = (Fixture) handle.invokeExact();
            assertEquals(8, result.getNumber());
            assertEquals("new", result.getText());
        }

        @Test
        public void distinguishesExactConstantTypesFromAssignableTypes() throws Throwable {
            final Expression value = constant(Integer.valueOf(7), Types.Number);
            assertBooleanResult(true, typeEqual(value, Types.Integer));
            assertBooleanResult(false, typeEqual(value, Types.Number));
            assertBooleanResult(false, typeEqual(value, Types.Object));
            assertBooleanResult(true, instanceOf(value, Types.Number));
            assertBooleanResult(true, instanceOf(value, Types.Object));
            assertBooleanResult(false, typeEqual(constant(null, Types.Number), Types.Number));
        }

        @Test
        public void agreesWithExactTypeChecksOnParameters() throws Throwable {
            final ParameterExpression number = parameter(Types.Number, "number");
            final MethodHandle handle = lambda(typeEqual(number, Types.Number), number).compileHandle();
            final boolean parameterResult = (boolean) handle.invokeExact((Number) Integer.valueOf(7));
            assertBooleanResult(parameterResult, typeEqual(constant(Integer.valueOf(7), Types.Number), Types.Number));
            assertBooleanResult(true, typeEqual(constant(7), Types.Integer));
            assertBooleanResult(false, typeEqual(constant(7), Types.Number));
            assertBooleanResult(true, typeEqual(constant("text"), Types.String));
            assertBooleanResult(false, typeEqual(constant("text"), Types.Object));
        }

        @Test
        public void rendersTestedTypesRatherThanBooleanResultTypes() {
            final ParameterExpression value = parameter(Types.Object, "value");
            final TypeBinaryExpression assignable = instanceOf(value, Types.String);
            final TypeBinaryExpression exact = typeEqual(value, Types.Number);
            assertSame(PrimitiveTypes.Boolean, assignable.getType());
            assertSame(PrimitiveTypes.Boolean, exact.getType());
            assertTypeView(assignable, ".InstanceOf", Types.String);
            assertTypeView(exact, ".TypeEqual", Types.Number);
        }

        @Test
        public void createsArraysFromIntegralBounds() throws Throwable {
            final ParameterExpression length = parameter(PrimitiveTypes.Long, "length");
            final MethodHandle integers = lambda(newArrayBounds(PrimitiveTypes.Integer, length), length).compileHandle();
            final MethodHandle strings = lambda(newArrayBounds(Types.String, length), length).compileHandle();
            assertArrayEquals(new int[3], (int[]) integers.invokeExact(3L));
            assertArrayEquals(new String[2], (String[]) strings.invokeExact(2L));
            assertArrayEquals(new int[0], (int[]) integers.invokeExact(0L));
        }

        private static void assertTypeView(final TypeBinaryExpression expression, final String operation,
                                           final Type<?> testedType) {
            final String view = expression.getDebugView().replaceAll("\\s+", " ");
            assertTrue(view, view.contains(operation + " " + testedType));
        }

        private static void assertBooleanResult(final boolean expected, final Expression expression) throws Throwable {
            final MethodHandle handle = lambda(expression).compileHandle();
            assertEquals(expected, (boolean) handle.invokeExact());
        }
    }

    public static class ExpressionFactoryContractTests {
        public static final class Fields {
            public static int shared;
            public int value;
        }

        @Test
        public void rejectsInvalidConstantAndParameterTypes() {
            assertThrows(IllegalStateException.class, () -> constant(null, PrimitiveTypes.Integer));
            assertThrows(IllegalStateException.class, () -> constant("text", PrimitiveTypes.Integer));
            assertThrows(IllegalStateException.class, () -> parameter(PrimitiveTypes.Void));
        }

        @Test
        public void rejectsInvalidArrayConstructionAndIndexing() {
            final Expression integer = constant(1);
            final Expression text = constant("text");
            final Expression array = constant(new int[]{1, 2});
            final Expression floating = constant(1.5);
            assertThrows(IllegalStateException.class, () -> newArrayInit(PrimitiveTypes.Void, integer));
            assertThrows(IllegalArgumentException.class, () -> newArrayInit(PrimitiveTypes.Integer, text));
            assertThrows(IllegalStateException.class, () -> newArrayBounds(PrimitiveTypes.Void, integer));
            assertThrows(IllegalStateException.class, () -> newArrayBounds(PrimitiveTypes.Integer, floating));
            assertThrows(IllegalStateException.class, () -> arrayIndex(array, text));
            assertThrows(IllegalStateException.class, () -> arrayIndex(integer, integer));
        }

        @Test
        public void rejectsIncompatibleConditionalBranches() {
            final Expression integer = constant(1);
            final Expression truth = constant(true);
            final Expression text = constant("text");
            assertThrows(IllegalStateException.class, () -> condition(integer, integer, integer));
            assertThrows(IllegalStateException.class, () -> condition(truth, integer, text));
            assertThrows(IllegalStateException.class, () -> condition(integer, text, text, Types.String));
            assertThrows(IllegalStateException.class, () -> condition(truth, integer, text, Types.String));
        }

        @Test
        public void rejectsIncompatibleCatchVariablesAndFilters() {
            final ParameterExpression variable = parameter(Types.String);
            final Type<?> exceptionType = Type.of(Exception.class);
            final Expression body = constant(1);
            final Expression invalidFilter = constant("text");
            assertThrows(IllegalStateException.class, () -> makeCatch(exceptionType, variable, body));
            assertThrows(IllegalStateException.class, () -> makeCatch(exceptionType, body, invalidFilter));
        }

        @Test
        public void rejectsNonVoidContinueTarget() {
            final LabelTarget target = label(PrimitiveTypes.Integer);
            final Expression body = empty();
            assertThrows(IllegalArgumentException.class, () -> loop(body, null, target));
        }

        @Test
        public void rejectsMissingOrExtraneousFieldTargets() {
            final Type<Fields> type = Type.of(Fields.class);
            final ParameterExpression target = parameter(type);
            final FieldInfo instance = type.getField("value");
            final FieldInfo shared = type.getField("shared");
            assertThrows(IllegalStateException.class, () -> field(instance));
            assertThrows(IllegalStateException.class, () -> field(target, shared));
            assertSame(instance, field(target, instance).getMember());
            assertSame(shared, field(shared).getMember());
        }

        @Test
        public void rejectsUnsupportedOperatorKinds() {
            final Expression value = constant(1);
            assertThrows(IllegalStateException.class, () -> makeUnary(ExpressionType.Add, value, PrimitiveTypes.Integer));
            assertThrows(IllegalStateException.class, () -> makeBinary(ExpressionType.Negate, value, value));
        }

        @Test
        public void rejectsInvalidAssignmentsAndUnboxing() {
            final ParameterExpression variable = parameter(PrimitiveTypes.Integer);
            final Expression integer = constant(1);
            final Expression text = constant("text");
            assertThrows(IllegalStateException.class, () -> assign(integer, integer));
            assertThrows(IllegalStateException.class, () -> assign(variable, text));
            assertThrows(IllegalStateException.class, () -> unbox(integer, PrimitiveTypes.Integer));
        }
    }

    /** Expression lists are immutable counterparts of {@link List}, which serves as the oracle here. */
    public static class ExpressionListTests {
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
            // Each is tried with a current element, so the refusal is not for the lack of one.
            final ListIterator<Expression> removing = list.iterator();
            final ListIterator<Expression> adding = list.iterator();
            final ListIterator<Expression> setting = list.iterator();

            removing.next();
            adding.next();
            setting.next();

            assertThrows(IllegalStateException.class, removing::remove);
            assertThrows(IllegalStateException.class, () -> adding.add(D));
            assertThrows(IllegalStateException.class, () -> setting.set(D));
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

    public static class ExpressionVisitorTests extends AbstractExpressionTest {
        private static final class IdentityVisitor extends ExpressionVisitor {
        }

        private static final class ReplaceConstantVisitor extends ExpressionVisitor {
            @Override
            protected Expression visitConstant(final ConstantExpression node) {
                if (Integer.valueOf(7).equals(node.getValue())) {
                    return constant(11);
                }
                return node;
            }
        }

        @Test
        public void preservesUnchangedTreesAndRewritesOnlyAffectedChildren() throws Throwable {
            final ParameterExpression value = variable(PrimitiveTypes.Integer, "value");
            final Expression initialization = assign(value, constant(7));
            final Expression result = add(value, constant(2));
            final BlockExpression original = block(new ParameterExpressionList(value), initialization, result);
            final ExpressionVisitor identity = new IdentityVisitor();
            assertNull(identity.visit((Expression) null));
            assertSame(original, identity.visit(original));
            final BlockExpression rewritten = (BlockExpression) new ReplaceConstantVisitor().visit(original);
            assertNotSame(original, rewritten);
            assertNotSame(initialization, rewritten.getExpression(0));
            assertSame(result, rewritten.getExpression(1));
            assertSame(value, rewritten.getVariables().get(0));
            assertResultEquals(original, 9);
            assertResultEquals(rewritten, 13);
        }

        @Test
        public void rewritesSwitchBranchesWithoutChangingCaseLabels() throws Throwable {
            final SwitchExpression original = makeSwitch(constant(1), constant(0),
                switchCase(constant(7), constant(1)),
                switchCase(constant(5), constant(2)));
            assertSame(original, new IdentityVisitor().visit(original));
            final SwitchExpression rewritten = (SwitchExpression) new ReplaceConstantVisitor().visit(original);
            assertNotSame(original, rewritten);
            assertSame(original.getCases().get(1), rewritten.getCases().get(1));
            assertSame(original.getCases().get(0).getTestValues(), rewritten.getCases().get(0).getTestValues());
            assertResultEquals(original, 7);
            assertResultEquals(rewritten, 11);
        }

        @Test
        public void rewritesInvocationArgumentsAndArrayElements() throws Throwable {
            final ParameterExpression value = parameter(PrimitiveTypes.Integer, "value");
            final LambdaExpression<?> function = lambda(add(value, constant(1)), value);
            final Expression original = invoke(function, constant(7));
            assertSame(original, new IdentityVisitor().visit(original));
            final Expression rewritten = new ReplaceConstantVisitor().visit(original);
            assertResultEquals(original, 8);
            assertResultEquals(rewritten, 12);

            final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(1), constant(7), constant(3));
            assertSame(array, new IdentityVisitor().visit(array));
            final Expression rewrittenArray = new ReplaceConstantVisitor().visit(array);
            assertArrayEquals(new int[]{1, 7, 3}, (int[]) lambda(array).compileHandle().invoke());
            assertArrayEquals(new int[]{1, 11, 3}, (int[]) lambda(rewrittenArray).compileHandle().invoke());
        }

        @Test
        public void rewritesLoopBodiesAndPreservesRuntimeVariables() throws Throwable {
            final ParameterExpression index = variable(PrimitiveTypes.Integer, "index");
            final ParameterExpression total = variable(PrimitiveTypes.Integer, "total");
            final Expression loop = makeFor(index, constant(0), lessThan(index, constant(3)),
                preIncrementAssign(index), addAssign(total, constant(7)));
            final BlockExpression original = block(new ParameterExpressionList(total),
                assign(total, constant(0)), loop, total);
            assertSame(original, new IdentityVisitor().visit(original));
            assertResultEquals(original, 21);
            assertResultEquals(new ReplaceConstantVisitor().visit(original), 33);
            final Expression variables = runtimeVariables(total);
            assertSame(variables, new IdentityVisitor().visit(variables));
            assertSame(variables, new ReplaceConstantVisitor().visit(variables));
        }
    }

    public static class OptimizerTests extends AbstractExpressionTest {
        @Test
        public void foldsBooleanComparisons() throws Throwable {
            for (final boolean left : new boolean[]{false, true}) {
                for (final boolean right : new boolean[]{false, true}) {
                    assertTrue(Optimizer.optimize(equal(constant(left), constant(right))) instanceof ConstantExpression);
                    assertTrue(Optimizer.optimize(notEqual(constant(left), constant(right))) instanceof ConstantExpression);
                    assertResultEquals(Optimizer.optimize(equal(constant(left), constant(right))), left == right);
                    assertResultEquals(Optimizer.optimize(notEqual(constant(left), constant(right))), left != right);
                }
            }
        }

        @Test
        public void simplifiesBooleanComparisonsWithParameters() throws Throwable {
            final ParameterExpression value = parameter(PrimitiveTypes.Boolean, "value");
            for (final boolean literal : new boolean[]{false, true}) {
                assertBooleanComparison(value, equal(value, constant(literal)), literal);
                assertBooleanComparison(value, equal(constant(literal), value), literal);
                assertBooleanComparison(value, notEqual(value, constant(literal)), !literal);
                assertBooleanComparison(value, notEqual(constant(literal), value), !literal);
            }
            assertSame(value, Optimizer.optimize(equal(value, constant(true))));
            assertSame(value, Optimizer.optimize(not(not(value))));
        }

        @Test
        public void reducesNullComparisons() throws Throwable {
            final Expression nil = constant(null, Types.Object);
            final ParameterExpression value = parameter(Types.Object, "value");
            assertResultTrue(Optimizer.optimize(referenceEqual(nil, nil)));
            assertResultFalse(Optimizer.optimize(referenceNotEqual(nil, nil)));
            assertResultTrue(Optimizer.optimize(isNull(nil)));
            assertResultFalse(Optimizer.optimize(isNotNull(nil)));
            assertNullComparison(value, referenceEqual(value, nil), true);
            assertNullComparison(value, referenceEqual(nil, value), true);
            assertNullComparison(value, referenceNotEqual(value, nil), false);
            assertNullComparison(value, referenceNotEqual(nil, value), false);
        }

        @Test
        public void preservesArithmeticAndOptimizesLambdaBody() throws Throwable {
            final Expression arithmetic = add(constant(3), constant(4));
            assertResultEquals(Optimizer.optimize(arithmetic), 7);
            final ParameterExpression value = parameter(PrimitiveTypes.Boolean, "value");
            final LambdaExpression<?> optimized = Optimizer.optimize(lambda(not(not(value)), value));
            assertSame(value, optimized.getBody());
            assertTrue((boolean) optimized.compileHandle().invokeExact(true));
        }

        private static void assertBooleanComparison(final ParameterExpression value,
                                                    final Expression expression,
                                                    final boolean expectedForTrue) throws Throwable {
            final MethodHandle handle = lambda(Optimizer.optimize(expression), value).compileHandle();
            assertEquals(expectedForTrue, (boolean) handle.invokeExact(true));
            assertEquals(!expectedForTrue, (boolean) handle.invokeExact(false));
        }

        private static void assertNullComparison(final ParameterExpression value,
                                                 final Expression expression,
                                                 final boolean expectedForNull) throws Throwable {
            final MethodHandle handle = lambda(Optimizer.optimize(expression), value).compileHandle();
            assertEquals(expectedForNull, (boolean) handle.invokeExact((Object) null));
            assertEquals(!expectedForNull, (boolean) handle.invokeExact((Object) "value"));
        }
    }

    public static class DebugViewTests extends AbstractExpressionTest {
        @Test
        public void rendersTypedConstantsAndEscapedLiterals() {
            assertEquals("null", constant(null, Types.String).getDebugView());
            assertEquals("true", constant(true).getDebugView());
            assertEquals("17", constant(17).getDebugView());
            assertEquals("7b", constant((byte) 7).getDebugView());
            assertEquals("8s", constant((short) 8).getDebugView());
            assertEquals("9L", constant(9L).getDebugView());
            assertEquals("1.5f", constant(1.5f).getDebugView());
            assertEquals("2.5d", constant(2.5d).getDebugView());
            assertEquals("3.25m", constant(new BigDecimal("3.25")).getDebugView());
            assertEquals("'a'", constant('a').getDebugView());
            assertEquals("\"line\\nend\"", constant("line\nend").getDebugView());
            assertEquals("java.lang.String.class", constant(String.class).getDebugView());
        }

        @Test
        public void rendersPrimitiveAndReferenceArrayConstants() {
            assertContains(constant(new boolean[]{true, false}).getDebugView(), "[true, false]");
            assertContains(constant(new byte[]{1, 2}).getDebugView(), "[1, 2]");
            assertContains(constant(new short[]{3, 4}).getDebugView(), "[3, 4]");
            assertContains(constant(new int[]{7, 8, 9}).getDebugView(), "[7, 8, 9]");
            assertContains(constant(new long[]{5L, 6L}).getDebugView(), "[5, 6]");
            assertContains(constant(new char[]{'a', 'b'}).getDebugView(), "[a, b]");
            assertContains(constant(new float[]{1.5f, 2.5f}).getDebugView(), "[1.5, 2.5]");
            assertContains(constant(new double[]{3.5d, 4.5d}).getDebugView(), "[3.5, 4.5]");
            assertContains(constant(new String[]{"first", "second"}).getDebugView(), "[first, second]");
        }

        @Test
        public void rendersOperatorsWithPrecedenceAndNamedParameters() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Integer, "left value");
            final ParameterExpression right = parameter(PrimitiveTypes.Integer, "right");
            final Expression expression = multiply(add(left, constant(2)), subtract(right, constant(1)));
            assertEquals("($'left value' + 2) * ($right - 1)", expression.getDebugView());
            final MethodHandle handle = lambda(expression, left, right).compileHandle();
            assertEquals(20, (int) handle.invokeExact(3, 5));
            assertEquals(-12, (int) handle.invokeExact(-5, 5));
            final ParameterExpression flag = parameter(PrimitiveTypes.Boolean, "flag");
            assertContains(andAlso(flag, greaterThan(left, right)).getDebugView(), "&&", ">");
            assertContains(orElse(flag, lessThanOrEqual(left, right)).getDebugView(), "||", "<=");
            assertContains(notEqual(left, right).getDebugView(), "!=");
            assertContains(greaterThanOrEqual(left, right).getDebugView(), ">=");
        }

        @Test
        public void rendersAndExecutesSwitchCases() throws Throwable {
            final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
            final Expression expression = makeSwitch(number, constant("other"),
                switchCase(constant("small"), constant(1), constant(2)),
                switchCase(constant("large"), constant(100)));
            final String view = expression.getDebugView();
            assertContains(view, ".Switch", "$number", ".Case (1):", ".Case (2):",
                ".Case (100):", ".Default:", "\"small\"", "\"large\"", "\"other\"");
            final MethodHandle handle = lambda(expression, number).compileHandle();
            assertEquals("small", (String) handle.invokeExact(1));
            assertEquals("small", (String) handle.invokeExact(2));
            assertEquals("large", (String) handle.invokeExact(100));
            assertEquals("other", (String) handle.invokeExact(0));
        }

        @Test
        public void rendersAndExecutesForAndForEachLoops() throws Throwable {
            final ParameterExpression index = variable(PrimitiveTypes.Integer, "index");
            final ParameterExpression total = variable(PrimitiveTypes.Integer, "total");
            final Expression forLoop = makeFor(index, constant(1), lessThanOrEqual(index, constant(4)),
                preIncrementAssign(index), addAssign(total, index));
            assertContains(forLoop.getDebugView(), ".For", "$index = 1", "$index <= 4", "++", "$total +=");
            assertResultEquals(block(new ParameterExpressionList(total),
                assign(total, constant(0)), forLoop, total), 10);

            final ParameterExpression item = variable(PrimitiveTypes.Integer, "item");
            final Expression forEachLoop = forEach(item, constant(new int[]{2, 3, 5}), addAssign(total, item));
            assertContains(forEachLoop.getDebugView(), ".ForEach", "$item in", "$total +=");
            assertResultEquals(block(new ParameterExpressionList(total),
                assign(total, constant(0)), forEachLoop, total), 10);
        }

        @Test
        public void rendersAndExecutesTryCatchFinally() throws Throwable {
            final ParameterExpression divisor = parameter(PrimitiveTypes.Integer, "divisor");
            final ParameterExpression exception = variable(Type.of(ArithmeticException.class), "failure");
            final Expression expression = tryCatchFinally(divide(constant(12), divisor), empty(),
                makeCatch(exception, constant(-1)));
            assertContains(expression.getDebugView(), ".Try", "/", ".Catch", "ArithmeticException", "$failure", ".Finally");
            final MethodHandle handle = lambda(expression, divisor).compileHandle();
            assertEquals(4, (int) handle.invokeExact(3));
            assertEquals(-1, (int) handle.invokeExact(0));
        }

        @Test
        public void rendersAndExecutesConcatenationAndArrays() throws Throwable {
            final Expression concatenation = concat(constant("answer="), constant(42), constant("!"));
            assertContains(concatenation.getDebugView(), "\"answer=\"", "+", "42", "\"!\"");
            assertResultEquals(concatenation, "answer=42!");
            final Expression array = newArrayInit(PrimitiveTypes.Integer, constant(3), constant(5), constant(8));
            assertContains(array.getDebugView(), ".NewArray", "3", "5", "8");
            assertArrayEquals(new int[]{3, 5, 8}, (int[]) lambda(array).compileHandle().invoke());
            final Expression index = arrayIndex(array, constant(1));
            assertContains(index.getDebugView(), "[1]");
            assertResultEquals(index, 5);
        }

        private static void assertContains(final String view, final String... fragments) {
            for (final String fragment : fragments) {
                assertTrue("Missing " + fragment + " in " + view, view.contains(fragment));
            }
        }
    }
}
