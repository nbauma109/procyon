package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.EntityDeclaration;
import com.strobel.decompiler.languages.java.ast.FieldDeclaration;
import com.strobel.decompiler.languages.java.ast.ForEachStatement;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.InstanceOfExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.decompiler.languages.java.ast.TypeDeclaration;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import com.strobel.decompiler.languages.java.ast.VariableInitializer;

/**
 * Gives another name to a variable which a local or anonymous class captures, where the class has a field,
 * a parameter or a variable of the same name: that one would hide the captured variable.  Without debug
 * information, the names of the two are generated apart from each other.
 */
public class RenameHiddenCapturesTransform extends ContextTrackingVisitor<Void> {
    public RenameHiddenCapturesTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public Void visitIdentifierExpression(final IdentifierExpression node, final Void data) {
        super.visitIdentifierExpression(node, data);

        final Variable variable = node.getUserData(Keys.VARIABLE);

        // What names a member is not a variable at all.
        if (variable != null && node.getUserData(Keys.MEMBER_REFERENCE) == null) {
            final AstNode scope = scopeOfHiddenCapture(node, variable);

            if (scope != null) {
                rename(scope, variable, RenameShadowedCatchVariablesTransform.unusedNameLike(node, node.getIdentifier()));
            }
        }

        return null;
    }

    /**
     * The node around a local class which declares a variable that the class hides from the reference, or
     * {@code null}.  Only that node is renamed in: the synthetic method of a lambda, which is still in the tree,
     * shares its parameter with the lambda expression.
     */
    private static AstNode scopeOfHiddenCapture(final IdentifierExpression reference, final Variable variable) {
        final String name = reference.getIdentifier();

        boolean hidden = false;

        for (AstNode node = reference.getParent(); node != null; node = node.getParent()) {
            // Any declaration in the member counts, whether or not its scope reaches the reference.
            if (node.getParent() instanceof TypeDeclaration) {
                hidden |= declaresName(node, name, variable);
            }

            if (node instanceof TypeDeclaration) {
                final TypeDefinition type = node.getUserData(Keys.TYPE_DEFINITION);

                hidden |= hasField((TypeDeclaration) node, type, name);

                if (hidden && type != null && (type.isLocalClass() || type.isAnonymous())) {
                    // Not every declaration tells which variable it declares, so not finding one within the class
                    // does not make a variable a captured one.
                    return declares(node, variable) ? null : declaringAncestor(node, variable);
                }
            }
        }

        return null;
    }

    private static AstNode declaringAncestor(final AstNode declaration, final Variable variable) {
        for (AstNode node = declaration.getParent(); node != null; node = node.getParent()) {
            if (declares(node, variable)) {
                return node;
            }
        }

        return null;
    }

    private static boolean declaresName(final AstNode member, final String name, final Variable variable) {
        for (final AstNode node : member.getDescendantsAndSelf()) {
            if (name.equals(declaredName(node)) && !isDeclarationOf(node, variable)) {
                return true;
            }
        }

        return false;
    }

    private static boolean declares(final AstNode tree, final Variable variable) {
        for (final AstNode node : tree.getDescendantsAndSelf()) {
            if (isDeclarationOf(node, variable)) {
                return true;
            }
        }

        return false;
    }

    private static boolean hasField(final TypeDeclaration declaration, final TypeDefinition type, final String name) {
        for (final EntityDeclaration member : declaration.getMembers()) {
            if (member instanceof FieldDeclaration) {
                for (final VariableInitializer field : ((FieldDeclaration) member).getVariables()) {
                    if (name.equals(field.getName())) {
                        return true;
                    }
                }
            }
        }

        return type != null && inheritsField(type, name);
    }

    private static boolean inheritsField(final TypeDefinition type, final String name) {
        if (inheritsFieldFrom(type.getBaseType(), name)) {
            return true;
        }

        for (final TypeReference face : type.getExplicitInterfaces()) {
            if (inheritsFieldFrom(face, name)) {
                return true;
            }
        }

        return false;
    }

    private static boolean inheritsFieldFrom(final TypeReference reference, final String name) {
        final TypeDefinition type = reference != null ? reference.resolve() : null;

        if (type == null) {
            return false;
        }

        for (final FieldDefinition field : type.getDeclaredFields()) {
            if (!field.isPrivate() && !field.isSynthetic() && name.equals(field.getName())) {
                return true;
            }
        }

        return inheritsField(type, name);
    }

    private static void rename(final AstNode scope, final Variable variable, final String renamed) {
        for (final AstNode node : scope.getDescendantsAndSelf()) {
            if (node instanceof IdentifierExpression) {
                if (node.getUserData(Keys.MEMBER_REFERENCE) == null && isSame(node.getUserData(Keys.VARIABLE), variable)) {
                    ((IdentifierExpression) node).setIdentifier(renamed);
                }
            }
            else if (isDeclarationOf(node, variable)) {
                setDeclaredName(node, renamed);
            }
        }
    }

    private static boolean isSame(final Variable first, final Variable second) {
        return first == second ||
               first != null && first.getOriginalParameter() != null &&
               first.getOriginalParameter() == second.getOriginalParameter();
    }

    private static boolean isDeclarationOf(final AstNode node, final Variable variable) {
        if (node instanceof ParameterDeclaration) {
            final ParameterDefinition parameter = node.getUserData(Keys.PARAMETER_DEFINITION);

            return parameter != null && parameter == variable.getOriginalParameter();
        }

        if (node instanceof VariableInitializer) {
            final Variable own = node.getUserData(Keys.VARIABLE);

            return isSame(own != null ? own : node.getParent().getUserData(Keys.VARIABLE), variable);
        }

        return (node instanceof CatchClause || node instanceof ForEachStatement) &&
               isSame(node.getUserData(Keys.VARIABLE), variable);
    }

    private static void setDeclaredName(final AstNode node, final String name) {
        if (node instanceof ParameterDeclaration) {
            ((ParameterDeclaration) node).setName(name);
        }
        else if (node instanceof VariableInitializer) {
            ((VariableInitializer) node).setName(name);
        }
        else if (node instanceof CatchClause) {
            ((CatchClause) node).setVariableName(name);
        }
        else {
            ((ForEachStatement) node).setVariableName(name);
        }
    }

    /** The name which a node declares as a parameter or a variable, or {@code null}. */
    private static String declaredName(final AstNode node) {
        if (node instanceof InstanceOfExpression) {
            return ((InstanceOfExpression) node).getIdentifier().getName();
        }

        if (node instanceof VariableInitializer && node.getParent() instanceof FieldDeclaration) {
            return null;
        }

        return RenameShadowedCatchVariablesTransform.declaredName(node);
    }
}
