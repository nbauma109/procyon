/*
 * IntroduceOuterClassReferencesTransform.java
 *
 * Copyright (c) 2013 Mike Strobel
 *
 * This source code is based on Mono.Cecil from Jb Evain, Copyright (c) Jb Evain;
 * and ILSpy/ICSharpCode from SharpDevelop, Copyright (c) AlphaSierraPapa.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.core.Predicates;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.*;

public class IntroduceOuterClassReferencesTransform extends ContextTrackingVisitor<Void> {
    private final List<AstNode> _nodesToRemove;
    private final Set<String> _outerClassFields;
    private final Set<ParameterReference> _parametersToRemove;

    public IntroduceOuterClassReferencesTransform(final DecompilerContext context) {
        super(context);

        _nodesToRemove = new ArrayList<>();
        _parametersToRemove = new HashSet<>();
        _outerClassFields = new HashSet<>();
    }

    @Override
    public void run(final AstNode compilationUnit) {
        //
        // First run through and locate any outer class member access$ methods.
        //
        new PhaseOneVisitor().run(compilationUnit);

        super.run(compilationUnit);

        for (final AstNode node : _nodesToRemove) {
            node.remove();
        }
    }

    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void data) {
        super.visitInvocationExpression(node, data);

        final Expression target = node.getTarget();
        final AstNodeCollection<Expression> arguments = node.getArguments();

        if (target instanceof MemberReferenceExpression && arguments.size() == 1) {
            final MemberReferenceExpression memberReference = (MemberReferenceExpression) target;

            MemberReference reference = memberReference.getUserData(Keys.MEMBER_REFERENCE);

            if (reference == null) {
                reference = node.getUserData(Keys.MEMBER_REFERENCE);
            }

            if (reference instanceof MethodReference) {
                final MethodReference method = (MethodReference) reference;

                if (method.isConstructor()) {
                    final MethodDefinition resolvedMethod = method.resolve();

                    if (resolvedMethod != null) {
                        final TypeDefinition declaringType = resolvedMethod.getDeclaringType();

                        if (declaringType.isInnerClass() || declaringType.isLocalClass()) {
                            for (final ParameterDefinition p : resolvedMethod.getParameters()) {
                                if (_parametersToRemove.contains(p)) {
                                    final int parameterIndex = p.getPosition();
                                    final Expression argumentToRemove = getOrDefault(arguments, parameterIndex);

                                    if (argumentToRemove != null) {
                                        _nodesToRemove.add(argumentToRemove);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return null;
    }

    @Override
    public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
        final boolean replaced = tryIntroduceOuterClassReference(node, node.getTarget() instanceof ThisReferenceExpression);

        super.visitMemberReferenceExpression(node, data);

        // Once the instance on the left is rewritten, as it is only then.
        if (!replaced) {
            tryReplaceOuterOfEnclosingInstance(node);
        }

        return null;
    }

    /**
     * {@code KeySet.this.this$0} is the instance which encloses the enclosing instance: {@code AbstractTrie.this},
     * with which a class which extends an inner class of it calls the constructor of its superclass.
     */
    private void tryReplaceOuterOfEnclosingInstance(final MemberReferenceExpression node) {
        final Expression target = node.getTarget();

        if (!(target instanceof ThisReferenceExpression) || ((ThisReferenceExpression) target).getTarget().isNull()) {
            return;
        }

        final MemberReference reference = node.getUserData(Keys.MEMBER_REFERENCE);
        final FieldDefinition field = reference instanceof FieldReference ? ((FieldReference) reference).resolve() : null;

        if (field != null && field.isSynthetic() && field.getName().startsWith("this$")) {
            replaceWithOuterThis(node, ((FieldReference) reference).getFieldType());
        }
    }

    private boolean tryIntroduceOuterClassReference(final MemberReferenceExpression node, final boolean hasThisOnLeft) {
        final TypeDefinition currentType = context.getCurrentType();

        if (!currentType.isInnerClass()) {
            return false;
        }

        final MemberReference reference = node.getUserData(Keys.MEMBER_REFERENCE);

        final FieldReference field;
        final FieldDefinition resolvedField;

        if (reference instanceof FieldReference) {
            field = (FieldReference) reference;
            resolvedField = field.resolve();
        }
        else {
            field = null;
            resolvedField = null;
        }

        if (resolvedField != null && !_outerClassFields.contains(resolvedField.getFullName())) {
            return false;
        }

        if (!hasThisOnLeft ||
            currentType.isStatic() ||
            node.getParent() instanceof AssignmentExpression && node.getRole() == AssignmentExpression.LEFT_ROLE ||
            resolvedField == null ||
            !resolvedField.isSynthetic()) {

            return tryInsertOuterClassReference(node, reference);
        }

        if (node.getParent() instanceof MemberReferenceExpression &&
            tryIntroduceOuterClassReference((MemberReferenceExpression) node.getParent(), true)) {

            return true;
        }

        replaceWithOuterThis(node, field.getFieldType());

        return true;
    }

    /** Replaces a reference to the field of an outer instance by {@code Outer.this}. */
    private static void replaceWithOuterThis(final MemberReferenceExpression node, final TypeReference outerTypeReference) {
        final SimpleType outerType;

        final TypeDefinition resolvedOuterType = outerTypeReference.resolve();

        if (resolvedOuterType != null && resolvedOuterType.isAnonymous()) {
            if (tryReferenceBySimpleName(node.getParent(), resolvedOuterType)) {
                return;
            }

            if (resolvedOuterType.getExplicitInterfaces().isEmpty()) {
                outerType = new SimpleType(resolvedOuterType.getBaseType().getSimpleName());
                outerType.putUserData(Keys.ANONYMOUS_BASE_TYPE_REFERENCE, resolvedOuterType.getBaseType());
            }
            else {
                outerType = new SimpleType(resolvedOuterType.getExplicitInterfaces().get(0).getSimpleName());
                outerType.putUserData(Keys.ANONYMOUS_BASE_TYPE_REFERENCE, resolvedOuterType.getExplicitInterfaces().get(0));
            }
        }
        else {
            if (resolvedOuterType != null) {
                outerType = new SimpleType(resolvedOuterType.getSimpleName());
            }
            else {
                outerType = new SimpleType(outerTypeReference.getSimpleName());
            }
        }

        outerType.putUserData(Keys.TYPE_REFERENCE, outerTypeReference);

        final ThisReferenceExpression replacement = new ThisReferenceExpression(node.getOffset());

        replacement.setTarget(new TypeReferenceExpression(node.getOffset(), outerType));
        replacement.putUserData(Keys.TYPE_REFERENCE, outerTypeReference);

        node.replaceWith(replacement);
    }

    /**
     * An anonymous class has no name with which {@code this} could be qualified, so the members it
     * declares can only be referred to by their simple names from the classes it encloses.
     */
    private static boolean tryReferenceBySimpleName(final AstNode node, final TypeDefinition anonymousType) {
        if (!(node instanceof MemberReferenceExpression)) {
            return false;
        }

        final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null || !MetadataResolver.areEquivalent(anonymousType, member.getDeclaringType())) {
            return false;
        }

        final String name = ((MemberReferenceExpression) node).getMemberName();

        // Variables of the same name in scope would capture the simple name: they have to be renamed first,
        // the nearest one at a time, as each hides the next.
        for (int shadowed = 0; shadowed < MAX_SHADOWING_VARIABLES; shadowed++) {
            final Object shadowing = shadowingVariable(node, name);

            if (shadowing == null) {
                break;
            }

            if (!renameShadowing(node, name, shadowing)) {
                return false;
            }
        }

        if (shadowingVariable(node, name) != null) {
            return false;
        }

        final IdentifierExpression identifier = new IdentifierExpression(
            ((MemberReferenceExpression) node).getOffset(),
            name
        );

        identifier.putUserData(Keys.MEMBER_REFERENCE, member);
        node.replaceWith(identifier);

        return true;
    }

    private static final int MAX_SHADOWING_VARIABLES = 8;

    private static Object shadowingVariable(final AstNode node, final String name) {
        final NameResolveResult existing = JavaNameResolver.resolve(name, node);

        return existing.hasMatch() ? firstOrDefault(
            existing.getCandidates(),
            candidate -> candidate instanceof Variable || candidate instanceof ParameterDefinition
        ) : null;
    }

    /**
     * Renames the variable which declares a name, and its uses, in the method or lambda which declares it.
     * Returns {@code false} when no such scope is found.
     */
    private static boolean renameShadowing(final AstNode node, final String name, final Object shadowing) {
        final AstNode scope = declaringScope(node, name, shadowing);

        if (scope == null) {
            return false;
        }

        final List<AstNode> bound = boundTo(scope, name, shadowing);

        String replacement = name + "2";

        for (int i = 3; !isFree(replacement, node, scope, bound); i++) {
            replacement = name + i;
        }

        for (final AstNode declaration : bound) {
            rename(declaration, replacement);
        }

        if (shadowing instanceof Variable) {
            ((Variable) shadowing).setName(replacement);
        }

        return true;
    }

    /** The nearest method or lambda around a node which declares the variable itself, not another of the same name. */
    private static AstNode declaringScope(final AstNode node, final String name, final Object shadowing) {
        for (AstNode ancestor = node.getParent(); ancestor != null && !ancestor.isNull(); ancestor = ancestor.getParent()) {
            if ((ancestor instanceof MethodDeclaration || ancestor instanceof ConstructorDeclaration || ancestor instanceof LambdaExpression) &&
                declaresVariable(ancestor, name, shadowing)) {

                return ancestor;
            }
        }

        return null;
    }

    /** The declaration of a variable and its uses in a scope. */
    private static List<AstNode> boundTo(final AstNode scope, final String name, final Object shadowing) {
        final List<AstNode> bound = new ArrayList<>();

        for (final AstNode descendant : scope.getDescendantsAndSelf()) {
            if ((declaredName(descendant) != null || descendant instanceof IdentifierExpression) &&
                isBoundTo(descendant, shadowing) &&
                (!(descendant instanceof IdentifierExpression) || name.equals(((IdentifierExpression) descendant).getIdentifier()))) {

                bound.add(descendant);
            }
        }

        return bound;
    }

    private static void rename(final AstNode declarationOrUse, final String replacement) {
        if (declarationOrUse instanceof ParameterDeclaration) {
            ((ParameterDeclaration) declarationOrUse).setName(replacement);
        }
        else if (declarationOrUse instanceof VariableInitializer) {
            ((VariableInitializer) declarationOrUse).setName(replacement);
        }
        else if (declarationOrUse instanceof CatchClause) {
            ((CatchClause) declarationOrUse).setVariableName(replacement);
        }
        else if (declarationOrUse instanceof ForEachStatement) {
            ((ForEachStatement) declarationOrUse).setVariableName(replacement);
        }
        else {
            ((IdentifierExpression) declarationOrUse).setIdentifier(replacement);
        }
    }

    /** Tells whether a name can replace another without being declared nearby or captured by something at a use. */
    private static boolean isFree(final String name, final AstNode node, final AstNode scope, final List<AstNode> bound) {
        if (declares(scope, name) || JavaNameResolver.resolve(name, node).hasMatch()) {
            return false;
        }

        for (final AstNode use : bound) {
            if (use instanceof IdentifierExpression && JavaNameResolver.resolve(name, use).hasMatch()) {
                return false;
            }
        }

        return true;
    }

    /** Tells whether a declaration or a use is of the variable itself, not of another which has the same name. */
    private static boolean isBoundTo(final AstNode node, final Object shadowing) {
        final Variable variable = node.getUserData(Keys.VARIABLE);

        if (variable != null && (variable == shadowing ||
                                 variable.getOriginalParameter() != null && variable.getOriginalParameter() == shadowing)) {
            return true;
        }

        return node instanceof ParameterDeclaration && node.getUserData(Keys.PARAMETER_DEFINITION) == shadowing ||
               node instanceof VariableInitializer && node.getParent().getUserData(Keys.VARIABLE) == shadowing;
    }

    private static boolean declaresVariable(final AstNode scope, final String name, final Object variable) {
        for (final AstNode descendant : scope.getDescendantsAndSelf()) {
            if (name.equals(declaredName(descendant)) && isBoundTo(descendant, variable)) {

                return true;
            }
        }

        return false;
    }

    private static boolean declares(final AstNode scope, final String name) {
        for (final AstNode descendant : scope.getDescendantsAndSelf()) {
            if (name.equals(declaredName(descendant))) {
                return true;
            }
        }

        return false;
    }

    /** The name a node declares as a parameter, a variable, a caught exception or a loop variable. */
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

        return node instanceof ForEachStatement ? ((ForEachStatement) node).getVariableName() : null;
    }

    @Override
    public Void visitIdentifierExpression(final IdentifierExpression node, final Void data) {
        final Variable variable = node.getUserData(Keys.VARIABLE);

        if (variable != null &&
            variable.isParameter() &&
            _parametersToRemove.contains(variable.getOriginalParameter())) {

            final ParameterDefinition parameter = variable.getOriginalParameter();

            assert parameter != null;

            final TypeReference parameterType = parameter.getParameterType();

            if (!MetadataResolver.areEquivalent(context.getCurrentType(), parameterType) &&
                isContextWithinTypeInstance(parameterType)) {

                final TypeDefinition resolvedType = parameterType.resolve();
                final TypeReference declaredType;

                if (resolvedType != null && resolvedType.isAnonymous()) {
                    if (resolvedType.getExplicitInterfaces().isEmpty()) {
                        declaredType = resolvedType.getBaseType();
                    }
                    else {
                        declaredType = resolvedType.getExplicitInterfaces().get(0);
                    }
                }
                else {
                    declaredType = parameterType;
                }

                final SimpleType outerType = new SimpleType(declaredType.getSimpleName());

                outerType.putUserData(Keys.TYPE_REFERENCE, declaredType);

                final ThisReferenceExpression thisReference = new ThisReferenceExpression(node.getOffset());

                thisReference.setTarget(new TypeReferenceExpression(node.getOffset(), outerType));
                node.replaceWith(thisReference);

                return null;
            }
        }

        return super.visitIdentifierExpression(node, data);
    }

    private boolean tryInsertOuterClassReference(final MemberReferenceExpression node, final MemberReference reference) {
        if (node == null || reference == null) {
            return false;
        }

        if (!(node.getTarget() instanceof ThisReferenceExpression)) {
            return false;
        }
        else if (!node.getChildByRole(Roles.TARGET_EXPRESSION).isNull()) {
            return false;
        }

        final TypeReference declaringType = reference.getDeclaringType();

        if (MetadataResolver.areEquivalent(context.getCurrentType(), declaringType) ||
            !isContextWithinTypeInstance(declaringType)) {

            return false;
        }

        final TypeDefinition resolvedType = declaringType.resolve();
        final TypeReference declaredType;

        if (resolvedType != null && resolvedType.isAnonymous()) {
            if (resolvedType.getExplicitInterfaces().isEmpty()) {
                declaredType = resolvedType.getBaseType();
            }
            else {
                declaredType = resolvedType.getExplicitInterfaces().get(0);
            }
        }
        else {
            declaredType = declaringType;
        }

        final SimpleType outerType = new SimpleType(declaredType.getSimpleName());

        outerType.putUserData(Keys.TYPE_REFERENCE, declaredType);

        final ThisReferenceExpression thisReference;

        if (node.getTarget() instanceof ThisReferenceExpression) {
            thisReference = (ThisReferenceExpression) node.getTarget();
            thisReference.setTarget(new TypeReferenceExpression(node.getOffset(), outerType));
        }

        return true;
    }

    // <editor-fold defaultstate="collapsed" desc="PhaseOneVisitor Class">

    private class PhaseOneVisitor extends ContextTrackingVisitor<Void> {
        private PhaseOneVisitor() {
            super(IntroduceOuterClassReferencesTransform.this.context);
        }

        /**
         * The first parameter of a constructor of an inner class is the enclosing instance, which the source does
         * not show.  Most of the time the constructor stores it in a field, which is what removes it; but javac 18
         * and later keeps no field for an instance which the class does not use outside of its constructors, and
         * a constructor which delegates to another one passes it on instead of keeping it.
         */
        @Override
        public Void visitConstructorDeclaration(final ConstructorDeclaration node, final Void p) {
            super.visitConstructorDeclaration(node, p);

            final TypeDefinition currentType = context.getCurrentType();

            if (context.getSettings().getShowSyntheticMembers() ||
                currentType.isStatic() || currentType.isAnonymous()) {

                return null;
            }

            final MethodDefinition constructor = node.getUserData(Keys.METHOD_DEFINITION);
            final boolean isLocal = currentType.isLocalClass();

            if (constructor == null ||
                isLocal && !LocalClassHelper.hasEnclosingInstanceParameter(constructor) ||
                !isLocal && !currentType.isInnerClass()) {

                return null;
            }

            // An explicit receiver parameter, which has no definition, may come before the enclosing instance.  The
            // one of a local class may be gone already, along with the field which held it.
            final ParameterDeclaration declaration = firstOrDefault(
                node.getParameters(),
                d -> d.getUserData(Keys.PARAMETER_DEFINITION) != null &&
                     (!isLocal || d.getUserData(Keys.PARAMETER_DEFINITION) == constructor.getParameters().get(0))
            );
            final ParameterDefinition parameter = declaration != null ? declaration.getUserData(Keys.PARAMETER_DEFINITION) : null;

            if (parameter == null || _parametersToRemove.contains(parameter)) {
                return null;
            }

            _parametersToRemove.add(parameter);
            _nodesToRemove.add(declaration);
            removePassedOnEnclosingInstance(node, parameter);

            return null;
        }

        private void removePassedOnEnclosingInstance(final ConstructorDeclaration node, final ParameterDefinition parameter) {
            final Statement first = firstOrDefault(node.getBody().getStatements());

            if (!(first instanceof ExpressionStatement)) {
                return;
            }

            final Expression call = ((ExpressionStatement) first).getExpression();

            if (!(call instanceof InvocationExpression) ||
                !(((InvocationExpression) call).getTarget() instanceof ThisReferenceExpression)) {

                return;
            }

            // The call passes the enclosing instance on as its first argument.
            final Expression argument = ((InvocationExpression) call).getArguments().firstOrNullObject();
            final Variable variable = argument.getUserData(Keys.VARIABLE);

            if (Optional.ofNullable(variable).map(Variable::getOriginalParameter).orElse(null) == parameter) {
                // At once: the identifier would otherwise be written as Outer.this before the nodes are removed.
                argument.remove();
            }
        }

        @Override
        public Void visitAssignmentExpression(final AssignmentExpression node, final Void p) {
            super.visitAssignmentExpression(node, p);

            final TypeDefinition currentType = context.getCurrentType();

            if (context.getSettings().getShowSyntheticMembers() ||
                context.getCurrentMethod() == null ||
                !context.getCurrentMethod().isConstructor() ||
                !currentType.isInnerClass() && !currentType.isLocalClass()) {

                return null;
            }

            final Expression left = node.getLeft();
            final Expression right = node.getRight();

            if (left instanceof MemberReferenceExpression && right instanceof IdentifierExpression) {
                final Variable variable = right.getUserData(Keys.VARIABLE);

                if (variable == null || !variable.isParameter()) {
                    return null;
                }

                final MemberReferenceExpression memberReference = (MemberReferenceExpression) left;
                final MemberReference member = memberReference.getUserData(Keys.MEMBER_REFERENCE);

                if (member instanceof FieldReference &&
                    memberReference.getTarget() instanceof ThisReferenceExpression) {

                    final FieldDefinition resolvedField = ((FieldReference) member).resolve();

                    if (resolvedField != null &&
                        resolvedField.isSynthetic() &&
                        MetadataResolver.areEquivalent(resolvedField.getFieldType(), currentType.getDeclaringType())) {

                        final ParameterDefinition parameter = variable.getOriginalParameter();

                        assert parameter != null;

                        _outerClassFields.add(resolvedField.getFullName());
                        _parametersToRemove.add(parameter);

                        final ConstructorDeclaration constructorDeclaration = (ConstructorDeclaration) firstOrDefault(
                            node.getAncestorsAndSelf(),
                            Predicates.<AstNode>instanceOf(ConstructorDeclaration.class)
                        );

                        if (constructorDeclaration != null && !constructorDeclaration.isNull()) {
                            // Not by position: an explicit receiver parameter may come first.
                            final ParameterDeclaration parameterToRemove = firstOrDefault(
                                constructorDeclaration.getParameters(),
                                d -> d.getUserData(Keys.PARAMETER_DEFINITION) == parameter
                            );

                            if (parameterToRemove != null) {
                                _nodesToRemove.add(parameterToRemove);
                            }
                        }

                        if (node.getParent() instanceof ExpressionStatement) {
                            _nodesToRemove.add(node.getParent());
                        }
                        else {
                            final TypeReference fieldType = resolvedField.getFieldType();
                            final ThisReferenceExpression replacement = new ThisReferenceExpression(left.getOffset());
                            final SimpleType type = new SimpleType(fieldType.getSimpleName());

                            type.putUserData(Keys.TYPE_REFERENCE, fieldType);
                            replacement.putUserData(Keys.TYPE_REFERENCE, fieldType);
                            replacement.setTarget(new TypeReferenceExpression(left.getOffset(), type));
                            right.replaceWith(replacement);
                        }
                    }
                }
            }

            return null;
        }
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Helper Methods">

    private boolean isContextWithinTypeInstance(final TypeReference type) {
        final MethodReference method = context.getCurrentMethod();

        if (method != null) {
            final MethodDefinition resolvedMethod = method.resolve();

            if (resolvedMethod != null && resolvedMethod.isStatic()) {
                return false;
            }
        }

        final TypeReference scope = context.getCurrentType();

        for (TypeReference current = scope;
             current != null;
             current = current.getDeclaringType()) {

            if (MetadataResolver.areEquivalent(current, type)) {
                return true;
            }

            final TypeDefinition resolved = current.resolve();

            if (resolved != null && resolved.isLocalClass()) {
                final MethodReference declaringMethod = resolved.getDeclaringMethod();

                if (declaringMethod != null) {
                    final MethodDefinition resolvedDeclaringMethod = declaringMethod.resolve();

                    if (resolvedDeclaringMethod != null && resolvedDeclaringMethod.isStatic()) {
                        break;
                    }
                }
            }
        }

        return false;
    }

    // </editor-fold>
}
