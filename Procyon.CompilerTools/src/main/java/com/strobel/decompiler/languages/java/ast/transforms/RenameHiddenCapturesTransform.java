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
import com.strobel.decompiler.languages.java.ast.VariableInitializer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives another name to a variable which a local or anonymous class captures, where the class has a field,
 * a parameter or a variable of the same name: that one would hide the captured variable.  Without debug
 * information, the names of the two are generated apart from each other.
 */
public class RenameHiddenCapturesTransform extends ContextTrackingVisitor<Void> {
    // What a node declares, gathered once: every reference to a variable asks for it.
    private final Map<AstNode, Map<String, List<AstNode>>> _declarationsByName = new IdentityHashMap<>();
    private final Map<AstNode, Set<Object>> _declaredVariables = new IdentityHashMap<>();
    private final Map<TypeDeclaration, Set<String>> _fieldNames = new IdentityHashMap<>();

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
                rename(scope, variable, RenameShadowedCatchVariablesTransform.unusedNameLike(node, node.getIdentifier(), fieldNames(scope)));
                _declarationsByName.clear();
            }
        }

        return null;
    }

    /**
     * The node around a local class which declares a variable that the class hides from the reference, or
     * {@code null}.  Only that node is renamed in: the synthetic method of a lambda, which is still in the tree,
     * shares its parameter with the lambda expression.
     */
    private AstNode scopeOfHiddenCapture(final IdentifierExpression reference, final Variable variable) {
        // Most references are in no local class at all, where nothing needs to be looked for.
        if (!isInLocalClass(reference)) {
            return null;
        }

        final String name = reference.getIdentifier();

        boolean hidden = false;

        for (AstNode node = reference.getParent(); node != null; node = node.getParent()) {
            // Any declaration in the member counts, whether or not its scope reaches the reference.
            if (node.getParent() instanceof TypeDeclaration) {
                hidden |= declaresName(node, name, variable);
            }

            if (node instanceof TypeDeclaration) {
                hidden |= fieldNames((TypeDeclaration) node).contains(name);

                if (hidden && isLocalClass(node)) {
                    // Not every declaration tells which variable it declares, so not finding one within the class
                    // does not make a variable a captured one.
                    return declares(node, variable) ? null : declaringAncestor(node, variable);
                }
            }
        }

        return null;
    }

    private static boolean isInLocalClass(final AstNode reference) {
        for (AstNode node = reference.getParent(); node != null; node = node.getParent()) {
            if (isLocalClass(node)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isLocalClass(final AstNode node) {
        if (!(node instanceof TypeDeclaration)) {
            return false;
        }

        final TypeDefinition type = node.getUserData(Keys.TYPE_DEFINITION);

        return type != null && (type.isLocalClass() || type.isAnonymous());
    }

    private AstNode declaringAncestor(final AstNode declaration, final Variable variable) {
        for (AstNode node = declaration.getParent(); node != null; node = node.getParent()) {
            if (declares(node, variable)) {
                return node;
            }
        }

        return null;
    }

    private boolean declaresName(final AstNode member, final String name, final Variable variable) {
        final List<AstNode> declarations = _declarationsByName.computeIfAbsent(member, RenameHiddenCapturesTransform::declarationsByName)
                                                              .get(name);

        if (declarations != null) {
            for (final AstNode node : declarations) {
                if (!isDeclarationOf(node, variable)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static Map<String, List<AstNode>> declarationsByName(final AstNode member) {
        final Map<String, List<AstNode>> declarations = new HashMap<>();

        for (final AstNode node : member.getDescendantsAndSelf()) {
            final String name = declaredName(node);

            if (name != null) {
                declarations.computeIfAbsent(name, key -> new ArrayList<>()).add(node);
            }
        }

        return declarations;
    }

    private boolean declares(final AstNode tree, final Variable variable) {
        final Set<Object> declared = _declaredVariables.computeIfAbsent(tree, RenameHiddenCapturesTransform::declaredVariables);
        final ParameterDefinition parameter = variable.getOriginalParameter();

        return declared.contains(variable) || parameter != null && declared.contains(parameter);
    }

    /** The variables which a tree declares, and the parameters of which they are. */
    private static Set<Object> declaredVariables(final AstNode tree) {
        final Set<Object> declared = new HashSet<>();

        for (final AstNode node : tree.getDescendantsAndSelf()) {
            if (node instanceof ParameterDeclaration) {
                declared.add(node.getUserData(Keys.PARAMETER_DEFINITION));
            }
            else {
                final Variable variable = declaredVariable(node);

                if (variable != null) {
                    declared.add(variable);
                    declared.add(variable.getOriginalParameter());
                }
            }
        }

        declared.remove(null);
        return declared;
    }

    /** The names of the fields which a class declares or inherits. */
    private Set<String> fieldNames(final TypeDeclaration declaration) {
        return _fieldNames.computeIfAbsent(declaration, key -> {
            final Set<String> names = new HashSet<>();

            for (final EntityDeclaration member : key.getMembers()) {
                if (member instanceof FieldDeclaration) {
                    for (final VariableInitializer field : ((FieldDeclaration) member).getVariables()) {
                        names.add(field.getName());
                    }
                }
            }

            final TypeDefinition type = key.getUserData(Keys.TYPE_DEFINITION);

            if (type != null) {
                addInheritedFieldNames(type, names);
            }

            return names;
        });
    }

    /** The names of the fields of all the classes of a tree. */
    private Set<String> fieldNames(final AstNode tree) {
        final Set<String> names = new HashSet<>();

        for (final AstNode node : tree.getDescendantsAndSelf()) {
            if (node instanceof TypeDeclaration) {
                names.addAll(fieldNames((TypeDeclaration) node));
            }
        }

        return names;
    }

    private static void addInheritedFieldNames(final TypeDefinition type, final Set<String> names) {
        addFieldNames(type.getBaseType(), names);

        for (final TypeReference face : type.getExplicitInterfaces()) {
            addFieldNames(face, names);
        }
    }

    private static void addFieldNames(final TypeReference reference, final Set<String> names) {
        final TypeDefinition type = reference != null ? reference.resolve() : null;

        if (type == null) {
            return;
        }

        for (final FieldDefinition field : type.getDeclaredFields()) {
            if (!field.isPrivate() && !field.isSynthetic()) {
                names.add(field.getName());
            }
        }

        addInheritedFieldNames(type, names);
    }

    private static void rename(final AstNode scope, final Variable variable, final String renamed) {
        for (final AstNode node : scope.getDescendantsAndSelf()) {
            if (node instanceof IdentifierExpression) {
                if (node.getUserData(Keys.MEMBER_REFERENCE) == null && refersTo((IdentifierExpression) node, variable)) {
                    ((IdentifierExpression) node).setIdentifier(renamed);
                }
            }
            else if (isDeclarationOf(node, variable)) {
                setDeclaredName(node, renamed);
            }
        }
    }

    private static boolean refersTo(final IdentifierExpression identifier, final Variable variable) {
        final Variable own = identifier.getUserData(Keys.VARIABLE);

        if (own != null) {
            return isSame(own, variable);
        }

        // Some references know only their parameter, as the resource of a try statement does.
        final ParameterDefinition parameter = identifier.getUserData(Keys.PARAMETER_DEFINITION);

        return parameter != null && parameter == variable.getOriginalParameter();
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

        return isSame(declaredVariable(node), variable);
    }

    /** The variable which a node other than a parameter declaration declares, where the node tells which it is. */
    private static Variable declaredVariable(final AstNode node) {
        if (node instanceof VariableInitializer) {
            final Variable own = node.getUserData(Keys.VARIABLE);

            return own != null ? own : node.getParent().getUserData(Keys.VARIABLE);
        }

        return node instanceof CatchClause || node instanceof ForEachStatement ? node.getUserData(Keys.VARIABLE) : null;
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
