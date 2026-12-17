package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.ConstructorDeclaration;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import com.strobel.decompiler.languages.java.ast.VariableInitializer;

/**
 * Gives another name to a lambda parameter which a local variable in scope already has.  The variable table of
 * the bytecode may name the parameter of a lambda after a loop counter which the decompiled method declares ahead
 * of its loop, and Java does not let a lambda parameter hide a local variable.
 */
public class RenameShadowingLambdaParametersTransform extends ContextTrackingVisitor<Void> {
    public RenameShadowingLambdaParametersTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public Void visitLambdaExpression(final LambdaExpression node, final Void data) {
        for (final ParameterDeclaration parameter : node.getParameters()) {
            final String name = parameter.getName();

            if (isDeclaredInScope(node, name)) {
                final String renamed = RenameShadowedCatchVariablesTransform.unusedNameLike(node, name);

                renameReferences(node.getBody(), name, renamed);
                parameter.setName(renamed);
            }
        }

        return super.visitLambdaExpression(node, data);
    }

    private static void renameReferences(final AstNode node, final String name, final String renamed) {
        if (node instanceof IdentifierExpression) {
            final IdentifierExpression identifier = (IdentifierExpression) node;

            // The parameter hides every variable of the name within the lambda, so no binding has to be checked.
            if (name.equals(identifier.getIdentifier()) && identifier.getUserData(Keys.MEMBER_REFERENCE) == null) {
                identifier.setIdentifier(renamed);
            }

            return;
        }

        // A method of a nested class which declares the name anew refers to its own variable.
        if (isMethodDeclaringName(node, name)) {
            return;
        }

        for (final AstNode child : node.getChildren()) {
            renameReferences(child, name, renamed);
        }
    }

    private static boolean isMethodDeclaringName(final AstNode node, final String name) {
        if (!(node instanceof MethodDeclaration || node instanceof ConstructorDeclaration)) {
            return false;
        }

        for (final AstNode descendant : node.getDescendants()) {
            if (descendant instanceof ParameterDeclaration && name.equals(((ParameterDeclaration) descendant).getName())
                || descendant instanceof VariableInitializer && name.equals(((VariableInitializer) descendant).getName())) {

                return true;
            }
        }

        return false;
    }

    /** Tells whether a local variable of the name, declared in a block around the lambda, is in scope at it. */
    private static boolean isDeclaredInScope(final LambdaExpression lambda, final String name) {
        AstNode child = lambda;

        for (AstNode parent = lambda.getParent(); parent != null; child = parent, parent = parent.getParent()) {
            if (parent instanceof BlockStatement && declaredBefore(child, name)) {
                return true;
            }
        }

        return false;
    }

    /** Tells whether a statement of the block which precedes the child, or the child itself, declares the name. */
    private static boolean declaredBefore(final AstNode child, final String name) {
        for (AstNode statement = child; statement != null; statement = statement.getPreviousSibling()) {
            if (statement instanceof VariableDeclarationStatement && declaresName((VariableDeclarationStatement) statement, name)) {
                return true;
            }
        }

        return false;
    }

    private static boolean declaresName(final VariableDeclarationStatement declaration, final String name) {
        for (final VariableInitializer variable : declaration.getVariables()) {
            if (name.equals(variable.getName())) {
                return true;
            }
        }

        return false;
    }
}
