package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.CommonTypeReferences;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.Region;
import com.strobel.decompiler.languages.TextLocation;
import com.strobel.decompiler.semantics.ResolveResult;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.Test;

import static com.strobel.decompiler.languages.java.ast.BinaryOperatorType.*;
import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class AstCases {
    private AstCases() {}

    public static class CompilationUnitTests {
        @Test
        public void listsTopLevelTypesInSourceOrder() {
            final CompilationUnit unit = unit();

            assertEquals("[First, Second]", names(unit.getTypes(false)).toString());
            assertEquals("[First, Second]", names(unit.getTypes()).toString());
        }

        @Test
        public void listsInnerTypesAfterTheTypeWhichDeclaresThem() {
            assertEquals("[First, Inner, Second]", names(unit().getTypes(true)).toString());
        }

        @Test
        public void ends() {
            final Iterator<TypeDeclaration> iterator = unit().getTypes(false).iterator();

            assertTrue(iterator.hasNext());
            assertTrue(iterator.hasNext());
            iterator.next();
            iterator.next();
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
            assertThrows(UnsupportedOperationException.class, iterator::remove);
            assertFalse(new CompilationUnit().getTypes(true).iterator().hasNext());
        }

        @Test
        public void remembersItsFileAndComparesByItsTypes() {
            final CompilationUnit unit = unit();
            final CompilationUnit same = unit();

            unit.setFileName("Source.java");

            assertEquals("Source.java", unit.getFileName());
            assertEquals(NodeType.UNKNOWN, unit.getNodeType());
            assertNull(unit.getTopExpression());
            assertTrue(unit.matches(same, com.strobel.decompiler.patterns.Match.createNew()));
            assertFalse(unit.matches(new CompilationUnit(), com.strobel.decompiler.patterns.Match.createNew()));
            assertFalse(unit.matches(new IdentifierExpression("x"), com.strobel.decompiler.patterns.Match.createNew()));
        }

        private static CompilationUnit unit() {
            final CompilationUnit unit = new CompilationUnit();
            final TypeDeclaration first = declaration("First");
            final TypeDeclaration second = declaration("Second");

            first.addChild(declaration("Inner"), Roles.TYPE_MEMBER);
            unit.addChild(first, CompilationUnit.TYPE_ROLE);
            unit.addChild(second, CompilationUnit.TYPE_ROLE);

            return unit;
        }

        private static TypeDeclaration declaration(final String name) {
            final TypeDeclaration declaration = new TypeDeclaration();

            declaration.setName(name);
            return declaration;
        }

        private static List<String> names(final Iterable<TypeDeclaration> types) {
            final List<String> names = new ArrayList<>();

            for (final TypeDeclaration type : types) {
                names.add(type.getName());
            }

            return names;
        }
    }

    public static class JavaResolverTests {
        private static final BinaryOperatorType[] ARITHMETIC = {ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULUS};
        private static final BinaryOperatorType[] BITWISE = {
            BITWISE_AND, BITWISE_OR, EXCLUSIVE_OR, SHIFT_LEFT, SHIFT_RIGHT, UNSIGNED_SHIFT_RIGHT
        };
        private static final BinaryOperatorType[] COMPARISONS = {
            LESS_THAN, LESS_THAN_OR_EQUAL, GREATER_THAN, GREATER_THAN_OR_EQUAL, EQUALITY, INEQUALITY
        };

        private final JavaResolver resolver = new JavaResolver(new DecompilerContext());

        @Test
        public void foldsIntegerAndLongArithmetic() {
            assertBinary(ARITHMETIC, -31, 3, BuiltinTypes.Integer,
                new Object[]{-31 + 3, -31 - 3, -31 * 3, -31 / 3, -31 % 3});
            assertBinary(ARITHMETIC, -31L, 3L, BuiltinTypes.Long,
                new Object[]{-31L + 3L, -31L - 3L, -31L * 3L, -31L / 3L, -31L % 3L});
            assertConstant(binary(ADD, Integer.MAX_VALUE, 1), BuiltinTypes.Integer, Integer.MIN_VALUE);
            assertConstant(binary(ADD, Long.MAX_VALUE, 1L), BuiltinTypes.Long, Long.MIN_VALUE);
        }

        @Test
        public void foldsFloatingPointArithmetic() {
            assertBinary(ARITHMETIC, 7.5f, 2.0f, BuiltinTypes.Float,
                new Object[]{7.5f + 2.0f, 7.5f - 2.0f, 7.5f * 2.0f, 7.5f / 2.0f, 7.5f % 2.0f});
            assertBinary(ARITHMETIC, 7.5d, 2.0d, BuiltinTypes.Double,
                new Object[]{7.5d + 2.0d, 7.5d - 2.0d, 7.5d * 2.0d, 7.5d / 2.0d, 7.5d % 2.0d});
            assertConstant(binary(DIVIDE, 1.0d, 0.0d), BuiltinTypes.Double, Double.POSITIVE_INFINITY);
        }

        @Test
        public void foldsBitwiseAndShiftOperators() {
            assertBinary(BITWISE, -31, 3, BuiltinTypes.Integer,
                new Object[]{-31 & 3, -31 | 3, -31 ^ 3, -31 << 3, -31 >> 3, -31 >>> 3});
            assertBinary(BITWISE, -31L, 3L, BuiltinTypes.Long,
                new Object[]{-31L & 3L, -31L | 3L, -31L ^ 3L, -31L << 3L, -31L >> 3L, -31L >>> 3L});
        }

        @Test
        public void foldsNumericComparisons() {
            assertComparisons((byte) 2, (byte) 3);
            assertComparisons((short) 2, (short) 3);
            assertComparisons(2, 3);
            assertComparisons(2L, 3L);
            assertComparisons(2.0f, 3.0f);
            assertComparisons(2.0d, 3.0d);
            assertBinary(COMPARISONS, Double.NaN, 3.0d, BuiltinTypes.Boolean,
                new Object[]{false, false, false, false, false, true});
        }

        @Test
        public void foldsBooleanOperatorsAndConditionalExpressions() {
            for (final boolean left : new boolean[]{false, true}) {
                for (final boolean right : new boolean[]{false, true}) {
                    assertConstant(binary(LOGICAL_AND, left, right), BuiltinTypes.Boolean, left && right);
                    assertConstant(binary(LOGICAL_OR, left, right), BuiltinTypes.Boolean, left || right);
                }
                assertConstant(unary(UnaryOperatorType.NOT, left), BuiltinTypes.Boolean, !left);
            }
            assertConstant(new ConditionalExpression(new PrimitiveExpression(true),
                new PrimitiveExpression(3), new PrimitiveExpression(7)), BuiltinTypes.Integer, 3);
            assertConstant(new ConditionalExpression(new PrimitiveExpression(false),
                new PrimitiveExpression(3), new PrimitiveExpression(7)), BuiltinTypes.Integer, 7);
        }

        @Test
        public void foldsIntegralUnaryOperatorsWithJavaPromotion() {
            for (final Object value : new Object[]{(byte) 7, (short) 7, 7, (char) 7}) {
                assertConstant(unary(UnaryOperatorType.PLUS, value), BuiltinTypes.Integer, 7);
                assertConstant(unary(UnaryOperatorType.MINUS, value), BuiltinTypes.Integer, -7);
                assertConstant(unary(UnaryOperatorType.BITWISE_NOT, value), BuiltinTypes.Integer, ~7);
            }
            assertConstant(unary(UnaryOperatorType.PLUS, 7L), BuiltinTypes.Long, 7L);
            assertConstant(unary(UnaryOperatorType.MINUS, 7L), BuiltinTypes.Long, -7L);
            assertConstant(unary(UnaryOperatorType.BITWISE_NOT, 7L), BuiltinTypes.Long, ~7L);
        }

        @Test
        public void foldsIncrementsAndDecrementsOfIntegralConstants() {
            final Object[] values = {(byte) 7, (short) 7, 7, 7L, (char) 7};
            final TypeReference[] types = {
                BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Integer, BuiltinTypes.Long, BuiltinTypes.Character
            };

            for (int i = 0; i < values.length; i++) {
                final Object value = values[i];
                final Object next = step(value, 1);
                final Object previous = step(value, -1);

                assertConstant(unary(UnaryOperatorType.INCREMENT, value), types[i], next);
                assertConstant(unary(UnaryOperatorType.DECREMENT, value), types[i], previous);
                // The value of a postfix operator is the one before the change.
                assertConstant(unary(UnaryOperatorType.POST_INCREMENT, value), types[i], value);
                assertConstant(unary(UnaryOperatorType.POST_DECREMENT, value), types[i], value);
            }

            assertConstant(unary(UnaryOperatorType.INCREMENT, Byte.MAX_VALUE), BuiltinTypes.Byte, Byte.MIN_VALUE);
            assertConstant(unary(UnaryOperatorType.DECREMENT, Long.MIN_VALUE), BuiltinTypes.Long, Long.MAX_VALUE);
            assertNull(resolver.apply(unary(UnaryOperatorType.INCREMENT, "text")).getConstantValue());
            assertNull(resolver.apply(unary(UnaryOperatorType.POST_DECREMENT, true)).getConstantValue());
        }

        private static Object step(final Object value, final int delta) {
            if (value instanceof Byte) {
                return (byte) ((Byte) value + delta);
            }
            if (value instanceof Short) {
                return (short) ((Short) value + delta);
            }
            if (value instanceof Integer) {
                return (Integer) value + delta;
            }
            if (value instanceof Long) {
                return (Long) value + delta;
            }
            return (char) ((Character) value + delta);
        }

        private void assertComparisons(final Number left, final Number right) {
            assertBinary(COMPARISONS, left, right, BuiltinTypes.Boolean,
                new Object[]{true, true, false, false, false, true});
            assertBinary(COMPARISONS, right, left, BuiltinTypes.Boolean,
                new Object[]{false, false, true, true, false, true});
            assertBinary(COMPARISONS, left, left, BuiltinTypes.Boolean,
                new Object[]{false, true, false, true, true, false});
        }

        private void assertBinary(final BinaryOperatorType[] operators, final Object left,
                                  final Object right, final TypeReference type, final Object[] expected) {
            for (int index = 0; index < operators.length; index++) {
                assertConstant(binary(operators[index], left, right), type, expected[index]);
            }
        }

        private static BinaryOperatorExpression binary(final BinaryOperatorType operator,
                                                        final Object left, final Object right) {
            return new BinaryOperatorExpression(new PrimitiveExpression(left), operator, new PrimitiveExpression(right));
        }

        private static UnaryOperatorExpression unary(final UnaryOperatorType operator, final Object operand) {
            return new UnaryOperatorExpression(operator, new PrimitiveExpression(operand));
        }

        private void assertConstant(final Expression expression, final TypeReference type, final Object expected) {
            final ResolveResult result = resolver.apply(expression);
            assertNotNull(expression.toString(), result);
            assertTrue(expression.toString(), result.isCompileTimeConstant());
            assertEquals(expression.toString(), type, result.getType());
            assertEquals(expression.toString(), expected, result.getConstantValue());
        }
    }

    /**
     * The types and constants the resolver gives to expressions, as the Java language defines them.
     */
    public static class JavaResolverTypingTests {
        private final JavaResolver resolver = new JavaResolver(new DecompilerContext());

        @Test
        public void anIntegralRemainderByZeroIsNotAConstant() {
            final ResolveResult result = resolver.apply(new BinaryOperatorExpression(
                new PrimitiveExpression(1), BinaryOperatorType.MODULUS, new PrimitiveExpression(0)));

            assertTrue(result == null || result.getConstantValue() == null);
        }

        private static Expression value(final Object value) {
            return new PrimitiveExpression(Expression.MYSTERY_OFFSET, value);
        }

        private static AstType type(final TypeReference reference) {
            final SimpleType type = new SimpleType(reference.getSimpleName());
            type.putUserData(Keys.TYPE_REFERENCE, reference);
            return type;
        }

        private static Expression variable(final TypeReference type) {
            final Variable variable = new Variable();
            variable.setName("v");
            variable.setType(type);

            final IdentifierExpression identifier = new IdentifierExpression(Expression.MYSTERY_OFFSET, "v");
            identifier.putUserData(Keys.VARIABLE, variable);
            return identifier;
        }

        private void assertFolds(final Object left, final BinaryOperatorType operator, final Object right,
                                 final Object expected) {

            final ResolveResult result = resolver.apply(new BinaryOperatorExpression(value(left), operator, value(right)));
            final String text = left + " " + operator + " " + right;

            assertEquals(text, expected, result.getConstantValue());
            assertEquals(text, expected instanceof Long ? BuiltinTypes.Long : BuiltinTypes.Integer, result.getType());
        }

        private void assertType(final TypeReference expected, final Expression expression) {
            final ResolveResult result = resolver.apply(expression);

            assertNotNull(expression.toString(), result);
            assertEquals(expression.toString(), expected, result.getType());
        }

        @Test
        public void promotesNarrowOperandsToInt() {
            final byte a = 100;
            final byte b = 3;

            assertFolds(a, ADD, a, a + a);
            assertFolds(a, SUBTRACT, (byte) -100, a - (byte) -100);
            assertFolds(a, MULTIPLY, b, a * b);
            assertFolds((byte) -128, DIVIDE, (byte) -1, (byte) -128 / (byte) -1);
            assertFolds(a, MODULUS, b, a % b);
            assertFolds(a, BITWISE_AND, b, a & b);
            assertFolds(a, BITWISE_OR, b, a | b);
            assertFolds(a, EXCLUSIVE_OR, b, a ^ b);
            assertFolds(a, SHIFT_LEFT, b, a << b);
            assertFolds(a, SHIFT_RIGHT, b, a >> b);
            assertFolds((byte) -100, UNSIGNED_SHIFT_RIGHT, b, (byte) -100 >>> b);

            final short s = 30000;

            assertFolds(s, ADD, s, s + s);
            assertFolds(s, MULTIPLY, s, s * s);
            assertFolds(s, SHIFT_LEFT, b, s << b);
        }

        @Test
        public void takesTheTypeOfAShiftFromItsLeftOperand() {
            // An int keeps the low five bits of the distance, whatever its type: 40 shifts by 8.
            assertFolds(1, SHIFT_LEFT, 40L, 256);
            assertFolds(-256, SHIFT_RIGHT, 4L, -256 >> 4L);
            assertFolds(-256, UNSIGNED_SHIFT_RIGHT, 4L, -256 >>> 4L);
            assertFolds(1L, SHIFT_LEFT, 40, 1L << 40);

            // A shift promotes a narrow left operand to an int.
            for (final TypeReference narrow : new TypeReference[] { BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Character }) {
                assertType(BuiltinTypes.Integer, new BinaryOperatorExpression(variable(narrow), SHIFT_LEFT, value(1)));
            }
        }

        @Test
        public void typesTheOtherKindsOfExpression() {
            final TypeReference string = CommonTypeReferences.String;
            final TypeReference array = BuiltinTypes.Integer.makeArrayType();

            assertType(string, new ParenthesizedExpression(value("text")));
            assertType(BuiltinTypes.Null, new NullReferenceExpression());
            assertType(string, new CastExpression(type(string), value(null)));
            assertType(BuiltinTypes.Integer, new IndexerExpression(Expression.MYSTERY_OFFSET, variable(array), value(0)));
            assertType(BuiltinTypes.Integer,
                       new MemberReferenceExpression(variable(array), "length"));
            assertType(string, new AssignmentExpression(variable(string), value(null)));
            assertType(string, new ObjectCreationExpression(type(string)));
            assertType(BuiltinTypes.Boolean, new InstanceOfExpression(variable(string), type(string)));
            assertEquals(string, resolver.apply(new VariableDeclarationStatement(type(string), "x")).getType());
            assertNull(resolver.apply(new IndexerExpression(Expression.MYSTERY_OFFSET, value(1), value(0))));
            assertNull(resolver.apply(new IdentifierExpression(Expression.MYSTERY_OFFSET, "unknown")));

            final ResolveResult classLiteral = resolver.apply(new ClassOfExpression(Expression.MYSTERY_OFFSET, type(string)));

            assertEquals("java/lang/Class", classLiteral.getType().getInternalName());

            final ThisReferenceExpression self = new ThisReferenceExpression();
            self.putUserData(Keys.TYPE_REFERENCE, string);
            assertType(string, self);

            final SuperReferenceExpression parent = new SuperReferenceExpression(Expression.MYSTERY_OFFSET);
            parent.putUserData(Keys.TYPE_REFERENCE, string);
            assertType(string, parent);
        }
    }

    public static class TreeOperationTests {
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

    /** A name is resolved to the lambda parameter or the caught exception which declares it. */
    public static class JavaNameResolverTests {
        @Test
        public void resolvesTheParametersOfEnclosingLambdas() {
            final ParameterDefinition definition = new ParameterDefinition(0, "value", BuiltinTypes.Integer);
            final ParameterDeclaration declaration = new ParameterDeclaration("value", new SimpleType("int"));
            final IdentifierExpression use = new IdentifierExpression("value");
            final LambdaExpression lambda = new LambdaExpression(Expression.MYSTERY_OFFSET);

            declaration.putUserData(Keys.PARAMETER_DEFINITION, definition);
            lambda.getParameters().add(declaration);
            lambda.setBody(new BlockStatement(new ExpressionStatement(use)));

            final NameResolveResult found = JavaNameResolver.resolve("value", use);

            assertTrue(found.hasMatch());
            assertFalse(found.isAmbiguous());
            assertEquals(NameResolveMode.EXPRESSION, found.getMode());
            assertSame(definition, found.getCandidates().get(0));
            assertFalse(JavaNameResolver.resolve("other", use).hasMatch());
            assertFalse(JavaNameResolver.resolveAsType("value", use).hasMatch());
            assertEquals(NameResolveMode.TYPE, JavaNameResolver.resolveAsType("value", use).getMode());
        }

        @Test
        public void resolvesTheVariableOfAnEnclosingCatchClause() {
            final Variable variable = new Variable();
            final IdentifierExpression use = new IdentifierExpression("error");
            final CatchClause clause = new CatchClause(new BlockStatement(new ExpressionStatement(use)));

            variable.setName("error");
            clause.setVariableName("error");
            clause.putUserData(Keys.VARIABLE, variable);

            final NameResolveResult found = JavaNameResolver.resolve("error", use);

            assertTrue(found.hasMatch());
            assertSame(variable, found.getCandidates().get(0));
            assertFalse(JavaNameResolver.resolve("other", use).hasMatch());
            assertFalse(JavaNameResolver.resolveAsType("error", use).hasMatch());
        }

        @Test
        public void resolvesTheParameterOfALambdaWhoseBodyIsAnExpression() {
            final Variable variable = new Variable();
            final ParameterDeclaration declaration = new ParameterDeclaration("x", new SimpleType("int"));
            final IdentifierExpression use = new IdentifierExpression("x");
            final LambdaExpression lambda = new LambdaExpression(Expression.MYSTERY_OFFSET);

            variable.setName("x");
            declaration.putUserData(Keys.VARIABLE, variable);
            lambda.getParameters().add(declaration);
            lambda.setBody(use);

            final NameResolveResult found = JavaNameResolver.resolve("x", use);

            assertTrue(found.hasMatch());
            assertSame(variable, found.getCandidates().get(0));
        }

        @Test
        public void resolvesAVariableDeclaredByTheInitializerOfAForLoop() {
            final Variable variable = new Variable();
            final VariableDeclarationStatement declaration = new VariableDeclarationStatement(new SimpleType("int"), "i", 0);
            final IdentifierExpression use = new IdentifierExpression("i");
            final ForStatement loop = new ForStatement(Expression.MYSTERY_OFFSET);

            variable.setName("i");
            declaration.putUserData(Keys.VARIABLE, variable);
            loop.getInitializers().add(declaration);
            loop.setEmbeddedStatement(new BlockStatement(new ExpressionStatement(use)));

            final NameResolveResult found = JavaNameResolver.resolve("i", use);

            assertTrue(found.hasMatch());
            assertSame(variable, found.getCandidates().get(0));
            assertFalse(JavaNameResolver.resolve("j", use).hasMatch());
        }

        @Test
        public void aLoopDoesNotDeclareItsVariableAfterItEnds() {
            final Variable variable = new Variable();
            final VariableDeclarationStatement declaration = new VariableDeclarationStatement(new SimpleType("int"), "i", 0);
            final IdentifierExpression inside = new IdentifierExpression("i");
            final IdentifierExpression after = new IdentifierExpression("i");
            final ForStatement loop = new ForStatement(Expression.MYSTERY_OFFSET);

            variable.setName("i");
            declaration.putUserData(Keys.VARIABLE, variable);
            loop.getInitializers().add(declaration);
            loop.setEmbeddedStatement(new BlockStatement(new ExpressionStatement(inside)));

            final BlockStatement block = new BlockStatement(loop, new ExpressionStatement(after));

            assertTrue(JavaNameResolver.resolve("i", inside).hasMatch());
            assertFalse(JavaNameResolver.resolve("i", after).hasMatch());
            assertNotNull(block);
        }

        @Test
        public void findsNothingForANodeWithoutAnAncestor() {
            assertFalse(JavaNameResolver.resolve("anything", new IdentifierExpression("anything")).hasMatch());
        }

        @Test
        public void aConstructorParameterHidesTheParameterOfTheLambdaAroundItsClass() {
            final ParameterDefinition definition = new ParameterDefinition(0, "x", BuiltinTypes.Integer);
            final ParameterDeclaration declaration = new ParameterDeclaration("x", new SimpleType("int"));
            final ParameterDeclaration outer = new ParameterDeclaration("x", new SimpleType("int"));
            final IdentifierExpression use = new IdentifierExpression("x");
            final ConstructorDeclaration constructor = new ConstructorDeclaration();
            final TypeDeclaration type = new TypeDeclaration();
            final LambdaExpression lambda = new LambdaExpression(Expression.MYSTERY_OFFSET);

            declaration.putUserData(Keys.PARAMETER_DEFINITION, definition);
            outer.putUserData(Keys.PARAMETER_DEFINITION, new ParameterDefinition(0, "x", BuiltinTypes.Integer));
            constructor.getParameters().add(declaration);
            constructor.setBody(new BlockStatement(new ExpressionStatement(use)));
            type.getMembers().add(constructor);
            lambda.getParameters().add(outer);
            lambda.setBody(new BlockStatement(new LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, type)));

            final NameResolveResult found = JavaNameResolver.resolve("x", use);

            assertFalse(found.isAmbiguous());
            assertSame(definition, found.getCandidates().get(0));
        }

        @Test
        public void aFieldWinsOverATypeParameterOfTheMethodWhichHasTheSameName() {
            final FieldDefinition field = new FieldDefinition(BuiltinTypes.Integer) {};
            final FieldDeclaration fieldDeclaration = new FieldDeclaration();
            final TypeParameterDeclaration typeParameter = new TypeParameterDeclaration("T");
            final GenericParameter parameter = new GenericParameter("T");
            final IdentifierExpression use = new IdentifierExpression("T");
            final MethodDeclaration method = new MethodDeclaration();
            final TypeDeclaration type = new TypeDeclaration();

            fieldDeclaration.setName("T");
            fieldDeclaration.putUserData(Keys.FIELD_DEFINITION, field);
            typeParameter.putUserData(Keys.TYPE_DEFINITION, parameter);
            method.getTypeParameters().add(typeParameter);
            method.setBody(new BlockStatement(new ExpressionStatement(use)));
            type.getMembers().add(fieldDeclaration);
            type.getMembers().add(method);

            final NameResolveResult found = JavaNameResolver.resolve("T", use);

            assertFalse(found.isAmbiguous());
            assertEquals(1, found.getCandidates().size());
            assertSame(field, found.getCandidates().get(0));

            // Without the field, the type parameter is all there is.
            fieldDeclaration.remove();

            assertSame(parameter, JavaNameResolver.resolve("T", use).getCandidates().get(0));
        }

        /** A class for the tests, which can be made a member type of another one. */
        private static final class StubType extends TypeDefinition {
            StubType(final String name, final StubType owner, final long flags, final TypeReference base) {
                setName(name);
                setSimpleName(name);
                setPackageName("");
                setFlags(flags);

                if (base != null) {
                    setBaseType(base);
                }

                if (owner != null) {
                    setDeclaringType(owner);
                    owner.getDeclaredTypesInternal().add(this);
                }
            }
        }

        private static TypeDeclaration declarationOf(final StubType type) {
            final TypeDeclaration declaration = new TypeDeclaration();

            declaration.setName(type.getSimpleName());
            declaration.putUserData(Keys.TYPE_DEFINITION, type);

            return declaration;
        }

        @Test
        public void theHeaderOfAClassSeesItsNameAndTypeParametersButNotItsMemberTypes() {
            final StubType outer = new StubType("Outer", null, 0L, null);
            final StubType member = new StubType("Member", outer, Flags.STATIC, null);
            final GenericParameter variable = new GenericParameter("E");
            final TypeDeclaration declaration = declarationOf(outer);
            final TypeParameterDeclaration parameter = new TypeParameterDeclaration("E");
            final SimpleType bound = new SimpleType("Member");

            parameter.setExtendsBound(bound);
            parameter.putUserData(Keys.TYPE_DEFINITION, variable);
            declaration.getTypeParameters().add(parameter);
            declaration.getMembers().add(declarationOf(member));

            assertFalse(JavaNameResolver.resolveAsType("Member", bound).hasMatch());
            assertSame(outer, JavaNameResolver.resolveAsType("Outer", bound).getCandidates().get(0));
            assertSame(variable, JavaNameResolver.resolveAsType("E", bound).getCandidates().get(0));
            assertFalse(JavaNameResolver.resolveAsType("Other", bound).hasMatch());

            // In the body of the class, its member types are in scope.
            final IdentifierExpression use = new IdentifierExpression("use");
            final MethodDeclaration method = new MethodDeclaration();

            method.setBody(new BlockStatement(new ExpressionStatement(use)));
            declaration.getMembers().add(method);

            assertSame(member, JavaNameResolver.resolveAsType("Member", use).getCandidates().get(0));
        }

        @Test
        public void theHeaderOfAMemberClassSeesTheMemberTypesWhichTheClassesAroundItDeclare() {
            final StubType outer = new StubType("Outer", null, 0L, null);
            final StubType sibling = new StubType("Sibling", outer, Flags.STATIC, null);
            final StubType inner = new StubType("Inner", outer, Flags.STATIC, null);
            final TypeDeclaration declaration = declarationOf(outer);
            final TypeDeclaration innerDeclaration = declarationOf(inner);
            final SimpleType supertype = new SimpleType("Sibling");

            innerDeclaration.addChild(supertype, Roles.BASE_TYPE);
            declaration.getMembers().add(declarationOf(sibling));
            declaration.getMembers().add(innerDeclaration);

            assertSame(sibling, JavaNameResolver.resolveAsType("Sibling", supertype).getCandidates().get(0));
            assertFalse(JavaNameResolver.resolveAsType("Missing", supertype).hasMatch());
        }

        @Test
        public void theHeaderOfAMemberClassSeesTheInnerClassesWhichTheClassesAroundItInheritButNotTheStaticOnes() {
            final StubType base = new StubType("Base", null, 0L, null);
            final StubType node = new StubType("Node", base, Flags.STATIC, null);
            final StubType wrapped = new StubType("Wrapped", base, 0L, null);
            final StubType outer = new StubType("Outer", null, 0L, base);
            final StubType inner = new StubType("Inner", outer, Flags.STATIC, null);
            final TypeDeclaration declaration = declarationOf(outer);
            final TypeDeclaration innerDeclaration = declarationOf(inner);
            final SimpleType staticSupertype = new SimpleType("Node");
            final SimpleType innerSupertype = new SimpleType("Wrapped");

            innerDeclaration.addChild(staticSupertype, Roles.BASE_TYPE);
            innerDeclaration.addChild(innerSupertype, Roles.IMPLEMENTED_INTERFACE);
            declaration.getMembers().add(innerDeclaration);

            // A static member type which an enclosing class inherits has to be qualified, an inner class keeps its name.
            assertFalse(JavaNameResolver.resolveAsType("Node", staticSupertype).hasMatch());
            assertSame(wrapped, JavaNameResolver.resolveAsType("Wrapped", innerSupertype).getCandidates().get(0));

            // In the body, both are inherited.
            final IdentifierExpression use = new IdentifierExpression("use");
            final MethodDeclaration method = new MethodDeclaration();

            method.setBody(new BlockStatement(new ExpressionStatement(use)));
            declaration.getMembers().add(method);

            assertSame(node, JavaNameResolver.resolveAsType("Node", use).getCandidates().get(0));
        }

        @Test
        public void aLocalClassWhichPrecedesTheLocationIsNotTakenForOneWhichHasTheLocationInItsHeader() {
            final StubType local = new StubType("Local", null, 0L, null);
            final IdentifierExpression use = new IdentifierExpression("use");
            final TypeDeclaration declaration = declarationOf(local);
            final MethodDeclaration method = new MethodDeclaration();

            declaration.getMembers().add(method);
            method.setBody(new BlockStatement(
                new LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, declarationOf(new StubType("Earlier", null, 0L, null))),
                new ExpressionStatement(use)
            ));

            assertFalse(JavaNameResolver.resolveAsType("Missing", use).hasMatch());
            assertSame(local, JavaNameResolver.resolveAsType("Local", use).getCandidates().get(0));
        }
    }
}
