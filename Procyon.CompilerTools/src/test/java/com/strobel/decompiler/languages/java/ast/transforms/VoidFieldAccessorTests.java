package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import static org.junit.Assert.*;

public class VoidFieldAccessorTests {
    static class Fixture {
        static int shared;
        int own;
        static void setShared(int value) { shared = value; }
        static void setOwn(Fixture receiver, int value) { receiver.own = value; }
        static int getShared() { return shared; }
    }

    private static final TypeDefinition TYPE = MetadataSystem.instance().lookupType(Fixture.class.getName().replace('.', '/')).resolve();
    private static final MethodDefinition STATIC_SETTER = method("setShared");
    private static final MethodDefinition INSTANCE_SETTER = method("setOwn");
    private static final FieldDefinition STATIC_FIELD = field("shared");
    private static final FieldDefinition INSTANCE_FIELD = field("own");

    private static MethodDefinition method(final String name) {
        return TYPE.getDeclaredMethods().stream().filter(m -> m.getName().equals(name)).findFirst().get();
    }

    private static FieldDefinition field(final String name) {
        return TYPE.getDeclaredFields().stream().filter(f -> f.getName().equals(name)).findFirst().get();
    }

    private static IdentifierExpression parameter(final MethodDefinition method, final int position) {
        final IdentifierExpression expression = new IdentifierExpression("p" + position);
        final Variable variable = new Variable();
        variable.setOriginalParameter(method.getParameters().get(position));
        expression.putUserData(Keys.VARIABLE, variable);
        return expression;
    }

    private static TypeReferenceExpression type() {
        return new TypeReferenceExpression(0, new SimpleType("Fixture"));
    }

    private static AssignmentExpression assignment(final FieldDefinition field, final Expression target, final Expression value) {
        final MemberReferenceExpression left = new MemberReferenceExpression(target, field.getName());
        left.putUserData(Keys.MEMBER_REFERENCE, field);
        return new AssignmentExpression(left, value);
    }

    private static boolean matches(final MethodDefinition method, final Statement... statements) {
        final MethodDeclaration declaration = new MethodDeclaration();
        declaration.setBody(new BlockStatement(statements));
        return EliminateSyntheticAccessorsTransform.tryMatchVoidSetter(declaration, method);
    }

    private static boolean matches(final MethodDefinition method, final Expression expression) {
        return matches(method, new ExpressionStatement(expression));
    }

    @Test
    public void recognizesOnlySimpleAssignmentsToTheDeclaringTypesField() {
        assertTrue(matches(STATIC_SETTER, assignment(STATIC_FIELD, type(), parameter(STATIC_SETTER, 0))));
        assertTrue(matches(INSTANCE_SETTER, assignment(INSTANCE_FIELD, parameter(INSTANCE_SETTER, 0), parameter(INSTANCE_SETTER, 1))));

        assertFalse(matches(method("getShared"), assignment(STATIC_FIELD, type(), new PrimitiveExpression(1))));
        assertFalse(matches(STATIC_SETTER));
        assertFalse(matches(STATIC_SETTER, new ReturnStatement(0, null)));
        assertFalse(matches(STATIC_SETTER, new InvocationExpression(new IdentifierExpression("call"))));
        assertFalse(matches(STATIC_SETTER, new AssignmentExpression(new IdentifierExpression("local"), parameter(STATIC_SETTER, 0))));

        final AssignmentExpression compound = assignment(STATIC_FIELD, type(), parameter(STATIC_SETTER, 0));
        compound.setOperator(AssignmentOperatorType.ADD);
        assertFalse(matches(STATIC_SETTER, compound));

        final AssignmentExpression unresolved = assignment(STATIC_FIELD, type(), parameter(STATIC_SETTER, 0));
        unresolved.getLeft().putUserData(Keys.MEMBER_REFERENCE, null);
        assertFalse(matches(STATIC_SETTER, unresolved));

        final FieldDefinition foreign = MetadataSystem.instance().lookupType("java/lang/Integer").resolve().getDeclaredFields().get(0);
        assertFalse(matches(STATIC_SETTER, assignment(foreign, type(), parameter(STATIC_SETTER, 0))));
    }

    @Test
    public void requiresTheExactReceiverAndValueParameters() {
        assertFalse(matches(INSTANCE_SETTER, assignment(STATIC_FIELD, type(), parameter(INSTANCE_SETTER, 1))));
        assertFalse(matches(STATIC_SETTER, assignment(STATIC_FIELD, new IdentifierExpression("other"), parameter(STATIC_SETTER, 0))));
        assertFalse(matches(STATIC_SETTER, assignment(STATIC_FIELD, type(), new PrimitiveExpression(1))));
        assertFalse(matches(STATIC_SETTER, assignment(INSTANCE_FIELD, parameter(STATIC_SETTER, 0), new PrimitiveExpression(1))));
        assertFalse(matches(INSTANCE_SETTER, assignment(INSTANCE_FIELD, parameter(INSTANCE_SETTER, 1), parameter(INSTANCE_SETTER, 0))));
        assertFalse(matches(INSTANCE_SETTER, assignment(INSTANCE_FIELD, parameter(INSTANCE_SETTER, 0), parameter(INSTANCE_SETTER, 0))));
    }
}
