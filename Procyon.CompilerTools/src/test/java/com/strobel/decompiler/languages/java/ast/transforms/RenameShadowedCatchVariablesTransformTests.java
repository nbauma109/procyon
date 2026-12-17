package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.ExpressionStatement;
import com.strobel.decompiler.languages.java.ast.ConstructorDeclaration;
import com.strobel.decompiler.languages.java.ast.FieldDeclaration;
import com.strobel.decompiler.languages.java.ast.ForEachStatement;
import com.strobel.decompiler.languages.java.ast.ForStatement;
import com.strobel.decompiler.languages.java.ast.IfElseStatement;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.Identifier;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.InstanceOfExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import com.strobel.decompiler.languages.java.ast.VariableInitializer;
import com.strobel.decompiler.languages.java.ast.TryCatchStatement;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RenameShadowedCatchVariablesTransformTests {
    private static CatchClause catching(final String name, final Expression use) {
        final CatchClause clause = new CatchClause(new BlockStatement(new ExpressionStatement(use)));

        clause.setVariableName(name);

        return clause;
    }

    private static String nameOf(final CatchClause clause) {
        return ((IdentifierExpression) ((ExpressionStatement) clause.getBody().getStatements().firstOrNullObject()).getExpression()).getIdentifier();
    }

    @Test
    public void renamesTheInnerOfTwoNestedClausesOfOneName() {
        final IdentifierExpression innerUse = new IdentifierExpression(Expression.MYSTERY_OFFSET, "nfe2");
        final CatchClause inner = catching("nfe2", innerUse);
        final CatchClause outer = catching("nfe2", new IdentifierExpression(Expression.MYSTERY_OFFSET, "nfe2"));
        final TryCatchStatement nested = new TryCatchStatement();

        nested.setTryBlock(new BlockStatement());
        nested.getCatchClauses().add(inner);
        outer.getBody().add(nested);

        final TryCatchStatement top = new TryCatchStatement();

        top.setTryBlock(new BlockStatement());
        top.getCatchClauses().add(outer);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(top));

        assertEquals("nfe2", outer.getVariableName());
        assertEquals("nfe3", inner.getVariableName());
        assertEquals("nfe3", innerUse.getIdentifier());
        assertEquals("nfe2", nameOf(outer));
    }

    @Test
    public void keepsTheNamesOfClausesWhichDoNotNest() {
        final CatchClause first = catching("ex", new IdentifierExpression(Expression.MYSTERY_OFFSET, "ex"));
        final CatchClause second = catching("ex", new IdentifierExpression(Expression.MYSTERY_OFFSET, "ex"));
        final TryCatchStatement firstTry = new TryCatchStatement();
        final TryCatchStatement secondTry = new TryCatchStatement();

        firstTry.setTryBlock(new BlockStatement());
        firstTry.getCatchClauses().add(first);
        secondTry.setTryBlock(new BlockStatement());
        secondTry.getCatchClauses().add(second);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(firstTry, secondTry));

        assertEquals("ex", first.getVariableName());
        assertEquals("ex", second.getVariableName());
    }

    /** A method of a local class which takes the name as its own parameter does not refer to the catch variable. */
    @Test
    public void leavesAloneWhatAParameterOfANestedMethodShadows() {
        final IdentifierExpression ownUse = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression caughtUse = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final MethodDeclaration method = new MethodDeclaration();

        method.setName("identity");
        method.getParameters().add(new ParameterDeclaration("e", new SimpleType("Object")));
        method.setBody(new BlockStatement(new ExpressionStatement(ownUse)));

        final CatchClause inner = catching("e", caughtUse);
        final TryCatchStatement innerTry = new TryCatchStatement();

        innerTry.setTryBlock(new BlockStatement());
        innerTry.getCatchClauses().add(inner);

        final CatchClause outer = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));
        final TryCatchStatement outerTry = new TryCatchStatement();

        outerTry.setTryBlock(new BlockStatement());
        outerTry.getCatchClauses().add(outer);
        outer.getBody().add(innerTry);

        final BlockStatement host = new BlockStatement(outerTry);

        // the method stands in the handler of the inner clause, as the method of an anonymous class does
        inner.getBody().add(new ExpressionStatement(new IdentifierExpression(Expression.MYSTERY_OFFSET, "e")));
        inner.getBody().add(new com.strobel.decompiler.languages.java.ast.LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, declarationWith(method)));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(host);

        assertEquals("e2", inner.getVariableName());
        assertEquals("e2", caughtUse.getIdentifier());
        assertEquals("e", ownUse.getIdentifier());
    }

    /** The new name must not be one which a parameter or a local variable declares and never uses. */
    @Test
    public void avoidsNamesWhichOnlyADeclarationHolds() {
        final CatchClause inner = catching("e3", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e3"));
        final CatchClause outer = catching("e3", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e3"));
        final TryCatchStatement innerTry = new TryCatchStatement();
        final MethodDeclaration unused = new MethodDeclaration();

        unused.setName("run");
        unused.getParameters().add(new ParameterDeclaration("e2", new SimpleType("Object")));
        unused.setBody(new BlockStatement());
        innerTry.setTryBlock(new BlockStatement());
        innerTry.getCatchClauses().add(inner);
        outer.getBody().add(innerTry);
        outer.getBody().add(new com.strobel.decompiler.languages.java.ast.LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, declarationWith(unused)));

        final TryCatchStatement outerTry = new TryCatchStatement();

        outerTry.setTryBlock(new BlockStatement());
        outerTry.getCatchClauses().add(outer);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(outerTry));

        assertEquals("e4", inner.getVariableName());
    }

    /** A local class which declares a field of the name refers to its own field by it. */
    @Test
    public void leavesAloneWhatAFieldOfALocalClassShadows() {
        final IdentifierExpression fieldUse = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));
        final TryCatchStatement innerTry = new TryCatchStatement();
        final MethodDeclaration reader = new MethodDeclaration();
        final com.strobel.decompiler.languages.java.ast.TypeDeclaration local = declarationWith(reader);
        final FieldDeclaration field = new FieldDeclaration();

        reader.setName("read");
        reader.setBody(new BlockStatement(new ExpressionStatement(fieldUse)));
        final FieldDeclaration other = new FieldDeclaration();

        other.getVariables().add(new VariableInitializer("other"));
        local.getMembers().add(other);
        field.getVariables().add(new VariableInitializer("e"));
        local.getMembers().add(field);
        innerTry.setTryBlock(new BlockStatement());
        innerTry.getCatchClauses().add(inner);
        inner.getBody().add(new com.strobel.decompiler.languages.java.ast.LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, local));

        final CatchClause outer = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));
        final TryCatchStatement outerTry = new TryCatchStatement();

        outer.getBody().add(innerTry);
        outerTry.setTryBlock(new BlockStatement());
        outerTry.getCatchClauses().add(outer);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(new BlockStatement(outerTry));

        assertEquals("e2", inner.getVariableName());
        assertEquals("e", fieldUse.getIdentifier());
    }

    private static BlockStatement nestedCatchesAround(final com.strobel.decompiler.languages.java.ast.TypeDeclaration local, final CatchClause inner) {
        final TryCatchStatement innerTry = new TryCatchStatement();
        final CatchClause outer = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));
        final TryCatchStatement outerTry = new TryCatchStatement();

        innerTry.setTryBlock(new BlockStatement());
        innerTry.getCatchClauses().add(inner);
        inner.getBody().add(new com.strobel.decompiler.languages.java.ast.LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, local));
        outer.getBody().add(innerTry);
        outerTry.setTryBlock(new BlockStatement());
        outerTry.getCatchClauses().add(outer);

        return new BlockStatement(outerTry);
    }

    /** The catch variable is still referred to by what precedes a declaration of the name in the same method. */
    @Test
    public void renamesTheReferencesWhichPrecedeANestedCatchOfTheNameInAMethod() {
        final IdentifierExpression before = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression within = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final CatchClause nested = catching("e", within);
        final TryCatchStatement nestedTry = new TryCatchStatement();
        final MethodDeclaration method = new MethodDeclaration();

        nestedTry.setTryBlock(new BlockStatement());
        nestedTry.getCatchClauses().add(nested);
        method.setName("read");
        method.setBody(new BlockStatement(new ExpressionStatement(before), nestedTry));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e2", inner.getVariableName());
        assertEquals("e2", before.getIdentifier());
        assertEquals("e3", nested.getVariableName());
        assertEquals("e3", within.getIdentifier());
    }

    /** A local variable of the name hides the catch variable only from its declaration on. */
    @Test
    public void stopsRenamingAtALocalVariableOfTheNameInAMethod() {
        final IdentifierExpression before = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression after = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final MethodDeclaration method = new MethodDeclaration();

        method.setName("read");
        method.setBody(new BlockStatement(
            new ExpressionStatement(before),
            new VariableDeclarationStatement(new SimpleType("Object"), "other"),
            new VariableDeclarationStatement(new SimpleType("Object"), "e"),
            new ExpressionStatement(after)));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e2", before.getIdentifier());
        assertEquals("e", after.getIdentifier());
    }

    /** What a constructor, a lambda or a loop declares by the name is not the catch variable. */
    @Test
    public void leavesAloneWhatAConstructorALambdaOrALoopDeclares() {
        final IdentifierExpression inConstructor = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression inLambda = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression inLoop = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final ConstructorDeclaration constructor = new ConstructorDeclaration();
        final LambdaExpression lambda = new LambdaExpression(Expression.MYSTERY_OFFSET);
        final ForEachStatement loop = new ForEachStatement(Expression.MYSTERY_OFFSET);

        constructor.setName("Local");
        constructor.getParameters().add(new ParameterDeclaration("e", new SimpleType("Object")));
        constructor.setBody(new BlockStatement(new ExpressionStatement(inConstructor)));
        lambda.getParameters().add(new ParameterDeclaration("e", null));
        lambda.setBody(inLambda);
        loop.setVariableName("e");
        loop.setInExpression(new IdentifierExpression(Expression.MYSTERY_OFFSET, "items"));
        loop.setEmbeddedStatement(new BlockStatement(new ExpressionStatement(inLoop)));

        final com.strobel.decompiler.languages.java.ast.TypeDeclaration local = declarationWith(new MethodDeclaration());

        local.getMembers().add(constructor);

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));
        final BlockStatement host = nestedCatchesAround(local, inner);

        inner.getBody().add(new ExpressionStatement(lambda));
        inner.getBody().add(loop);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(host);

        assertEquals("e2", inner.getVariableName());
        assertEquals("e", inConstructor.getIdentifier());
        assertEquals("e", inLambda.getIdentifier());
        assertEquals("e", inLoop.getIdentifier());
    }

    /** The iterable of a loop is outside the scope of its variable: it still refers to the catch variable. */
    @Test
    public void renamesTheIterableOfALoopWhichDeclaresTheName() {
        final IdentifierExpression iterable = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression body = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final ForEachStatement loop = new ForEachStatement(Expression.MYSTERY_OFFSET);

        loop.setVariableName("e");
        loop.setInExpression(iterable);
        loop.setEmbeddedStatement(new BlockStatement(new ExpressionStatement(body)));

        final MethodDeclaration method = new MethodDeclaration();

        method.setName("read");
        method.setBody(new BlockStatement(loop));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e2", iterable.getIdentifier());
        assertEquals("e", body.getIdentifier());
    }

    /** A resource of the name hides the catch variable in the try block, and not in the handlers or finally. */
    @Test
    public void renamesWhatLiesOutsideTheScopeOfAResourceOfTheName() {
        final IdentifierExpression inBlock = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression inHandler = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression inFinally = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression inOther = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final TryCatchStatement statement = new TryCatchStatement();
        final MethodDeclaration method = new MethodDeclaration();

        statement.getDeclaredResources().add(new VariableDeclarationStatement(new SimpleType("Reader"), "other"));
        statement.getDeclaredResources().add(new VariableDeclarationStatement(new SimpleType("Reader"), "e"));
        statement.setTryBlock(new BlockStatement(new ExpressionStatement(inBlock)));
        statement.getCatchClauses().add(catching("failure", inHandler));
        statement.setFinallyBlock(new BlockStatement(new ExpressionStatement(inFinally)));
        method.setName("read");
        method.setBody(new BlockStatement(statement, new ExpressionStatement(inOther)));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e", inBlock.getIdentifier());
        assertEquals("e2", inHandler.getIdentifier());
        assertEquals("e2", inFinally.getIdentifier());
        assertEquals("e2", inOther.getIdentifier());
    }

    private static IdentifierExpression boundTo(final Variable variable) {
        final IdentifierExpression identifier = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");

        identifier.putUserData(Keys.VARIABLE, variable);

        return identifier;
    }

    /** A pattern variable or a loop variable of the name is another variable, wherever it is declared. */
    @Test
    public void renamesOnlyWhatIsBoundToTheVariableOfTheClause() {
        final Variable caught = new Variable();
        final Variable pattern = new Variable();
        final IdentifierExpression ofCatch = boundTo(caught);
        final IdentifierExpression ofPattern = boundTo(pattern);
        final IdentifierExpression unknown = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final MethodDeclaration method = new MethodDeclaration();

        method.setName("read");
        method.setBody(new BlockStatement(new ExpressionStatement(ofCatch), new ExpressionStatement(ofPattern), new ExpressionStatement(unknown)));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        inner.putUserData(Keys.VARIABLE, caught);

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e2", ofCatch.getIdentifier());
        assertEquals("e", ofPattern.getIdentifier());
        assertEquals("e2", unknown.getIdentifier());
    }

    /** The constant of an enum in a case label names a member, and no variable. */
    @Test
    public void leavesAloneIdentifiersWhichNameAMember() {
        final IdentifierExpression label = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final IdentifierExpression result = new IdentifierExpression(Expression.MYSTERY_OFFSET, "e");
        final MethodDeclaration method = new MethodDeclaration();

        label.putUserData(Keys.MEMBER_REFERENCE, BuiltinTypes.Object);
        method.setName("read");
        method.setBody(new BlockStatement(new ExpressionStatement(label), new ExpressionStatement(result)));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e", label.getIdentifier());
        assertEquals("e2", result.getIdentifier());
    }

    /** The variable of the initializer of a loop is in scope in all of the loop, whatever the order of the parts of the loop in the tree. */
    @Test
    public void leavesTheVariableOfTheInitializerOfALoopAlone() {
        final IdentifierExpression before = new IdentifierExpression(Expression.MYSTERY_OFFSET, "i");
        final IdentifierExpression condition = new IdentifierExpression(Expression.MYSTERY_OFFSET, "i");
        final IdentifierExpression body = new IdentifierExpression(Expression.MYSTERY_OFFSET, "i");
        final ForStatement loop = new ForStatement(Expression.MYSTERY_OFFSET);

        loop.getInitializers().add(new VariableDeclarationStatement(new SimpleType("int"), "i", new IdentifierExpression(Expression.MYSTERY_OFFSET, "zero")));
        loop.getInitializers().add(new ExpressionStatement(new IdentifierExpression(Expression.MYSTERY_OFFSET, "other")));
        loop.setCondition(condition);
        loop.setEmbeddedStatement(new ExpressionStatement(body));

        RenameShadowedCatchVariablesTransform.renameReferences(new BlockStatement(new ExpressionStatement(before), loop), "i", "i2", null);

        assertEquals("i2", before.getIdentifier());
        assertEquals("i", condition.getIdentifier());
        assertEquals("i", body.getIdentifier());
    }

    /** The operand of a pattern test is evaluated before the variable is bound, so it names the variable of the outer scope. */
    @Test
    public void renamesTheOperandOfAPatternTestButNotTheUsesOfTheVariable() {
        final IdentifierExpression operand = new IdentifierExpression(Expression.MYSTERY_OFFSET, "i");
        final IdentifierExpression use = new IdentifierExpression(Expression.MYSTERY_OFFSET, "i");
        final InstanceOfExpression test = new InstanceOfExpression(operand, new SimpleType("Integer"));

        test.setIdentifier(Identifier.create("i"));

        RenameShadowedCatchVariablesTransform.renameReferences(
            new BlockStatement(new IfElseStatement(test, new BlockStatement(new ExpressionStatement(use)))), "i", "i2", null);

        assertEquals("i2", operand.getIdentifier());
        assertEquals("i", use.getIdentifier());
    }

    /** The binding of a pattern is only an identifier, and its name is no more free than another. */
    @Test
    public void avoidsTheNameOfAnUnusedPatternVariable() {
        final InstanceOfExpression test = new InstanceOfExpression(new IdentifierExpression(Expression.MYSTERY_OFFSET, "input"), new SimpleType("Throwable"));
        final MethodDeclaration method = new MethodDeclaration();

        test.setIdentifier(Identifier.create("e2"));
        method.setName("read");
        method.setBody(new BlockStatement(new ExpressionStatement(test)));

        final CatchClause inner = catching("e", new IdentifierExpression(Expression.MYSTERY_OFFSET, "e"));

        new RenameShadowedCatchVariablesTransform(new DecompilerContext()).run(nestedCatchesAround(declarationWith(method), inner));

        assertEquals("e3", inner.getVariableName());
    }

    private static com.strobel.decompiler.languages.java.ast.TypeDeclaration declarationWith(final MethodDeclaration method) {
        final com.strobel.decompiler.languages.java.ast.TypeDeclaration type = new com.strobel.decompiler.languages.java.ast.TypeDeclaration();

        type.setName("Local");
        type.getMembers().add(method);

        return type;
    }
}
