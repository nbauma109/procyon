/*
 * JavaNameResolver.java
 *
 * Copyright (c) 2014 Mike Strobel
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

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.*;
import com.strobel.core.Predicates;
import com.strobel.core.ReadOnlyList;
import com.strobel.core.StringUtilities;
import com.strobel.core.VerifyArgument;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.patterns.Pattern;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.all;
import static com.strobel.core.CollectionUtilities.any;

public final class JavaNameResolver {
    public static boolean isStaticContext(final AstNode node) {
        return isStaticContext(node, false, true);
    }

    public static boolean isStaticContext(final AstNode node, final boolean topLevelAreStatic, final boolean considerMethods) {
        for (AstNode n = node;
             n != null && !n.isNull();
             n = n.getParent()) {

            if (considerMethods && n instanceof MethodDeclaration) {
                final MethodDefinition method = n.getUserData(Keys.METHOD_DEFINITION);

                if (method != null) {
                    return method.isStatic();
                }
                else {
                    for (final JavaModifierToken modifier : ((MethodDeclaration) n).getModifiers()) {
                        if (modifier.getModifier() == Flags.Flag.STATIC) {
                            return true;
                        }
                    }
                }
            }

            if (n instanceof TypeDeclaration) {
                final TypeDefinition type = n.getUserData(Keys.TYPE_DEFINITION);

                if (type != null) {
                    return type.isStatic() || topLevelAreStatic && !type.isInnerClass();
                }
                else {
                    for (final JavaModifierToken modifier : ((TypeDeclaration) n).getModifiers()) {
                        if (modifier.getModifier() == Flags.Flag.STATIC) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    public static NameResolveResult resolve(final String name, final AstNode node) {
        return new Result(
            NameResolveMode.EXPRESSION,
            resolveCore(node, name, NameResolveMode.EXPRESSION)
        );
    }

    public static NameResolveResult resolveAsType(final String name, final AstNode node) {
        return new Result(
            NameResolveMode.TYPE,
            resolveCore(node, name, NameResolveMode.TYPE)
        );
    }

    /** A name used as an expression is a value when there is one: a type parameter of the same name does not compete. */
    private static Set<Object> valuesBeforeTypes(final Set<Object> results, final NameResolveMode mode) {
        if (mode != NameResolveMode.EXPRESSION || all(results, Predicates.instanceOf(TypeReference.class))) {
            return results;
        }

        final Set<Object> values = new LinkedHashSet<>();

        for (final Object result : results) {
            if (!(result instanceof TypeReference)) {
                values.add(result);
            }
        }

        return values;
    }

    private static List<Object> resolveCore(
        final AstNode location,
        final String name,
        final NameResolveMode mode) {

        final Set<Object> results = FindDeclarationVisitor.resolveName(location, name, mode);

        if (results.isEmpty()) {
            return ReadOnlyList.emptyList();
        }

        return new ReadOnlyList<>(Object.class, valuesBeforeTypes(results, mode));
    }

    private static final class FindDeclarationVisitor implements IAstVisitor<String, Set<Object>> {
        private final NameResolveMode _mode;
        private boolean _isStaticContext;

        FindDeclarationVisitor(final NameResolveMode mode, final boolean isStaticContext) {
            _mode = VerifyArgument.notNull(mode, "mode");
            _isStaticContext = isStaticContext;
        }

        static Set<Object> resolveName(final AstNode node, final String name, final NameResolveMode mode) {
            VerifyArgument.notNull(node, "node");
            VerifyArgument.notNull(name, "name");
            VerifyArgument.notNull(mode, "mode");

            AstNode n = node;
            Set<Object> results = null;

            // A lambda is an expression, but also the scope of its parameters, whatever its body is.
            while (n instanceof Expression && !(n instanceof LambdaExpression)) {
                n = n.getParent();
            }

            if (n == null || n.isNull()) {
                return Collections.emptySet();
            }

            TypeDeclaration lastTypeDeclaration = null;

            // Whether the location is in the header of a class, as its type parameters and supertypes are.
            boolean inHeader = false;

            // Whether n is a statement before the location, not one around it: a loop which is over declares nothing.
            boolean precedesLocation = false;

            final FindDeclarationVisitor visitor = new FindDeclarationVisitor(mode, isStaticContext(node));

            while (n != null && !n.isNull()) {
                if (n instanceof CompilationUnit) {
                    final Set<Object> unitResults = n.acceptVisitor(visitor, name);

                    if (!unitResults.isEmpty()) {
                        if (results == null) {
                            return unitResults;
                        }

                        results.addAll(unitResults);
                    }
                }

                AstNode parent = n.getParent();

                if (n instanceof MethodDeclaration || n instanceof ConstructorDeclaration) {
                    final Set<Object> methodResults = parametersInScope(n, node, n.acceptVisitor(visitor, name));

                    if (!methodResults.isEmpty()) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }
                        results.addAll(methodResults);

                        // The parameters of a method hide those of the lambda around its class: a type parameter does not.
                        if (mode == NameResolveMode.EXPRESSION && any(methodResults, Predicates.instanceOf(ParameterDefinition.class))) {
                            return results;
                        }
                    }

                    final MethodDefinition method = n.getUserData(Keys.METHOD_DEFINITION);

                    if (method != null) {
                        visitor._isStaticContext = method.isStatic();
                    }
                }
                else if (n instanceof TypeDeclaration) {
                    final boolean declaresHeader = mode == NameResolveMode.TYPE && !inHeader && isInHeader(node, (TypeDeclaration) n);
                    final boolean headerScope = declaresHeader || inHeader && mode == NameResolveMode.TYPE;

                    inHeader = headerScope;

                    final Set<Object> typeResults = headerScope ? visitor.visitHeaderScope((TypeDeclaration) n, name, declaresHeader)
                                                                : n.acceptVisitor(visitor, name);

                    if (!typeResults.isEmpty()) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }

                        results.addAll(typeResults);
                        return results;
                    }

                    if (parent instanceof TypeDeclaration) {
                        final TypeDefinition type = n.getUserData(Keys.TYPE_DEFINITION);

                        if (type != null) {
                            visitor._isStaticContext = type.isStatic();
                        }
                    }
                    else if (parent instanceof LocalTypeDeclarationStatement) {
                        n = ((LocalTypeDeclarationStatement) parent).getTypeDeclaration();
                        parent = n.getParent();
                    }

                    lastTypeDeclaration = (TypeDeclaration) n;
                }
                else if (n instanceof CatchClause && isWithin(node, ((CatchClause) n).getBody()) ||
                         n instanceof LambdaExpression && isWithin(node, ((LambdaExpression) n).getBody())) {
                    // The exception variable and the lambda parameters are visible throughout their bodies.
                    final Set<Object> scopeResults = n.acceptVisitor(visitor, name);

                    if (!scopeResults.isEmpty()) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }

                        results.addAll(scopeResults);

                        if (mode == NameResolveMode.EXPRESSION) {
                            return results;
                        }
                    }
                }
                else if (n instanceof Statement) {
                    final Statement s = (Statement) n;
                    final boolean scoped = precedesLocation && (s instanceof ForStatement || s instanceof ForEachStatement);
                    final Set<Object> statementResults = scoped ? Collections.<Object>emptySet() : s.acceptVisitor(visitor, name);

                    if (!statementResults.isEmpty()) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }

                        results.addAll(statementResults);

                        if (mode == NameResolveMode.EXPRESSION ||
                            mode == NameResolveMode.TYPE && any(results, Predicates.instanceOf(TypeReference.class))) {

                            return results;
                        }
                    }

                    final Statement previousStatement = ((Statement) n).getPreviousStatement();

                    if (previousStatement != null) {
                        n = previousStatement;
                        precedesLocation = true;
                        continue;
                    }
                }

                n = parent;
                precedesLocation = false;
            }

            if (results != null) {
                return results;
            }

            // What the classes inherit is not in scope in the header of a class either.
            if (lastTypeDeclaration != null && !inHeader) {
                return visitor.searchUpScope(
                    name,
                    lastTypeDeclaration.getUserData(Keys.TYPE_DEFINITION),
                    new LinkedHashSet<>(),
                    true
                );
            }

            return Collections.emptySet();
        }

        /**
         * Tells whether a node is in the header of a class: its type parameters and the clauses which name
         * its supertypes (not the permits clause of a sealed class, where its member types are in scope).
         * The member types of the class are not in scope there, and javac does not find
         * the ones which the class inherits, nor those which the class around it inherits, while it works out
         * what the supertypes are.
         */
        private static boolean isInHeader(final AstNode node, final TypeDeclaration declaration) {
            AstNode child = node;

            while (child != null && child.getParent() != declaration) {
                child = child.getParent();
            }

            return child != null &&
                   (child.getRole() == Roles.ANNOTATION ||
                    child.getRole() == Roles.TYPE_PARAMETER ||
                    child.getRole() == Roles.BASE_TYPE ||
                    child.getRole() == Roles.IMPLEMENTED_INTERFACE);
        }

        /**
         * The names which a class declaration makes known to its header, or to a header which it encloses: its
         * own name, its type parameters, and the member types which it declares unless the header is its own.
         */
        private Set<Object> visitHeaderScope(final TypeDeclaration node, final String name, final boolean ownHeader) {
            final Set<Object> results = new LinkedHashSet<>();
            final TypeDefinition definition = node.getUserData(Keys.TYPE_DEFINITION);

            if (definition != null && StringUtilities.equals(node.getName(), name)) {
                results.add(definition);
            }

            addTypeParameters(node, name, results);

            if (!ownHeader) {
                addDeclaredTypes(node, name, results);

                // An inner class which is inherited carries the type arguments of its owner, and only its simple
                // name does: Outer.Inner would be raw.
                if (results.isEmpty()) {
                    addInheritedInnerClasses(definition, name, results);
                }
            }

            return results;
        }

        private static void addTypeParameters(final TypeDeclaration node, final String name, final Set<Object> results) {
            for (final TypeParameterDeclaration parameter : node.getTypeParameters()) {
                final TypeDefinition variable = parameter.getUserData(Keys.TYPE_DEFINITION);

                if (variable != null && StringUtilities.equals(variable.getName(), name)) {
                    results.add(variable);
                }
            }
        }

        private static void addDeclaredTypes(final TypeDeclaration node, final String name, final Set<Object> results) {
            for (final EntityDeclaration member : node.getMembers()) {
                if (member instanceof TypeDeclaration) {
                    final TypeDeclaration declaration = (TypeDeclaration) member;
                    final TypeDefinition declared = declaration.getUserData(Keys.TYPE_DEFINITION);

                    if (declared != null && StringUtilities.equals(declaration.getName(), name)) {
                        results.add(declared);
                    }
                }
            }
        }

        private void addInheritedInnerClasses(final TypeDefinition definition, final String name, final Set<Object> results) {
            for (final Object inherited : searchUpScope(name, definition, new LinkedHashSet<>(), false)) {
                if (inherited instanceof TypeDefinition && ((TypeDefinition) inherited).isInnerClass() && !((TypeDefinition) inherited).isStatic()) {
                    results.add(inherited);
                }
            }
        }

        /** The parameters of a method or constructor are in scope in its body, not in the annotations around it. */
        private static Set<Object> parametersInScope(final AstNode declaration, final AstNode location, final Set<Object> found) {
            final AstNode body = declaration instanceof MethodDeclaration ? ((MethodDeclaration) declaration).getBody()
                                                                          : ((ConstructorDeclaration) declaration).getBody();

            // A local class which is not yet placed in the body hangs from the declaration itself.
            if (isWithin(location, body) || isInLocalType(location, declaration)) {
                return found;
            }

            final Set<Object> outside = new LinkedHashSet<>();

            for (final Object result : found) {
                if (!(result instanceof ParameterDefinition)) {
                    outside.add(result);
                }
            }

            return outside;
        }

        private static boolean isInLocalType(final AstNode location, final AstNode declaration) {
            for (AstNode current = location; current != null && !current.isNull(); current = current.getParent()) {
                if (current instanceof TypeDeclaration && current.getParent() == declaration) {
                    return true;
                }
            }

            return false;
        }

        private static boolean isWithin(final AstNode node, final AstNode ancestor) {
            for (AstNode current = node; current != null && !current.isNull(); current = current.getParent()) {
                if (current == ancestor) {
                    return true;
                }
            }

            return false;
        }

        private Set<Object> searchUpScope(
            final String name,
            final TypeDefinition type,
            final Set<String> visitedTypes,
            final boolean searchGenericParameters) {

            if (type == null || visitedTypes.contains(type.getInternalName())) {
                return Collections.emptySet();
            }

            Set<Object> results = null;

            if (_mode == NameResolveMode.EXPRESSION) {
                for (final FieldDefinition f : type.getDeclaredFields()) {
                    if (StringUtilities.equals(f.getName(), name) && (!_isStaticContext || f.isStatic())) {
                        return Collections.<Object>singleton(f);
                    }
                }
            }

            if (StringUtilities.equals(type.getSimpleName(), name)) {
                results = new LinkedHashSet<>();
                results.add(type);
            }

            if (searchGenericParameters) {
                for (final GenericParameter gp : type.getGenericParameters()) {
                    if (StringUtilities.equals(gp.getName(), name)) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }
                        results.add(gp);
                    }
                }
            }

            for (final TypeDefinition declaredType : type.getDeclaredTypes()) {
                if (StringUtilities.equals(declaredType.getSimpleName(), name)) {
                    if (results == null) {
                        results = new LinkedHashSet<>();
                    }

                    results.add(declaredType);
                }
            }

            if (results != null && !results.isEmpty()) {
                return results;
            }

            final TypeReference baseType = type.getBaseType();

            if (baseType != null) {
                final TypeDefinition resolvedBaseType = baseType.resolve();

                if (resolvedBaseType != null) {
                    final Set<Object> baseTypeResults = searchUpScope(name, resolvedBaseType, visitedTypes, false);

                    if (baseTypeResults != null && !baseTypeResults.isEmpty()) {
                        if (results == null) {
                            results = baseTypeResults instanceof LinkedHashSet<?> ? baseTypeResults
                                                                                  : new LinkedHashSet<>(baseTypeResults);
                        }
                        else {
                            results.addAll(baseTypeResults);
                        }
                    }
                }
            }

            for (final TypeReference ifType : MetadataHelper.getInterfaces(type)) {
                final TypeDefinition resultIfType = ifType.resolve();

                if (resultIfType != null) {
                    final Set<Object> ifTypeResults = searchUpScope(name, resultIfType, visitedTypes, false);

                    if (ifTypeResults != null && !ifTypeResults.isEmpty()) {
                        if (results == null) {
                            results = ifTypeResults instanceof LinkedHashSet<?> ? ifTypeResults
                                                                                : new LinkedHashSet<>(ifTypeResults);
                        }
                        else {
                            results.addAll(ifTypeResults);
                        }
                    }
                }
            }

            final MethodReference declaringMethod = type.getDeclaringMethod();

            if (declaringMethod != null) {
                final TypeReference declaringType = declaringMethod.getDeclaringType();

                if (declaringType != null) {
                    final TypeDefinition resolvedType = declaringType.resolve();

                    if (resolvedType != null) {
                        final Set<Object> declaringTypeResults = searchUpScope(name, resolvedType, visitedTypes, true);

                        if (declaringTypeResults != null && !declaringTypeResults.isEmpty()) {
                            if (results == null) {
                                results = declaringTypeResults instanceof LinkedHashSet<?> ? declaringTypeResults
                                                                                           : new LinkedHashSet<>(declaringTypeResults);
                            }
                            else {
                                results.addAll(declaringTypeResults);
                            }
                        }
                    }
                    else if (StringUtilities.equals(declaringType.getSimpleName(), name)) {
                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }
                        results.add(declaringType);
                    }
                }
            }

            final TypeReference declaringType = type.getDeclaringType();

            if (declaringType != null) {
                final TypeDefinition resolvedType = declaringType.resolve();

                if (resolvedType != null) {
                    final Set<Object> declaringTypeResults = searchUpScope(name, resolvedType, visitedTypes, true);

                    if (declaringTypeResults != null && !declaringTypeResults.isEmpty()) {
                        if (results == null) {
                            results = declaringTypeResults instanceof LinkedHashSet<?> ? declaringTypeResults
                                                                                       : new LinkedHashSet<>(declaringTypeResults);
                        }
                        else {
                            results.addAll(declaringTypeResults);
                        }
                    }
                }
                else if (StringUtilities.equals(declaringType.getSimpleName(), name)) {
                    if (results == null) {
                        results = new LinkedHashSet<>();
                    }
                    results.add(declaringType);
                }
            }

            if (results != null) {
                return results;
            }

            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitComment(final Comment node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitPatternPlaceholder(final AstNode node, final Pattern pattern, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitInvocationExpression(final InvocationExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitTypeReference(final TypeReferenceExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitJavaTokenNode(final JavaTokenNode node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitMemberReferenceExpression(final MemberReferenceExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitIdentifier(final Identifier node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitNullReferenceExpression(final NullReferenceExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitThisReferenceExpression(final ThisReferenceExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSuperReferenceExpression(final SuperReferenceExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitClassOfExpression(final ClassOfExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitBlockStatement(final BlockStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitExpressionStatement(final ExpressionStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitBreakStatement(final BreakStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitContinueStatement(final ContinueStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitDoWhileStatement(final DoWhileStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitEmptyStatement(final EmptyStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitIfElseStatement(final IfElseStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitLabelStatement(final LabelStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitLabeledStatement(final LabeledStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitReturnStatement(final ReturnStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSwitchStatement(final SwitchStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSwitchSection(final SwitchSection node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSwitchExpression(final SwitchExpression node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSwitchExpressionArm(final SwitchExpressionArm node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitCaseLabel(final CaseLabel node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitThrowStatement(final ThrowStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitCatchClause(final CatchClause node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION && StringUtilities.equals(node.getVariableName(), name)) {
                final Variable exceptionVariable = node.getUserData(Keys.VARIABLE);

                if (exceptionVariable != null) {
                    return Collections.<Object>singleton(exceptionVariable);
                }
            }
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitAnnotation(final Annotation node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitNewLine(final NewLineNode node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitVariableDeclaration(final VariableDeclarationStatement node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION) {
                final VariableInitializer v = node.getVariable(name);

                if (v != null && !v.isNull()) {
                    // The declaration carries the variable it was made for; its initializer may not.
                    Variable variable = v.getUserData(Keys.VARIABLE);

                    if (variable == null) {
                        variable = node.getUserData(Keys.VARIABLE);
                    }

                    if (variable != null) {
                        return Collections.<Object>singleton(variable);
                    }
                }
            }
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitVariableInitializer(final VariableInitializer node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitText(final TextNode node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitImportDeclaration(final ImportDeclaration node, final String name) {
            final TypeReference importedType = node.getUserData(Keys.TYPE_REFERENCE);

            if (importedType != null &&
                (StringUtilities.equals(importedType.getSimpleName(), name) || StringUtilities.equals(importedType.getFullName(), name))) {

                return Collections.<Object>singleton(importedType);
            }

            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSimpleType(final SimpleType node, final String name) {
            if (StringUtilities.equals(node.getIdentifier(), name)) {
                return Collections.<Object>singleton(node.toTypeReference());
            }
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitIntersectionType(final IntersectionType node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitUnionType(final UnionType node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitMethodDeclaration(final MethodDeclaration node, final String name) {
            Set<Object> results = null;

            if (_mode == NameResolveMode.EXPRESSION) {
                for (final ParameterDeclaration p : node.getParameters()) {
                    if (StringUtilities.equals(p.getName(), name)) {
                        final ParameterDefinition pd = p.getUserData(Keys.PARAMETER_DEFINITION);

                        if (pd == null) {
                            continue;
                        }

                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }

                        results.add(pd);
                    }
                }
            }

            for (final TypeParameterDeclaration tp : node.getTypeParameters()) {
                final TypeDefinition gp = tp.getUserData(Keys.TYPE_DEFINITION);

                if (gp != null && StringUtilities.equals(gp.getName(), name)) {
                    if (results == null) {
                        results = new LinkedHashSet<>();
                    }
                    results.add(gp);
                }
            }

            if (results != null) {
                return results;
            }

            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitInitializerBlock(final InstanceInitializer node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitConstructorDeclaration(final ConstructorDeclaration node, final String name) {
            if (_mode != NameResolveMode.EXPRESSION) {
                return Collections.emptySet();
            }

            final Set<Object> results = new LinkedHashSet<>();

            for (final ParameterDeclaration p : node.getParameters()) {
                final ParameterDefinition definition = p.getUserData(Keys.PARAMETER_DEFINITION);

                if (definition != null && StringUtilities.equals(p.getName(), name)) {
                    results.add(definition);
                }
            }

            return results;
        }

        @Override
        public Set<Object> visitTypeParameterDeclaration(final TypeParameterDeclaration node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitParameterDeclaration(final ParameterDeclaration node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitFieldDeclaration(final FieldDeclaration node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION && StringUtilities.equals(node.getName(), name)) {
                final FieldDefinition f = node.getUserData(Keys.FIELD_DEFINITION);

                if (f != null && (!_isStaticContext || f.isStatic())) {
                    return Collections.<Object>singleton(f);
                }
            }
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitTypeDeclaration(final TypeDeclaration node, final String name) {
            Set<Object> results = null;

            if (_mode == NameResolveMode.EXPRESSION) {
                for (final EntityDeclaration member : node.getMembers()) {
                    if (member instanceof FieldDeclaration) {
                        final Set<Object> fieldResults = member.acceptVisitor(this, name);

                        if (fieldResults.isEmpty()) {
                            continue;
                        }

                        return fieldResults;
                    }
                }
            }

            if (StringUtilities.equals(node.getName(), name)) {
                final TypeDefinition typeDefinition = node.getUserData(Keys.TYPE_DEFINITION);

                if (typeDefinition != null) {
                    results = new LinkedHashSet<>();
                    results.add(typeDefinition);
                }
            }

            for (final EntityDeclaration member : node.getMembers()) {
                if (member instanceof TypeDeclaration) {
                    final TypeDeclaration td = (TypeDeclaration) member;

                    if (StringUtilities.equals(td.getName(), name)) {
                        final TypeDefinition t = td.getUserData(Keys.TYPE_DEFINITION);

                        if (t == null) {
                            continue;
                        }

                        if (results == null) {
                            results = new LinkedHashSet<>();
                        }

                        results.add(t);
                    }
                }
            }

            if (_mode == NameResolveMode.TYPE && results != null && !results.isEmpty()) {
                return results;
            }

            for (final TypeParameterDeclaration tp : node.getTypeParameters()) {
                final TypeDefinition gp = tp.getUserData(Keys.TYPE_DEFINITION);

                if (gp != null && StringUtilities.equals(gp.getName(), name)) {
                    if (results == null) {
                        results = new LinkedHashSet<>();
                    }
                    results.add(gp);
                }
            }

            if (results != null && !results.isEmpty()) {
                return results;
            }

            return searchUpScope(
                name,
                node.getUserData(Keys.TYPE_DEFINITION),
                new LinkedHashSet<>(),
                true
            );
        }

        @Override
        public Set<Object> visitModuleDeclaration(final ModuleDeclaration node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitLocalTypeDeclarationStatement(final LocalTypeDeclarationStatement node, final String name) {
            final TypeDeclaration typeDeclaration = node.getTypeDeclaration();

            if (typeDeclaration.isNull()) {
                return Collections.emptySet();
            }

            if (StringUtilities.equals(typeDeclaration.getName(), name)) {
                final TypeDefinition type = typeDeclaration.getUserData(Keys.TYPE_DEFINITION);

                if (type != null) {
                    return Collections.<Object>singleton(type);
                }
            }

            return searchUpScope(
                name,
                typeDeclaration.getUserData(Keys.TYPE_DEFINITION),
                new LinkedHashSet<>(),
                true
            );
        }

        @Override
        public Set<Object> visitInlinedBytecode(final InlinedBytecodeExpression node, final String data) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitBytecodeConstant(final BytecodeConstant node, final String data) {
            return Collections.emptySet();
        }

        /**
         * The unit declares the names of its top-level types only: their members, inherited or not, are not in
         * its scope.  A member type which is written on its own still sees the types of those around it.
         */
        private Set<Object> typesOfTheUnit(final CompilationUnit node, final String name) {
            final Set<Object> results = new LinkedHashSet<>();

            for (final TypeDeclaration typeDeclaration : node.getTypes()) {
                final TypeDefinition definition = typeDeclaration.getUserData(Keys.TYPE_DEFINITION);

                if (definition != null && definition.getDeclaringType() == null) {
                    if (StringUtilities.equals(typeDeclaration.getName(), name)) {
                        results.add(definition);
                    }
                }
                else {
                    addTypes(typeDeclaration.acceptVisitor(this, name), results);
                }
            }

            return results;
        }

        private static void addTypes(final Set<Object> found, final Set<Object> types) {
            for (final Object result : found) {
                if (result instanceof TypeReference) {
                    types.add(result);
                }
            }
        }

        @Override
        public Set<Object> visitCompilationUnit(final CompilationUnit node, final String name) {
            final Set<Object> results = typesOfTheUnit(node, name);

            for (final ImportDeclaration typeImport : node.getImports()) {
                results.addAll(typeImport.acceptVisitor(this, name));
            }

            if (results.isEmpty()) {
                return Collections.emptySet();
            }

            return results;
        }

        @Override
        public Set<Object> visitPackageDeclaration(final PackageDeclaration node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitArraySpecifier(final ArraySpecifier node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitComposedType(final ComposedType node, final String name) {
            return node.getBaseType().acceptVisitor(this, name);
        }

        @Override
        public Set<Object> visitWhileStatement(final WhileStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitPrimitiveExpression(final PrimitiveExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitCastExpression(final CastExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitBinaryOperatorExpression(final BinaryOperatorExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitInstanceOfExpression(final InstanceOfExpression node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION && StringUtilities.equals(node.getIdentifier().getName(), name)) {
                final Variable variable = node.getUserData(Keys.VARIABLE);

                if (variable != null) {
                    return Collections.<Object>singleton(variable);
                }
            }
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitIndexerExpression(final IndexerExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitIdentifierExpression(final IdentifierExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitUnaryOperatorExpression(final UnaryOperatorExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitConditionalExpression(final ConditionalExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitArrayInitializerExpression(final ArrayInitializerExpression arrayInitializerExpression, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitObjectCreationExpression(final ObjectCreationExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitArrayCreationExpression(final ArrayCreationExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitAssignmentExpression(final AssignmentExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitForStatement(final ForStatement node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION) {
                Set<Object> results = null;

                for (final Statement initializer : node.getInitializers()) {
                    final Set<Object> initializerResults = initializer.acceptVisitor(this, name);

                    if (initializerResults.isEmpty()) {
                        continue;
                    }

                    if (results == null) {
                        results = new LinkedHashSet<>();
                    }

                    results.addAll(initializerResults);
                }

                if (results != null) {
                    return results;
                }
            }

            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitForEachStatement(final ForEachStatement node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION && StringUtilities.equals(node.getVariableName(), name)) {
                final Variable v = node.getUserData(Keys.VARIABLE);

                if (v != null) {
                    return Collections.<Object>singleton(v);
                }
            }

            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitTryCatchStatement(final TryCatchStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitGotoStatement(final GotoStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitParenthesizedExpression(final ParenthesizedExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitSynchronizedStatement(final SynchronizedStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitAnonymousObjectCreationExpression(final AnonymousObjectCreationExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitWildcardType(final WildcardType node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitMethodGroupExpression(final MethodGroupExpression node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitEnumValueDeclaration(final EnumValueDeclaration node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitAssertStatement(final AssertStatement node, final String name) {
            return Collections.emptySet();
        }

        @Override
        public Set<Object> visitLambdaExpression(final LambdaExpression node, final String name) {
            if (_mode == NameResolveMode.EXPRESSION) {
                Set<Object> results = null;

                for (final ParameterDeclaration pd : node.getParameters()) {
                    if (StringUtilities.equals(pd.getName(), name)) {
                        final ParameterDefinition p = pd.getUserData(Keys.PARAMETER_DEFINITION);
                        final Object parameter = p != null ? p : pd.getUserData(Keys.VARIABLE);

                        if (parameter != null) {
                            if (results == null) {
                                results = new LinkedHashSet<>();
                            }
                            results.add(parameter);
                        }
                    }
                }

                if (results != null) {
                    return results;
                }
            }

            return Collections.emptySet();
        }
    }

    private static final class Result extends NameResolveResult {
        private final NameResolveMode _mode;
        private final List<Object> _candidates;

        Result(final NameResolveMode mode, final List<Object> candidates) {
            _mode = mode;
            _candidates = candidates;
        }

        @Override
        public final List<Object> getCandidates() {
            return _candidates;
        }

        @Override
        public final NameResolveMode getMode() {
            return _mode;
        }
    }
}
