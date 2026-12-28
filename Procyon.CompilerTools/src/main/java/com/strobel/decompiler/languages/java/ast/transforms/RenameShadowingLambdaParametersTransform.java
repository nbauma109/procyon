package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.AnonymousObjectCreationExpression;
import com.strobel.decompiler.languages.java.ast.EntityDeclaration;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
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

                RenameShadowedCatchVariablesTransform.renameReferences(node.getBody(), name, renamed, null);
                parameter.setName(renamed);
            }
        }

        return super.visitLambdaExpression(node, data);
    }

    /**
     * The methods of an anonymous class see the variables around it: without debug information, a parameter may be
     * named as one which the body captures, and would hide it.
     */
    @Override
    public Void visitAnonymousObjectCreationExpression(final AnonymousObjectCreationExpression node, final Void data) {
        super.visitAnonymousObjectCreationExpression(node, data);

        for (final EntityDeclaration member : node.getTypeDeclaration().getMembers()) {
            if (member instanceof MethodDeclaration) {
                renameHidingParameters((MethodDeclaration) member);
            }
        }

        return null;
    }

    private static void renameHidingParameters(final MethodDeclaration method) {
        for (final ParameterDeclaration parameter : method.getParameters()) {
            final String name = parameter.getName();
            final Variable own = variableOfParameter(method.getBody(), parameter);

            if (own != null && hidesCapture(method.getBody(), name, own)) {
                final String renamed = RenameShadowedCatchVariablesTransform.unusedNameLike(method, name);

                RenameShadowedCatchVariablesTransform.renameReferences(method.getBody(), name, renamed, own);
                parameter.setName(renamed);
            }
        }
    }

    private static Variable variableOfParameter(final AstNode body, final ParameterDeclaration parameter) {
        final ParameterDefinition definition = parameter.getUserData(Keys.PARAMETER_DEFINITION);

        for (final AstNode node : body.getDescendantsAndSelf()) {
            final Variable variable = node.getUserData(Keys.VARIABLE);

            if (definition != null && variable != null && variable.getOriginalParameter() == definition) {
                return variable;
            }
        }

        return null;
    }

    private static boolean hidesCapture(final AstNode body, final String name, final Variable own) {
        for (final AstNode node : body.getDescendantsAndSelf()) {
            if (node instanceof IdentifierExpression && name.equals(((IdentifierExpression) node).getIdentifier()) &&
                node.getUserData(Keys.VARIABLE) != own) {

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
