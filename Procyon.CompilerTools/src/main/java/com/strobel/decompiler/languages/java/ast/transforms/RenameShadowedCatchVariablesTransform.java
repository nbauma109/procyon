package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.ConstructorDeclaration;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.EntityDeclaration;
import com.strobel.decompiler.languages.java.ast.FieldDeclaration;
import com.strobel.decompiler.languages.java.ast.ForEachStatement;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.decompiler.languages.java.ast.TypeDeclaration;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import com.strobel.decompiler.languages.java.ast.VariableInitializer;

import java.util.HashSet;
import java.util.Set;

/**
 * Gives another name to a catch variable which an enclosing catch clause already declares.  Successive
 * {@code catch (NumberFormatException nfe)} clauses of the source share one variable of the bytecode, and
 * when the handler of the first one is nested into the second the name would be declared twice.
 */
public class RenameShadowedCatchVariablesTransform extends ContextTrackingVisitor<Void> {
    public RenameShadowedCatchVariablesTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public Void visitCatchClause(final CatchClause node, final Void data) {
        final String name = node.getVariableName();

        if (name != null && declaredByEnclosingCatch(node, name)) {
            final String renamed = unusedNameLike(node, name);

            renameReferences(node.getBody(), name, renamed);
            node.setVariableName(renamed);
        }

        return super.visitCatchClause(node, data);
    }

    private static boolean declaredByEnclosingCatch(final CatchClause node, final String name) {
        for (final CatchClause enclosing : node.getAncestors(CatchClause.class)) {
            if (name.equals(enclosing.getVariableName())) {
                return true;
            }
        }

        return false;
    }

    /** Renames what refers to the catch variable, leaving alone the scopes which declare the name anew. */
    private static void renameReferences(final AstNode node, final String name, final String renamed) {
        if (node instanceof IdentifierExpression) {
            final IdentifierExpression identifier = (IdentifierExpression) node;

            if (name.equals(identifier.getIdentifier())) {
                identifier.setIdentifier(renamed);
            }

            return;
        }

        if (redeclares(node, name)) {
            return;
        }

        for (final AstNode child : node.getChildren()) {
            // A local variable of the name hides the catch variable from its declaration to the end of its block.
            if (child instanceof VariableDeclarationStatement && declaresVariable((VariableDeclarationStatement) child, name)) {
                return;
            }

            renameReferences(child, name, renamed);
        }
    }

    private static boolean declaresVariable(final VariableDeclarationStatement declaration, final String name) {
        for (final VariableInitializer variable : declaration.getVariables()) {
            if (name.equals(variable.getName())) {
                return true;
            }
        }

        return false;
    }

    private static boolean takesParameter(final Iterable<ParameterDeclaration> parameters, final String name) {
        for (final ParameterDeclaration parameter : parameters) {
            if (name.equals(parameter.getName())) {
                return true;
            }
        }

        return false;
    }

    private static boolean redeclares(final AstNode node, final String name) {
        if (node instanceof MethodDeclaration) {
            return takesParameter(((MethodDeclaration) node).getParameters(), name);
        }

        if (node instanceof ConstructorDeclaration) {
            return takesParameter(((ConstructorDeclaration) node).getParameters(), name);
        }

        if (node instanceof LambdaExpression) {
            return takesParameter(((LambdaExpression) node).getParameters(), name);
        }

        if (node instanceof TypeDeclaration) {
            return hasFieldNamed((TypeDeclaration) node, name);
        }

        return name.equals(declaredName(node)) && (node instanceof CatchClause || node instanceof ForEachStatement);
    }

    private static boolean hasFieldNamed(final TypeDeclaration type, final String name) {
        for (final EntityDeclaration member : type.getMembers()) {
            if (member instanceof FieldDeclaration && declaresField((FieldDeclaration) member, name)) {
                return true;
            }
        }

        return false;
    }

    private static boolean declaresField(final FieldDeclaration field, final String name) {
        for (final VariableInitializer variable : field.getVariables()) {
            if (name.equals(variable.getName())) {
                return true;
            }
        }

        return false;
    }

    /** The name which a node declares as a parameter or a variable, or {@code null}. */
    private static String declaredName(final AstNode node) {
        if (node instanceof ParameterDeclaration) {
            return ((ParameterDeclaration) node).getName();
        }

        if (node instanceof VariableInitializer) {
            return ((VariableInitializer) node).getName();
        }

        if (node instanceof CatchClause) {
            return ((CatchClause) node).getVariableName();
        }

        if (node instanceof ForEachStatement) {
            return ((ForEachStatement) node).getVariableName();
        }

        return null;
    }

    private static String unusedNameLike(final CatchClause node, final String name) {
        final Set<String> used = new HashSet<>();
        AstNode root = node;

        while (root.getParent() != null) {
            root = root.getParent();
        }

        for (final AstNode other : root.getDescendantsAndSelf()) {
            if (other instanceof IdentifierExpression) {
                used.add(((IdentifierExpression) other).getIdentifier());
            }
            else {
                used.add(declaredName(other));
            }
        }

        int end = name.length();

        while (end > 1 && Character.isDigit(name.charAt(end - 1))) {
            end--;
        }

        final String base = name.substring(0, end);
        int suffix = 2;

        while (used.contains(base + suffix)) {
            suffix++;
        }

        return base + suffix;
    }
}
