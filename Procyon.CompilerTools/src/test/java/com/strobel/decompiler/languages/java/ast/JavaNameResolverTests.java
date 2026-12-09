package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.decompiler.ast.Variable;
import org.junit.Test;

import static org.junit.Assert.*;

/** A name is resolved to the lambda parameter or the caught exception which declares it. */
public class JavaNameResolverTests {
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
}
