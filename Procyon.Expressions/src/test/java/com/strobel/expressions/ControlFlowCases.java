package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import com.strobel.reflection.emit.SwitchOptions;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ControlFlowCases {
    private ControlFlowCases() {}

    /** A comparison decides a branch exactly as the Java comparison does, whatever the types and values compared. */
    public static class BranchContextTests {
        private static final ExpressionType[] COMPARISONS = {
            ExpressionType.LessThan, ExpressionType.LessThanOrEqual, ExpressionType.GreaterThan,
            ExpressionType.GreaterThanOrEqual, ExpressionType.Equal, ExpressionType.NotEqual
        };

        private static final double[] VALUES = { -2.5, 0, 1, 7, Double.NaN, Double.POSITIVE_INFINITY };

        @Test
        public void comparisonsDecideConditionalsLikeJava() throws Throwable {
            final Type<?>[] types = {
                PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Double
            };
            final List<String> failures = new ArrayList<>();

            for (final Type<?> type : types) {
                final ParameterExpression left = parameter(type, "left");
                final ParameterExpression right = parameter(type, "right");

                for (final ExpressionType operator : COMPARISONS) {
                    final Expression test = makeBinary(operator, left, right);
                    final MethodHandle conditional = lambda(condition(test, constant(1), constant(0)), left, right)
                        .compileHandle();
                    final MethodHandle negated = lambda(condition(not(test), constant(1), constant(0)), left, right)
                        .compileHandle();
                    final MethodHandle both = lambda(
                        condition(andAlso(test, test), constant(1), constant(0)), left, right).compileHandle();
                    final MethodHandle either = lambda(
                        condition(orElse(test, not(test)), constant(1), constant(0)), left, right).compileHandle();

                    for (final double a : VALUES) {
                        for (final double b : VALUES) {
                            final boolean expected = compare(operator, a, b, type);
                            final Object[] arguments = { convert(type, a), convert(type, b) };

                            check(failures, type, operator, a, b, "condition", expected ? 1 : 0,
                                  (int) conditional.invokeWithArguments(arguments));
                            check(failures, type, operator, a, b, "not", expected ? 0 : 1,
                                  (int) negated.invokeWithArguments(arguments));
                            check(failures, type, operator, a, b, "andAlso", expected ? 1 : 0,
                                  (int) both.invokeWithArguments(arguments));
                            check(failures, type, operator, a, b, "orElse", 1,
                                  (int) either.invokeWithArguments(arguments));
                        }
                    }
                }
            }

            assertTrue(failures.size() + " wrong results:\n" + String.join("\n", failures), failures.isEmpty());
        }

        @Test
        public void comparisonsDecideStatementsAndLoopsLikeJava() throws Throwable {
            final ParameterExpression left = parameter(PrimitiveTypes.Double, "left");
            final ParameterExpression right = parameter(PrimitiveTypes.Double, "right");
            final ParameterExpression result = variable(PrimitiveTypes.Integer, "result");
            final ParameterExpression counter = variable(PrimitiveTypes.Integer, "counter");

            for (final ExpressionType operator : COMPARISONS) {
                final Expression test = makeBinary(operator, left, right);
                final Expression branch = block(
                    new ParameterExpression[] { result },
                    assign(result, constant(0)),
                    ifThenElse(test, assign(result, constant(1)), assign(result, constant(2))),
                    result
                );
                final Expression guarded = block(
                    new ParameterExpression[] { result },
                    assign(result, constant(0)),
                    ifThen(not(test), assign(result, constant(5))),
                    result
                );
                final LabelTarget done = label();
                final Expression counted = block(
                    new ParameterExpression[] { counter },
                    assign(counter, constant(0)),
                    loop(ifThenElse(
                        andAlso(test, lessThan(counter, constant(3))),
                        postIncrementAssign(counter),
                        makeBreak(done)
                    ), done),
                    counter
                );
                final MethodHandle branching = lambda(branch, left, right).compileHandle();
                final MethodHandle skipping = lambda(guarded, left, right).compileHandle();
                final MethodHandle looping = lambda(counted, left, right).compileHandle();

                for (final double a : VALUES) {
                    for (final double b : VALUES) {
                        final boolean expected = compare(operator, a, b, PrimitiveTypes.Double);

                        assertEquals(operator + " " + a + " " + b, expected ? 1 : 2, (int) branching.invoke(a, b));
                        assertEquals(operator + " " + a + " " + b, expected ? 0 : 5, (int) skipping.invoke(a, b));
                        assertEquals(operator + " " + a + " " + b, expected ? 3 : 0, (int) looping.invoke(a, b));
                    }
                }
            }
        }

        @Test
        public void testsReferencesAndBooleansInBranches() throws Throwable {
            final ParameterExpression reference = parameter(Types.Object, "reference");
            final ParameterExpression other = parameter(Types.Object, "other");
            final ParameterExpression flag = parameter(PrimitiveTypes.Boolean, "flag");
            final ParameterExpression boxed = parameter(Types.Boolean, "boxed");
            final MethodHandle isNull = lambda(condition(isNull(reference), constant(1), constant(0)), reference)
                .compileHandle();
            final MethodHandle isNotNull = lambda(condition(isNotNull(reference), constant(1), constant(0)), reference)
                .compileHandle();
            final MethodHandle same = lambda(
                condition(referenceEqual(reference, other), constant(1), constant(0)), reference, other).compileHandle();
            final MethodHandle different = lambda(
                condition(referenceNotEqual(reference, other), constant(1), constant(0)), reference, other).compileHandle();
            final MethodHandle isTrue = lambda(condition(isTrue(flag), constant(1), constant(0)), flag).compileHandle();
            final MethodHandle isFalse = lambda(condition(isFalse(flag), constant(1), constant(0)), flag).compileHandle();
            final MethodHandle unboxed = lambda(
                condition(andAlso(boxed, boxed), constant(1), constant(0)), boxed).compileHandle();
            final Object text = "text";

            assertEquals(1, (int) isNull.invoke((Object) null));
            assertEquals(0, (int) isNull.invoke(text));
            assertEquals(0, (int) isNotNull.invoke((Object) null));
            assertEquals(1, (int) isNotNull.invoke(text));
            assertEquals(1, (int) same.invoke(text, text));
            assertEquals(0, (int) same.invoke(text, new Object()));
            assertEquals(0, (int) different.invoke(text, text));
            assertEquals(1, (int) different.invoke(text, new Object()));
            assertEquals(1, (int) isTrue.invoke(true));
            assertEquals(0, (int) isTrue.invoke(false));
            assertEquals(0, (int) isFalse.invoke(true));
            assertEquals(1, (int) isFalse.invoke(false));
            assertEquals(1, (int) unboxed.invoke(Boolean.TRUE));
            assertEquals(0, (int) unboxed.invoke(Boolean.FALSE));
        }

        private static boolean compare(final ExpressionType operator, final double a, final double b, final Type<?> type) {
            final double x = narrow(type, a);
            final double y = narrow(type, b);

            switch (operator) {
                case LessThan:
                    return x < y;
                case LessThanOrEqual:
                    return x <= y;
                case GreaterThan:
                    return x > y;
                case GreaterThanOrEqual:
                    return x >= y;
                case Equal:
                    return x == y;
                default:
                    return x != y;
            }
        }

        /** The value which a parameter of the type actually holds, so that Java compares the same numbers. */
        private static double narrow(final Type<?> type, final double value) {
            return ((Number) convert(type, value)).doubleValue();
        }

        private static Object convert(final Type<?> type, final double value) {
            if (type == PrimitiveTypes.Integer) {
                return (int) value;
            }
            if (type == PrimitiveTypes.Long) {
                return (long) value;
            }
            if (type == PrimitiveTypes.Float) {
                return (float) value;
            }
            return value;
        }

        private static void check(
            final List<String> failures,
            final Type<?> type,
            final ExpressionType operator,
            final double a,
            final double b,
            final String context,
            final int expected,
            final int actual) {

            if (expected != actual) {
                failures.add(type + " " + a + ' ' + operator + ' ' + b + " in " + context + ": " + actual);
            }
        }
    }

    /** Switches and exception handling give the results of the Java statements, wherever they are nested. */
    public static class ControlFlowExpressionTests {
        private static final MethodInfo SUM = Type.of(Integer.class).getMethod("sum", PrimitiveTypes.Integer, PrimitiveTypes.Integer);
        /** The message of the failure of parsing a text, which depends on the JDK. */
        private static String parseFailure(final String text) {
            try {
                Integer.parseInt(text);
            }
            catch (final NumberFormatException e) {
                return e.getMessage();
            }

            throw new AssertionError(text + " parses");
        }

        private static final MethodInfo PARSE = Type.of(Integer.class).getMethod("parseInt", Types.String);

        @Test
        public void switchesOnStringsIncludingCollidingHashCodes() throws Throwable {
            final ParameterExpression key = parameter(Types.String, "key");

            for (final SwitchOptions options : new SwitchOptions[] {
                SwitchOptions.Default, SwitchOptions.PreferTable, SwitchOptions.PreferLookup, SwitchOptions.PreferTrie }) {

                // "Aa" and "BB" have the same hash code.
                final Expression choice = makeSwitch(
                    key,
                    options,
                    constant(-1),
                    (MethodInfo) null,
                    switchCase(constant(1), constant("Aa")),
                    switchCase(constant(2), constant("BB"), constant("b")),
                    switchCase(constant(3), constant(""))
                );
                final MethodHandle handle = lambda(choice, key).compileHandle();

                assertEquals(options.toString(), 1, (int) handle.invoke("Aa"));
                assertEquals(options.toString(), 2, (int) handle.invoke("BB"));
                assertEquals(options.toString(), 2, (int) handle.invoke("b"));
                assertEquals(options.toString(), 3, (int) handle.invoke(""));
                assertEquals(options.toString(), -1, (int) handle.invoke("other"));
            }
        }

        @Test
        public void switchesOnIntegersWithSeveralValuesPerCase() throws Throwable {
            final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");

            for (final SwitchOptions options : new SwitchOptions[] {
                SwitchOptions.Default, SwitchOptions.PreferTable, SwitchOptions.PreferLookup }) {

                final Expression choice = makeSwitch(
                    key,
                    options,
                    constant("none"),
                    (MethodInfo) null,
                    switchCase(constant("few"), constant(1), constant(2), constant(3)),
                    switchCase(constant("many"), constant(100), constant(1000)),
                    switchCase(constant("negative"), constant(-5))
                );
                final MethodHandle handle = lambda(choice, key).compileHandle();

                assertEquals("few", (String) handle.invoke(2));
                assertEquals("many", (String) handle.invoke(1000));
                assertEquals("negative", (String) handle.invoke(-5));
                assertEquals("none", (String) handle.invoke(50));
            }
        }

        @Test
        public void switchesWithoutADefaultWhenTheCasesProduceNothing() throws Throwable {
            final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
            final ParameterExpression seen = variable(PrimitiveTypes.Integer, "seen");
            final Expression choice = block(
                new ParameterExpression[] { seen },
                assign(seen, constant(0)),
                makeSwitch(
                    key,
                    switchCase(block(PrimitiveTypes.Void, assign(seen, constant(10)), empty()), constant(1)),
                    switchCase(block(PrimitiveTypes.Void, assign(seen, constant(20)), empty()), constant(2))
                ),
                seen
            );
            final MethodHandle handle = lambda(choice, key).compileHandle();

            assertEquals(10, (int) handle.invoke(1));
            assertEquals(20, (int) handle.invoke(2));
            assertEquals(0, (int) handle.invoke(3));
        }

        @Test
        public void catchesByTypeAndRunsFinallyBlocks() throws Throwable {
            final ParameterExpression text = parameter(Types.String, "text");
            final ParameterExpression error = variable(Type.of(NumberFormatException.class), "error");
            final ParameterExpression calls = variable(PrimitiveTypes.Integer, "calls");
            final Expression attempt = tryCatchFinally(
                call(PARSE, text),
                postIncrementAssign(calls),
                makeCatch(error, constant(-1)),
                makeCatch(Type.of(NullPointerException.class), constant(-2))
            );
            final Expression body = block(new ParameterExpression[] { calls }, assign(calls, constant(0)), attempt);
            final Expression counted = block(new ParameterExpression[] { calls }, assign(calls, constant(0)), attempt, calls);
            final MethodHandle value = lambda(body, text).compileHandle();
            final MethodHandle count = lambda(counted, text).compileHandle();

            assertEquals(42, (int) value.invoke("42"));
            assertEquals(-1, (int) value.invoke("forty-two"));
            // Parsing null is reported as a malformed number, not as a null reference.
            assertEquals(-1, (int) value.invoke((String) null));
            assertEquals(1, (int) count.invoke("42"));
            assertEquals(1, (int) count.invoke("forty-two"));
        }

        @Test
        public void handlesAnErrorThroughItsVariableAndRethrowsOthers() throws Throwable {
            final ParameterExpression text = parameter(Types.String, "text");
            final ParameterExpression error = variable(Type.of(NumberFormatException.class), "error");
            final Expression message = call(error, Types.Throwable.getMethod("getMessage"));
            final Expression guarded = makeTry(
                Types.String,
                convert(call(PARSE, text), Types.String),
                makeCatch(error, message)
            );
            final MethodHandle handle = lambda(guarded, text).compileHandle();
            assertEquals("42", (String) handle.invoke("42"));
            assertEquals(parseFailure("x"), (String) handle.invoke("x"));
            assertEquals(parseFailure(null), (String) handle.invoke((String) null));

            final Expression thrower = makeThrow(
                makeNew(Type.of(IllegalStateException.class).getConstructor(Types.String), constant("stop")));
            final MethodHandle failing = lambda(tryFinally(thrower, empty())).compileHandle();

            assertEquals("stop", assertThrows(IllegalStateException.class, failing::invoke).getMessage());
        }

        @Test
        public void spillsTheStackWhenTryAndSwitchAreOperands() throws Throwable {
            final ParameterExpression text = parameter(Types.String, "text");
            final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
            final Expression parsed = tryCatch(call(PARSE, text), makeCatch(Type.of(NumberFormatException.class), constant(0)));
            final Expression chosen = makeSwitch(
                key, constant(100), switchCase(constant(7), constant(1)), switchCase(constant(8), constant(2)));
            final MethodHandle inCall = lambda(call(SUM, constant(1000), parsed), text).compileHandle();
            final MethodHandle inBinary = lambda(add(constant(1), parsed), text).compileHandle();
            final MethodHandle switchInCall = lambda(call(SUM, constant(1000), chosen), key).compileHandle();
            final MethodHandle both = lambda(call(SUM, parsed, chosen), text, key).compileHandle();
            final MethodHandle conditional = lambda(
                condition(greaterThan(parsed, constant(5)), call(SUM, parsed, constant(1)), constant(-1)), text).compileHandle();

            assertEquals(1042, (int) inCall.invoke("42"));
            assertEquals(1000, (int) inCall.invoke("bad"));
            assertEquals(43, (int) inBinary.invoke("42"));
            assertEquals(1008, (int) switchInCall.invoke(2));
            assertEquals(1100, (int) switchInCall.invoke(9));
            assertEquals(49, (int) both.invoke("42", 1));
            assertEquals(100, (int) both.invoke("bad", 3));
            assertEquals(43, (int) conditional.invoke("42"));
            assertEquals(-1, (int) conditional.invoke("3"));
        }

        @Test
        public void rejectsMalformedTryAndSwitchExpressions() {
            final ParameterExpression key = parameter(PrimitiveTypes.Integer, "key");
            final Expression one = constant(1);
            final Expression text = constant("text");
            final Expression nothing = empty();
            final SwitchCase caseOne = switchCase(one, one);
            final SwitchCase mixed = switchCase(one, one, constant("one"));
            final CatchBlock mistyped = makeCatch(Types.Throwable, text);

            assertThrows(IllegalStateException.class, () -> tryCatch(one));
            assertThrows(IllegalStateException.class, () -> makeTry(Types.String, one, nothing));
            assertThrows(IllegalStateException.class, () -> tryCatch(one, mistyped));
            assertThrows(IllegalStateException.class, () -> makeSwitch(key, caseOne));
            assertThrows(IllegalStateException.class, () -> makeSwitch(key, text, caseOne));
            assertThrows(IllegalStateException.class, () -> makeSwitch(key, one, mixed));
            assertThrows(IllegalArgumentException.class, () -> switchCase(one));
        }
    }

    public static class SwitchComparisonTests {
        public static final class Comparisons {
            public static boolean sameLength(final String left, final String right) {
                return left.length() == right.length();
            }

            public boolean sameLengthOnAnInstance(final String left, final String right) {
                return left.length() == right.length();
            }

            public static boolean sameLengthObjects(final String left, final Object right) {
                return left.length() == right.toString().length();
            }

            public static int notABoolean(final String left, final String right) {
                return left.compareTo(right);
            }

            public static boolean sameParity(final int left, final int right) {
                return (left & 1) == (right & 1);
            }

            public static Object objectResult(final String left, final String right) {
                return left.equals(right);
            }

            public static boolean oneArgument(final String left) {
                return left.isEmpty();
            }
        }

        private static final Type<Comparisons> COMPARISONS = Type.of(Comparisons.class);

        private static MethodInfo method(final String name, final Type<?>... parameters) {
            return COMPARISONS.getMethod(name, parameters);
        }

        @Test
        public void aSwitchRemembersItsComparisonMethod() {
            final ParameterExpression text = parameter(Types.String, "text");
            final MethodInfo comparison = method("sameLength", Types.String, Types.String);
            final SwitchExpression body = makeSwitch(
                text,
                constant(-1),
                comparison,
                switchCase(constant(1), constant("a")),
                switchCase(constant(2), constant("bb"), constant("cc")));

            assertEquals(comparison, body.getComparison());
            assertEquals(2, body.getCases().size());
            assertEquals(PrimitiveTypes.Integer, body.getType());
        }

        @Test
        public void aStringSwitchMatchesCasesWithItsComparisonMethod() throws Throwable {
            final ParameterExpression text = parameter(Types.String, "text");
            final Expression body = makeSwitch(
                text,
                constant(-1),
                method("sameLength", Types.String, Types.String),
                switchCase(constant(1), constant("a")),
                switchCase(constant(2), constant("bb"), constant("cc")));
            final MethodHandle handle = lambda(body, text).compileHandle();

            assertEquals(1, handle.invokeWithArguments("x"));
            assertEquals(2, handle.invokeWithArguments("zz"));
            assertEquals(-1, handle.invokeWithArguments("zzz"));
        }

        @Test
        public void anIntegerSwitchMatchesCasesWithItsComparisonMethod() throws Throwable {
            final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
            final Expression body = makeSwitch(
                number,
                constant("none"),
                method("sameParity", PrimitiveTypes.Integer, PrimitiveTypes.Integer),
                switchCase(constant("even"), constant(0)),
                switchCase(constant("odd"), constant(1)));
            final MethodHandle handle = lambda(body, number).compileHandle();

            assertEquals("even", handle.invokeWithArguments(10));
            assertEquals("odd", handle.invokeWithArguments(7));
        }

        @Test
        public void aSwitchWithoutAComparisonMethodUsesTheDefaultEquality() {
            final ParameterExpression text = parameter(Types.String, "text");
            final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");

            assertEquals("equals", makeSwitch(text, constant(0), switchCase(constant(1), constant("a"))).getComparison().getName());
            assertNull(makeSwitch(number, constant(0), switchCase(constant(1), constant(1))).getComparison());
        }

        @Test
        public void testValuesOnlyNeedToFitTheComparisonsSecondParameter() throws Throwable {
            final ParameterExpression text = parameter(Types.String, "text");
            final MethodInfo comparison = method("sameLengthObjects", Types.String, Types.Object);

            final Expression zero = constant(0);
            final MethodInfo strict = method("sameLength", Types.String, Types.String);
            final SwitchCase integerCase = switchCase(constant(1), constant(1));

            final SwitchExpression mixed = makeSwitch(text, zero, comparison, switchCase(constant(5), constant(12345)));
            final MethodHandle handle = lambda(mixed, text).compileHandle();

            assertEquals(comparison, mixed.getComparison());
            assertEquals(5, handle.invokeWithArguments("abcde"));
            assertEquals(0, handle.invokeWithArguments("abc"));
            assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, strict, integerCase));
        }

        @Test
        public void rejectsComparisonsWhichCannotBeCalledWithTheSwitchValue() {
            final ParameterExpression text = parameter(Types.String, "text");
            final ParameterExpression number = parameter(PrimitiveTypes.Integer, "number");
            final Expression zero = constant(0);
            final SwitchCase textCase = switchCase(constant(1), constant("a"));

            final MethodInfo onAnInstance = method("sameLengthOnAnInstance", Types.String, Types.String);
            final MethodInfo onStrings = method("sameLength", Types.String, Types.String);

            assertThrows(IllegalStateException.class, () -> makeSwitch(text, zero, onAnInstance, textCase));
            assertThrows(IllegalStateException.class, () -> makeSwitch(number, zero, onStrings, textCase));
        }

        @Test
        public void rejectsComparisonsAndCasesWhichCannotWork() {
            final ParameterExpression text = parameter(Types.String, "text");
            final SwitchCase stringCase = switchCase(constant(1), constant("a"));
            final SwitchCase integerCase = switchCase(constant(2), constant(2));
            final Expression zero = constant(0);
            final MethodInfo oneArgument = method("oneArgument", Types.String);
            final MethodInfo notABoolean = method("notABoolean", Types.String, Types.String);

            // The refusal of the factory, not the failure to read a second parameter.
            assertThrows(IllegalStateException.class, () -> makeSwitch(text, zero, oneArgument, stringCase));
            assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, notABoolean, stringCase));
            final MethodInfo objectResult = method("objectResult", Types.String, Types.String);

            assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, objectResult, stringCase));
            assertThrows(RuntimeException.class, () -> makeSwitch(text, zero));
            assertThrows(RuntimeException.class, () -> makeSwitch(text, stringCase));
            assertThrows(IllegalArgumentException.class, () -> makeSwitch(null, zero, stringCase));
            assertThrows(RuntimeException.class, () -> makeSwitch(text, zero, stringCase, integerCase));
            assertEquals(PrimitiveTypes.Integer, makeSwitch(text, zero, stringCase).getType());
        }
    }

    /** Blocks of every size and expressions of the caller's own kind have to evaluate and rewrite alike. */
    public static class BlockAndExtensionTests {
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
}
