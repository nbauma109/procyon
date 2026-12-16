package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.CatchClause;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;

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

            for (final AstNode descendant : node.getBody().getDescendants()) {
                if (descendant instanceof IdentifierExpression &&
                    name.equals(((IdentifierExpression) descendant).getIdentifier()) &&
                    !isInsideCatchOf(descendant, node, name)) {

                    ((IdentifierExpression) descendant).setIdentifier(renamed);
                }
            }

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

    /** Tells whether a catch clause between the node and the clause declares the name again. */
    private static boolean isInsideCatchOf(final AstNode node, final CatchClause clause, final String name) {
        for (final CatchClause inner : node.getAncestors(CatchClause.class)) {
            if (inner == clause) {
                return false;
            }

            if (name.equals(inner.getVariableName())) {
                return true;
            }
        }

        return false;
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
            else if (other instanceof CatchClause) {
                used.add(((CatchClause) other).getVariableName());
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
