/*
 * StaticReferenceSimplifier.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.IMemberDefinition;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Decides whether the type qualifying a reference to a static member may be omitted without
 * changing what the reference means.  When in doubt, the qualifier is kept.
 */
final class StaticReferenceSimplifier {
    private StaticReferenceSimplifier() {
    }

    static boolean canRemoveQualifier(final MemberReferenceExpression node, final TypeDefinition currentType) {
        if (currentType == null || !(node.getTarget() instanceof TypeReferenceExpression) || isInTypeAnnotation(node)) {
            return false;
        }

        final MemberReference member = referencedMember(node);

        if (member instanceof FieldReference) {
            return canRemoveFieldQualifier(node, (FieldReference) member, currentType);
        }

        if (member instanceof MethodReference) {
            return canRemoveMethodQualifier(node, (MethodReference) member, currentType);
        }

        return false;
    }

    /**
     * The method named by the target of a call is recorded on the call itself.
     */
    private static MemberReference referencedMember(final MemberReferenceExpression node) {
        final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null && node.getRole() == Roles.TARGET_EXPRESSION && node.getParent() instanceof InvocationExpression) {
            return node.getParent().getUserData(Keys.MEMBER_REFERENCE);
        }

        return member;
    }

    /**
     * The annotations of a type do not see its members.
     */
    private static boolean isInTypeAnnotation(final AstNode node) {
        for (AstNode n = node.getParent(); n != null && !n.isNull(); n = n.getParent()) {
            if (n instanceof Annotation) {
                return n.getParent() instanceof TypeDeclaration;
            }
        }

        return false;
    }

    private static boolean canRemoveFieldQualifier(
        final MemberReferenceExpression node,
        final FieldReference field,
        final TypeDefinition currentType) {

        final FieldDefinition definition = field.resolve();
        final String name = node.getMemberName();

        if (definition == null || !definition.isStatic() || !StringUtilities.equals(definition.getName(), name)) {
            return false;
        }

        //
        // An initializer may not read a field by its simple name before it is declared or assigned.
        //
        if (isInStaticInitialization(node) &&
            MetadataHelper.isSameType(currentType, definition.getDeclaringType()) &&
            !isAssignmentTarget(node)) {

            return false;
        }

        if (declaresVariable(node, name)) {
            return false;
        }

        //
        // A simple field name is looked up in the innermost enclosing type which has a field of
        // that name, whether or not it can be used from here.
        //
        TypeReference scope = currentType;

        while (scope != null) {
            final TypeDefinition type = scope.resolve();
            final Set<String> visible = new HashSet<>();

            if (type == null || !collectFields(type, name, visible, new HashSet<String>(), type)) {
                return false;
            }

            if (!visible.isEmpty()) {
                return visible.size() == 1 && visible.contains(definition.getDeclaringType().getInternalName());
            }

            scope = enclosingType(type);
        }

        return false;
    }

    /**
     * Collects the types declaring the fields with the given name which are members of a type.
     *
     * @return whether the whole hierarchy could be inspected
     */
    private static boolean collectFields(
        final TypeDefinition type,
        final String name,
        final Set<String> declaringTypes,
        final Set<String> visited,
        final TypeDefinition startingType) {

        if (type == null) {
            return false;
        }

        if (!visited.add(type.getInternalName())) {
            return true;
        }

        for (final FieldDefinition field : type.getDeclaredFields()) {
            if (StringUtilities.equals(field.getName(), name) && !field.isSynthetic()) {
                // A declared field hides those of the supertypes, even where it is not inherited.
                if (type == startingType || isInherited(field, type, startingType)) {
                    declaringTypes.add(type.getInternalName());
                }
                return true;
            }
        }

        final TypeReference baseType = type.getBaseType();

        if (baseType != null && !collectFields(baseType.resolve(), name, declaringTypes, visited, startingType)) {
            return false;
        }

        for (final TypeReference interfaceType : MetadataHelper.getInterfaces(type)) {
            if (!collectFields(interfaceType.resolve(), name, declaringTypes, visited, startingType)) {
                return false;
            }
        }

        return true;
    }

    private static boolean isInherited(final IMemberDefinition member, final TypeDefinition declaringType, final TypeDefinition heir) {
        if (member.isPublic() || member.isProtected()) {
            return true;
        }

        if (member.isPrivate()) {
            return false;
        }

        //
        // A package-private member is only inherited through classes of its own package.
        //
        TypeDefinition type = heir;

        while (type != null && StringUtilities.equals(type.getPackageName(), declaringType.getPackageName())) {
            if (StringUtilities.equals(type.getInternalName(), declaringType.getInternalName())) {
                return true;
            }

            final TypeReference baseType = type.getBaseType();

            type = baseType != null ? baseType.resolve() : null;
        }

        return false;
    }

    private static TypeReference enclosingType(final TypeDefinition type) {
        final MethodReference declaringMethod = type.getDeclaringMethod();

        return declaringMethod != null ? declaringMethod.getDeclaringType() : type.getDeclaringType();
    }

    private static boolean canRemoveMethodQualifier(
        final MemberReferenceExpression node,
        final MethodReference method,
        final TypeDefinition currentType) {

        final MethodDefinition definition = method.resolve();
        final String name = node.getMemberName();

        // Since Java 14, a method named 'yield' can only be invoked through a qualifier.
        if (definition == null ||
            !definition.isStatic() ||
            "yield".equals(name) ||
            !StringUtilities.equals(definition.getName(), name) ||
            !(node.getParent() instanceof InvocationExpression) ||
            node.getRole() != Roles.TARGET_EXPRESSION ||
            !node.getTypeArguments().isEmpty()) {

            return false;
        }

        //
        // A simple method name is looked up in the innermost enclosing type which has a method of
        // that name, so that type must offer exactly the methods which the qualifier offered.
        //
        TypeReference scope = currentType;

        while (scope != null) {
            final TypeDefinition type = scope.resolve();

            if (type == null) {
                return false;
            }

            final Map<String, MethodDefinition> visible = new HashMap<>();

            if (!collectMethods(type, name, visible, new HashSet<String>(), type)) {
                return false;
            }

            if (!visible.isEmpty()) {
                final Map<String, MethodDefinition> expected = new HashMap<>();
                final TypeDefinition declaringType = definition.getDeclaringType();

                return collectMethods(declaringType, name, expected, new HashSet<String>(), declaringType) &&
                       visible.keySet().equals(expected.keySet()) &&
                       (MetadataHelper.isSameType(type, declaringType) || areStatic(visible.values()));
            }

            scope = enclosingType(type);
        }

        return false;
    }

    /**
     * Inherited instance methods may take more specific parameters than in the type declaring
     * them, and be preferred over the static method for it.
     */
    private static boolean areStatic(final Collection<MethodDefinition> methods) {
        for (final MethodDefinition method : methods) {
            if (!method.isStatic()) {
                return false;
            }
        }

        return true;
    }

    /**
     * Collects the declarations of the methods with the given name which are members of a type.
     *
     * @return whether the whole hierarchy could be inspected
     */
    private static boolean collectMethods(
        final TypeDefinition type,
        final String name,
        final Map<String, MethodDefinition> methods,
        final Set<String> visited,
        final TypeDefinition startingType) {

        if (type == null) {
            return false;
        }

        if (!visited.add(type.getInternalName())) {
            return true;
        }

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            // Static interface methods are not inherited.
            if (StringUtilities.equals(method.getName(), name) &&
                !method.isSynthetic() &&
                (type == startingType ||
                 isInherited(method, type, startingType) && !(method.isStatic() && type.isInterface()))) {

                methods.put(type.getInternalName() + method.getErasedSignature(), method);
            }
        }

        final TypeReference baseType = type.getBaseType();

        if (baseType != null && !collectMethods(baseType.resolve(), name, methods, visited, startingType)) {
            return false;
        }

        for (final TypeReference interfaceType : MetadataHelper.getInterfaces(type)) {
            if (!collectMethods(interfaceType.resolve(), name, methods, visited, startingType)) {
                return false;
            }
        }

        return true;
    }

    private static boolean isInStaticInitialization(final AstNode node) {
        for (AstNode n = node.getParent(); n != null && !n.isNull(); n = n.getParent()) {
            if (n instanceof FieldDeclaration) {
                return true;
            }

            if (n instanceof MethodDeclaration) {
                final MethodDefinition method = n.getUserData(Keys.METHOD_DEFINITION);

                if (method != null && method.isTypeInitializer()) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean isAssignmentTarget(final AstNode node) {
        final AstNode parent = node.getParent();

        return parent instanceof AssignmentExpression &&
               ((AssignmentExpression) parent).getOperator() == AssignmentOperatorType.ASSIGN &&
               node.getRole() == AssignmentExpression.LEFT_ROLE;
    }

    /**
     * Whether any member enclosing the reference declares a variable with the given name.  This
     * errs on the side of caution by ignoring where exactly the variable is in scope.
     */
    private static boolean declaresVariable(final AstNode node, final String name) {
        final AstNode member = outermostMember(node);

        if (member == null) {
            return false;
        }

        for (final AstNode n : member.getDescendantsAndSelf()) {
            if (declares(n, name)) {
                return true;
            }
        }

        return false;
    }

    private static AstNode outermostMember(final AstNode node) {
        AstNode member = null;

        for (AstNode n = node; n != null && !n.isNull(); n = n.getParent()) {
            if (n instanceof EntityDeclaration && !(n instanceof TypeDeclaration)) {
                member = n;
            }
        }

        return member;
    }

    private static boolean declares(final AstNode node, final String name) {
        return node instanceof ParameterDeclaration && name.equals(((ParameterDeclaration) node).getName()) ||
               node instanceof VariableInitializer && name.equals(((VariableInitializer) node).getName()) ||
               node instanceof ForEachStatement && name.equals(((ForEachStatement) node).getVariableName()) ||
               node instanceof CatchClause && name.equals(((CatchClause) node).getVariableName()) ||
               node instanceof InstanceOfExpression && name.equals(((InstanceOfExpression) node).getIdentifier().getName());
    }
}
