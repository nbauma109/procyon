package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.ConstructorDeclaration;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.EntityDeclaration;
import com.strobel.decompiler.languages.java.ast.FieldDeclaration;
import com.strobel.decompiler.languages.java.ast.ForEachStatement;
import com.strobel.decompiler.languages.java.ast.ForStatement;
import com.strobel.decompiler.languages.java.ast.Identifier;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.InstanceOfExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.decompiler.languages.java.ast.Statement;
import com.strobel.decompiler.languages.java.ast.TryCatchStatement;
import com.strobel.decompiler.languages.java.ast.TypeDeclaration;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import com.strobel.decompiler.languages.java.ast.VariableInitializer;

import java.util.Collections;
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

        if (declaredByEnclosingCatch(node, name)) {
            final String renamed = unusedNameLike(node, name);

            renameReferences(node.getBody(), name, renamed, node.<Variable>getUserData(Keys.VARIABLE));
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

    /**
     * Tells whether an identifier is bound to the variable of the catch clause: a pattern variable, a loop
     * variable or a resource of the same name is another variable.  Without the information, the name
     * and the scopes decide.
     */
    private static boolean isBoundTo(final IdentifierExpression identifier, final Variable bound) {
        // What names a member, such as the constant of an enum in a case label, is not a variable at all.
        if (identifier.getUserData(Keys.MEMBER_REFERENCE) != null) {
            return false;
        }

        final Variable variable = identifier.getUserData(Keys.VARIABLE);

        return bound == null || variable == null || variable == bound;
    }

    private static void renameIdentifier(final IdentifierExpression identifier, final String name, final String renamed, final Variable bound) {
        if (name.equals(identifier.getIdentifier()) && isBoundTo(identifier, bound)) {
            identifier.setIdentifier(renamed);
        }
    }

    /** Renames what refers to a variable, whose binding is {@code null} when not known, leaving alone the scopes which declare the name anew. */
    static void renameReferences(final AstNode node, final String name, final String renamed, final Variable bound) {
        if (node instanceof IdentifierExpression) {
            renameIdentifier((IdentifierExpression) node, name, renamed, bound);

            return;
        }

        if (renameBeyondDeclaration(node, name, renamed, bound) || redeclares(node, name)) {
            return;
        }

        for (final AstNode child : node.getChildren()) {
            if (child instanceof VariableDeclarationStatement && anyDeclares(((VariableDeclarationStatement) child).getVariables(), name)) {
                return;
            }

            final InstanceOfExpression pattern = node instanceof BlockStatement && child instanceof Statement ? PatternBindingScopes.binding(child, name) : null;

            if (pattern == null) {
                renameReferences(child, name, renamed, bound);
            } else if (renameAroundPattern(child, pattern, name, renamed, bound)) {
                return;
            }
        }
    }

    /**
     * Renames in the part of a statement which is outside the scope of the pattern variable it binds.  Tells whether
     * the variable is in scope in the statements which follow, which then keep the name.
     */
    private static boolean renameAroundPattern(
        final AstNode statement,
        final InstanceOfExpression pattern,
        final String name,
        final String renamed,
        final Variable bound) {

        // The operand of the test is evaluated before the variable is bound.
        renameReferences(pattern.getExpression(), name, renamed, bound);

        final AstNode outside = PatternBindingScopes.outsideScope(statement, pattern);

        if (outside != null) {
            renameReferences(outside, name, renamed, bound);
        }

        return PatternBindingScopes.reachesFollowingStatements(statement, pattern);
    }

    /**
     * Handles the statements which declare the name for only a part of themselves: the iterable of a loop
     * and the catch and finally blocks of a try with resources are outside the scope of the variable.
     * Tells whether the node was handled.
     */
    private static boolean renameBeyondDeclaration(final AstNode node, final String name, final String renamed, final Variable bound) {
        if (node instanceof ForEachStatement && name.equals(((ForEachStatement) node).getVariableName())) {
            renameReferences(((ForEachStatement) node).getInExpression(), name, renamed, bound);

            return true;
        }

        if (node instanceof TryCatchStatement && declaresResource((TryCatchStatement) node, name)) {
            final TryCatchStatement statement = (TryCatchStatement) node;

            for (final VariableDeclarationStatement resource : statement.getDeclaredResources()) {
                if (anyDeclares(resource.getVariables(), name)) {
                    break;
                }

                renameReferences(resource, name, renamed, bound);
            }

            for (final CatchClause clause : statement.getCatchClauses()) {
                renameReferences(clause, name, renamed, bound);
            }

            renameReferences(statement.getFinallyBlock(), name, renamed, bound);

            return true;
        }

        return false;
    }

    private static boolean declaresResource(final TryCatchStatement statement, final String name) {
        for (final VariableDeclarationStatement resource : statement.getDeclaredResources()) {
            if (anyDeclares(resource.getVariables(), name)) {
                return true;
            }
        }

        return false;
    }

    /** Tells whether one of the nodes declares the name, as a parameter, a variable, a field or a catch variable. */
    private static boolean anyDeclares(final Iterable<? extends AstNode> nodes, final String name) {
        for (final AstNode node : nodes) {
            if (name.equals(declaredName(node))) {
                return true;
            }
        }

        return false;
    }

    private static boolean redeclares(final AstNode node, final String name) {
        if (node instanceof MethodDeclaration) {
            return anyDeclares(((MethodDeclaration) node).getParameters(), name);
        }

        if (node instanceof ConstructorDeclaration) {
            return anyDeclares(((ConstructorDeclaration) node).getParameters(), name);
        }

        if (node instanceof LambdaExpression) {
            return anyDeclares(((LambdaExpression) node).getParameters(), name);
        }

        if (node instanceof TypeDeclaration) {
            return hasFieldNamed((TypeDeclaration) node, name);
        }

        if (node instanceof ForStatement) {
            return declaresInInitializer((ForStatement) node, name);
        }

        return name.equals(declaredName(node));
    }

    /** A variable of the initializer of a loop is in scope in all of the loop. */
    private static boolean declaresInInitializer(final ForStatement loop, final String name) {
        for (final Statement initializer : loop.getInitializers()) {
            if (initializer instanceof VariableDeclarationStatement && anyDeclares(((VariableDeclarationStatement) initializer).getVariables(), name)) {
                return true;
            }
        }

        return false;
    }

    private static boolean hasFieldNamed(final TypeDeclaration type, final String name) {
        for (final EntityDeclaration member : type.getMembers()) {
            if (member instanceof FieldDeclaration && anyDeclares(((FieldDeclaration) member).getVariables(), name)) {
                return true;
            }
        }

        return false;
    }

    /** The name which a node declares as a parameter or a variable, or {@code null}. */
    static String declaredName(final AstNode node) {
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

    static String unusedNameLike(final AstNode node, final String name) {
        return unusedNameLike(node, name, Collections.<String>emptySet());
    }

    /** As {@link #unusedNameLike(AstNode, String)}, also avoiding names which the tree does not show to be taken. */
    static String unusedNameLike(final AstNode node, final String name, final Set<String> reserved) {
        final Set<String> used = usedNames(node);

        used.addAll(reserved);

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

    /** Returns every name of the tree of a node. */
    static Set<String> usedNames(final AstNode node) {
        final Set<String> used = new HashSet<>();
        AstNode root = node;

        while (root.getParent() != null) {
            root = root.getParent();
        }

        // Every name of the tree is reserved, whatever it names: the binding of a pattern is only an identifier.
        for (final AstNode other : root.getDescendantsAndSelf()) {
            if (other instanceof Identifier) {
                used.add(((Identifier) other).getName());
            }
        }

        return used;
    }
}
