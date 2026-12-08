package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.CommonTypeReferences;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.semantics.ResolveResult;
import org.junit.Test;

import static com.strobel.decompiler.languages.java.ast.BinaryOperatorType.*;
import static org.junit.Assert.*;

/**
 * The types and constants the resolver gives to expressions, as the Java language defines them.
 */
public class JavaResolverTypingTests {
    private final JavaResolver resolver = new JavaResolver(new DecompilerContext());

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
