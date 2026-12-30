/*
 * LocalClassHelper.java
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

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.MethodParametersAttribute;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.core.VerifyArgument;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.*;

public final class LocalClassHelper {
    private static final ConvertTypeOptions OUTER_TYPE_CONVERT_OPTIONS;

    static {
        OUTER_TYPE_CONVERT_OPTIONS = new ConvertTypeOptions(false, false);
        OUTER_TYPE_CONVERT_OPTIONS.setIncludeTypeArguments(false);
    }

    public static void replaceClosureMembers(final DecompilerContext context, final AnonymousObjectCreationExpression node) {
        replaceClosureMembers(context, node.getTypeDeclaration(), Collections.singletonList(node));
    }

    public static void replaceClosureMembers(
        final DecompilerContext context,
        final TypeDeclaration declaration,
        final List<? extends ObjectCreationExpression> instantiations) {

        VerifyArgument.notNull(declaration, "declaration");

        replaceClosureMembers(context, Collections.singletonList(declaration), instantiations);
    }

    /**
     * Replaces the closure members of a class which the tree holds more than once, as the class in the
     * body of a lambda is while the synthetic method of the lambda is still there.
     */
    public static void replaceClosureMembers(
        final DecompilerContext context,
        final List<TypeDeclaration> declarations,
        final List<? extends ObjectCreationExpression> instantiations) {

        VerifyArgument.notNull(context, "context");
        VerifyArgument.notNull(declarations, "declarations");
        VerifyArgument.notNull(instantiations, "instantiations");

        final Set<AstNode> nodesToRemove = new LinkedHashSet<>();
        final Set<ParameterDefinition> parametersToRemove = new LinkedHashSet<>();
        final List<Expression> originalArguments;

        if (instantiations.isEmpty()) {
            originalArguments = Collections.emptyList();
        }
        else {
            originalArguments = new ArrayList<>(instantiations.get(0).getArguments());
        }

        final boolean isNamedLocalClass = !declarations.isEmpty() && isNamedLocalClass(declarations.get(0));

        for (final TypeDeclaration declaration : declarations) {
            final Map<Integer, Expression> capturedArguments = new HashMap<>();
            final Map<String, Expression> initializers = new HashMap<>();
            final Map<String, Expression> replacements = new HashMap<>();
            final Map<ParameterDefinition, Expression> capturedParameters = new HashMap<>();
            final List<AstNode> declarationNodes = new ArrayList<>();
            final List<ParameterDefinition> declarationParameters = new ArrayList<>();

            new ClosureRewriterPhaseOneVisitor(context, originalArguments, replacements, initializers, declarationParameters, declarationNodes, capturedParameters, capturedArguments).run(declaration);

            if (isNamedLocalClass) {
                removeDelegatedCaptures(declaration, capturedArguments, capturedParameters, declarationNodes, declarationParameters);
            }

            rewriteThisReferences(context, declaration, initializers);

            new ClosureRewriterPhaseTwoVisitor(context, replacements, initializers, capturedParameters).run(declaration);

            nodesToRemove.addAll(declarationNodes);
            parametersToRemove.addAll(declarationParameters);
        }

        // find all of the arguments before removing any, which moves the positions of the others
        final Set<Expression> argumentsToRemove = new LinkedHashSet<>();

        for (final ObjectCreationExpression instantiation : instantiations) {
            if (passesEnclosingInstanceToLocalClass(instantiation)) {
                argumentsToRemove.add(instantiation.getArguments().firstOrNullObject());
            }
            // javac can omit an unused enclosing-instance field while retaining the mandated constructor parameter.
            // It is not a source-level argument of an anonymous class with a top-level (or static) base type.
            if (instantiation instanceof AnonymousObjectCreationExpression &&
                instantiation.getArguments().firstOrNullObject() instanceof ThisReferenceExpression) {
                final MemberReference member = instantiation.getUserData(Keys.MEMBER_REFERENCE);
                final MethodDefinition constructor = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;
                final TypeDefinition base = instantiation.getType().toTypeReference() != null ?
                                            instantiation.getType().toTypeReference().resolve() : null;
                if (constructor != null && constructor.getDeclaringType().isAnonymous() &&
                    base != null && (!base.isNested() || base.isStatic()) &&
                    constructor.getParameters().size() == instantiation.getArguments().size() &&
                    constructor.getParameters().get(0).isMandated()) {
                    argumentsToRemove.add(instantiation.getArguments().firstOrNullObject());
                }
            }
            for (final ParameterDefinition p : parametersToRemove) {
                // Constructors have different arities, but all of them take the captured variables last.
                final int position = isNamedLocalClass && !isEnclosingInstanceParameter(p)
                                     ? instantiation.getArguments().size() - (p.getMethod().getParameters().size() - p.getPosition())
                                     : p.getPosition();
                final Expression argument = getOrDefault(instantiation.getArguments(), position);

                if (argument != null) {
                    argumentsToRemove.add(argument);
                }
            }
        }

        for (final AstNode n : nodesToRemove) {
            final int argumentIndex = n instanceof Expression ? originalArguments.indexOf(n) : -1;

            if (argumentIndex >= 0) {
                for (final ObjectCreationExpression instantiation : instantiations) {
                    final boolean fromEnd = isNamedLocalClass &&
                                            (argumentIndex != 0 || !(n instanceof ThisReferenceExpression));
                    final Expression argument = getOrDefault(
                        instantiation.getArguments(),
                        fromEnd ? instantiation.getArguments().size() - (originalArguments.size() - argumentIndex)
                                : argumentIndex
                    );

                    if (argument != null) {
                        argumentsToRemove.add(argument);
                    }
                }
            }
        }

        for (final Expression argument : argumentsToRemove) {
            argument.remove();
        }

        for (final AstNode n : nodesToRemove) {
            if (!argumentsToRemove.contains(n) && !originalArguments.contains(n)) {
                n.remove();
            }
        }
    }

    private static boolean isNamedLocalClass(final TypeDeclaration declaration) {
        final TypeDefinition type = declaration.getUserData(Keys.TYPE_DEFINITION);
        return type != null && type.isLocalClass() && !type.isAnonymous();
    }

    private static boolean isEnclosingInstanceParameter(final ParameterDefinition parameter) {
        return parameter.getPosition() == 0 &&
               parameter.getMethod() instanceof MethodDefinition &&
               hasEnclosingInstanceParameter((MethodDefinition) parameter.getMethod());
    }

    /**
     * A constructor which delegates with {@code this(...)} does not store the captured variables, but passes them on
     * to the other constructor.  Neither its parameters for them nor these arguments are part of the source.
     *
     * @param capturedArguments the values of the captured variables, by the distance of their parameter from the end
     */
    private static void removeDelegatedCaptures(
        final TypeDeclaration declaration,
        final Map<Integer, Expression> capturedArguments,
        final Map<ParameterDefinition, Expression> capturedParameters,
        final List<AstNode> nodesToRemove,
        final List<ParameterDefinition> parametersToRemove) {

        for (final ConstructorDeclaration constructor : ofType(declaration.getMembers(), ConstructorDeclaration.class)) {
            final MethodDefinition method = constructor.getUserData(Keys.METHOD_DEFINITION);
            final InvocationExpression call = delegatingCall(constructor);

            if (method == null || call == null) {
                continue;
            }

            final List<Expression> arguments = new ArrayList<>(call.getArguments());
            final List<ParameterDefinition> parameters = method.getParameters();

            for (final Map.Entry<Integer, Expression> captured : capturedArguments.entrySet()) {
                final int parameterIndex = parameters.size() - captured.getKey();
                final int argumentIndex = arguments.size() - captured.getKey();

                if (parameterIndex < 0 || argumentIndex < 0) {
                    continue;
                }

                final ParameterDefinition parameter = parameters.get(parameterIndex);

                parametersToRemove.add(parameter);

                if (!hasSideEffects(captured.getValue())) {
                    capturedParameters.put(parameter, captured.getValue());
                }

                for (final ParameterDeclaration p : constructor.getParameters()) {
                    if (p.getUserData(Keys.PARAMETER_DEFINITION) == parameter) {
                        nodesToRemove.add(p);
                    }
                }

                // At once: the identifier would otherwise be replaced by the captured value.
                arguments.get(argumentIndex).remove();
            }
        }
    }

    /** The {@code this(...)} call with which a constructor starts, or {@code null}. */
    private static InvocationExpression delegatingCall(final ConstructorDeclaration constructor) {
        final Statement first = firstOrDefault(constructor.getBody().getStatements());

        if (!(first instanceof ExpressionStatement)) {
            return null;
        }

        final Expression call = ((ExpressionStatement) first).getExpression();

        return call instanceof InvocationExpression &&
               ((InvocationExpression) call).getTarget() instanceof ThisReferenceExpression
               ? (InvocationExpression) call
               : null;
    }

    /**
     * The number of leading parameters of a constructor which the source does not declare: the enclosing instance,
     * or the name and ordinal of an enum constant.
     */
    public static int countHiddenParameters(final MethodDefinition method) {
        if (!method.isConstructor()) {
            return 0;
        }

        final List<ParameterDefinition> parameters = method.getParameters();

        if (SourceAttribute.<MethodParametersAttribute>find(AttributeNames.MethodParameters, method.getSourceAttributes()) != null) {
            int count = 0;

            while (count < parameters.size() &&
                   Flags.testAny(parameters.get(count).getFlags(), Flags.SYNTHETIC | Flags.MANDATED)) {
                ++count;
            }

            return count;
        }

        // Without the flags of its parameters, a constructor is known to take them from its class. The flags which the
        // reader derives from the generic signature are not used: it takes the captured variables, which come last, for
        // leading parameters.
        final TypeDefinition type = method.getDeclaringType();

        if (type.isEnum()) {
            return 2;
        }

        final boolean inStaticContext = type.isStatic() ||
                                        type.getDeclaringMethod() instanceof MethodDefinition &&
                                        ((MethodDefinition) type.getDeclaringMethod()).isStatic();

        if (!inStaticContext && !parameters.isEmpty() && type.getDeclaringType() != null &&
            parameters.get(0).getParameterType().getInternalName().equals(type.getDeclaringType().getInternalName())) {

            return 1;
        }

        return 0;
    }

    /** javac 18 and later may keep no field for the enclosing instance, which would otherwise remove the argument. */
    private static boolean passesEnclosingInstanceToLocalClass(final ObjectCreationExpression instantiation) {
        if (!(instantiation.getArguments().firstOrNullObject() instanceof ThisReferenceExpression)) {
            return false;
        }

        final MemberReference member = instantiation.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition constructor = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        return constructor != null && hasEnclosingInstanceParameter(constructor);
    }

    /** Tells whether the first parameter of a constructor of a local class is the enclosing instance. */
    public static boolean hasEnclosingInstanceParameter(final MethodDefinition constructor) {
        final TypeDefinition type = constructor.getDeclaringType();

        if (!constructor.isConstructor() || !type.isLocalClass() || type.isAnonymous() || type.isStatic() ||
            constructor.getParameters().isEmpty() || type.getDeclaringType() == null) {

            return false;
        }

        final MethodReference declaringMethod = type.getDeclaringMethod();

        if (declaringMethod instanceof MethodDefinition && ((MethodDefinition) declaringMethod).isStatic()) {
            return false;
        }

        return countHiddenParameters(constructor) > 0 &&
               constructor.getParameters().get(0).getParameterType().getInternalName()
                          .equals(type.getDeclaringType().getInternalName());
    }

    public static void introduceInitializerBlocks(final DecompilerContext context, final AstNode node) {
        VerifyArgument.notNull(context, "context");
        VerifyArgument.notNull(node, "node");

        new IntroduceInitializersVisitor(context).run(node);
    }

    private static void rewriteThisReferences(
        final DecompilerContext context,
        final TypeDeclaration declaration,
        final Map<String, Expression> initializers) {

        final TypeDefinition innerClass = declaration.getUserData(Keys.TYPE_DEFINITION);

        if (innerClass != null) {
            final ContextTrackingVisitor<Void> thisRewriter = new ThisReferenceReplacingVisitor(context, innerClass);

            for (final Expression e : initializers.values()) {
                thisRewriter.run(e);
            }
        }
    }

    private static final class ClosureRewriterPhaseOneVisitor extends ContextTrackingVisitor<Void> {
        private final Map<String, Expression> _replacements;
        private final List<Expression> _originalArguments;
        private final List<ParameterDefinition> _parametersToRemove;
        private final Map<String, Expression> _initializers;
        private final List<AstNode> _nodesToRemove;
        private final Map<ParameterDefinition, Expression> _capturedParameters;
        private final Map<Integer, Expression> _capturedArguments;

        private boolean _baseConstructorCalled;

        public ClosureRewriterPhaseOneVisitor(
            final DecompilerContext context,
            final List<Expression> originalArguments,
            final Map<String, Expression> replacements,
            final Map<String, Expression> initializers,
            final List<ParameterDefinition> parametersToRemove,
            final List<AstNode> nodesToRemove,
            final Map<ParameterDefinition, Expression> capturedParameters,
            final Map<Integer, Expression> capturedArguments) {

            super(context);

            _capturedParameters = VerifyArgument.notNull(capturedParameters, "capturedParameters");
            _capturedArguments = VerifyArgument.notNull(capturedArguments, "capturedArguments");

            _originalArguments = VerifyArgument.notNull(originalArguments, "originalArguments");
            _replacements = VerifyArgument.notNull(replacements, "replacements");
            _initializers = VerifyArgument.notNull(initializers, "initializers");
            _parametersToRemove = VerifyArgument.notNull(parametersToRemove, "parametersToRemove");
            _nodesToRemove = VerifyArgument.notNull(nodesToRemove, "nodesToRemove");
        }

        @Override
        public Void visitConstructorDeclaration(final ConstructorDeclaration node, final Void p) {
            final boolean wasDone = _baseConstructorCalled;

            _baseConstructorCalled = false;

            try {
                return super.visitConstructorDeclaration(node, p);
            }
            finally {
                _baseConstructorCalled = wasDone;
            }
        }

        @Override
        protected Void visitChildren(final AstNode node, final Void p) {
            final MethodDefinition currentMethod = context.getCurrentMethod();

            if (currentMethod != null && !(currentMethod.isConstructor()/* && currentMethod.isSynthetic()*/)) {
                return null;
            }

            return super.visitChildren(node, p);
        }

        @Override
        public Void visitSuperReferenceExpression(final SuperReferenceExpression node, final Void p) {
            super.visitSuperReferenceExpression(node, p);

            if (context.getCurrentMethod() != null &&
                context.getCurrentMethod().isConstructor() &&
                node.getParent() instanceof InvocationExpression) {

                //
                // We only care about field initializations that occur before the base constructor call.
                //
                _baseConstructorCalled = true;
            }

            return null;
        }

        @Override
        public Void visitAssignmentExpression(final AssignmentExpression node, final Void p) {
            super.visitAssignmentExpression(node, p);

            if (context.getCurrentMethod() == null || !context.getCurrentMethod().isConstructor()) {
                return null;
            }

            final Expression left = node.getLeft();
            final Expression right = node.getRight();

            if (left instanceof MemberReferenceExpression) {
                if (right instanceof IdentifierExpression) {
                    final Variable variable = right.getUserData(Keys.VARIABLE);

                    if (variable == null || !variable.isParameter()) {
                        return null;
                    }

                    final MemberReferenceExpression memberReference = (MemberReferenceExpression) left;
                    final MemberReference member = memberReference.getUserData(Keys.MEMBER_REFERENCE);

                    if (member instanceof FieldReference &&
                        memberReference.getTarget() instanceof ThisReferenceExpression) {

                        final FieldDefinition resolvedField = ((FieldReference) member).resolve();

                        if (resolvedField != null && resolvedField.isSynthetic()) {
                            final ParameterDefinition parameter = variable.getOriginalParameter();

                            if (parameter == null) {
                                return null;
                            }

                            final int parameterIndex = argumentIndex(parameter);

                            if (parameterIndex >= 0 && parameterIndex < _originalArguments.size()) {
                                final Expression argument = _originalArguments.get(parameterIndex);

                                if (argument == null) {
                                    return null;
                                }

                                _nodesToRemove.add(argument);

                                if (argument instanceof ThisReferenceExpression) {
                                    //
                                    // Don't replace outer class references; they will be rewritten later.
                                    //
                                    markConstructorParameterForRemoval(node, parameter);
                                    return null;
                                }

                                _parametersToRemove.add(parameter);

                                if (!isEnclosingInstanceParameter(parameter)) {
                                    _capturedArguments.put(parameter.getMethod().getParameters().size() - parameter.getPosition(), argument);
                                }

                                final String fullName = member.getFullName();

                                if (!hasSideEffects(argument)) {
                                    _replacements.put(fullName, argument);
                                    // ECJ reads the parameter itself where it initializes a field.
                                    _capturedParameters.put(parameter, argument);
                                }
                                else {
                                    context.getForcedVisibleMembers().add(resolvedField);
                                    _initializers.put(fullName, argument);
                                }

                                if (node.getParent() instanceof ExpressionStatement) {
                                    _nodesToRemove.add(node.getParent());
                                }

                                markConstructorParameterForRemoval(node, parameter);
                            }
                        }
                        else if (_baseConstructorCalled &&
                                 resolvedField != null &&
                                 // A declared constructor keeps what it does with its declared parameters.
                                 (context.getCurrentMethod().getDeclaringType().isAnonymous() ||
                                  _parametersToRemove.contains(variable.getOriginalParameter())) &&
                                 context.getCurrentMethod().isConstructor() &&
                                 (!context.getCurrentMethod().isSynthetic() ||
                                  context.getCurrentMethod().getDeclaringType().isAnonymous() ||
                                  context.getSettings().getShowSyntheticMembers())) {

                            final MemberReferenceExpression leftMemberReference = (MemberReferenceExpression) left;
                            final MemberReference leftMember = leftMemberReference.getUserData(Keys.MEMBER_REFERENCE);
                            final Variable rightVariable = right.getUserData(Keys.VARIABLE);

                            if (rightVariable.isParameter()) {
                                final ParameterDefinition parameter = variable.getOriginalParameter();

                                if (parameter == null) {
                                    return null;
                                }
                                
                                final int parameterIndex = argumentIndex(parameter);

                                if (parameterIndex >= 0 && parameterIndex < _originalArguments.size()) {
                                    final Expression argument = _originalArguments.get(parameterIndex);

                                    if (parameterIndex == 0 &&
                                        argument instanceof ThisReferenceExpression &&
                                        isLocalOrAnonymous(context.getCurrentType())) {

                                        //
                                        // Don't replace outer class references; they will be rewritten later.
                                        //
                                        return null;
                                    }

                                    final FieldDefinition resolvedTargetField = ((FieldReference) leftMember).resolve();

                                    if (resolvedTargetField != null && !resolvedTargetField.isSynthetic()) {
                                        _parametersToRemove.add(parameter);
                                        _initializers.put(resolvedTargetField.getFullName(), argument);

                                        if (node.getParent() instanceof ExpressionStatement) {
                                            _nodesToRemove.add(node.getParent());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                else if (_baseConstructorCalled && right instanceof MemberReferenceExpression) {
                    final MemberReferenceExpression leftMemberReference = (MemberReferenceExpression) left;
                    final MemberReference leftMember = leftMemberReference.getUserData(Keys.MEMBER_REFERENCE);
                    final MemberReferenceExpression rightMemberReference = (MemberReferenceExpression) right;
                    final MemberReference rightMember = right.getUserData(Keys.MEMBER_REFERENCE);

                    if (rightMember instanceof FieldReference &&
                        rightMemberReference.getTarget() instanceof ThisReferenceExpression) {

                        final FieldDefinition resolvedTargetField = ((FieldReference) leftMember).resolve();
                        final FieldDefinition resolvedSourceField = ((FieldReference) rightMember).resolve();

                        if (resolvedSourceField != null &&
                            resolvedTargetField != null &&
                            resolvedSourceField.isSynthetic() &&
                            !resolvedTargetField.isSynthetic()) {

                            final Expression initializer = _replacements.get(rightMember.getFullName());

                            if (initializer != null) {
                                _initializers.put(resolvedTargetField.getFullName(), initializer);

                                if (node.getParent() instanceof ExpressionStatement) {
                                    _nodesToRemove.add(node.getParent());
                                }
                            }
                        }
                    }
                }
            }

            if (_baseConstructorCalled &&
                left instanceof MemberReferenceExpression &&
                !(right instanceof IdentifierExpression) &&
                context.getCurrentMethod().getDeclaringType().isAnonymous()) {

                captureInitializerParameters(node, right);
            }

            return null;
        }

        /** The position, among the arguments of the first instantiation, of the one for a parameter. */
        private int argumentIndex(final ParameterDefinition parameter) {
            final int position = parameter.getPosition();
            final int extra = parameter.getMethod().getParameters().size() - _originalArguments.size();
            final TypeDefinition type = context.getCurrentType();

            // The first instantiation of a local class may call a constructor of another arity.
            if (extra > 0 || type.isLocalClass() && !type.isAnonymous() && !isEnclosingInstanceParameter(parameter)) {
                return position - extra;
            }

            return position;
        }

        /**
         * The Eclipse compiler passes a variable which only the initializer of a field reads to the
         * constructor of an anonymous class, without keeping it in a synthetic field.
         */
        private void captureInitializerParameters(final AssignmentExpression node, final Expression value) {
            for (final AstNode n : value.getDescendantsAndSelf()) {
                final Variable variable = n.getUserData(Keys.VARIABLE);

                if (n instanceof IdentifierExpression && variable != null && variable.isParameter()) {
                    captureInitializerParameter(node, variable.getOriginalParameter());
                }
            }
        }

        private void captureInitializerParameter(final AssignmentExpression node, final ParameterDefinition parameter) {
            if (parameter == null || _parametersToRemove.contains(parameter)) {
                return;
            }

            final Expression argument = getOrDefault(_originalArguments, parameter.getPosition());

            // not the outer instance, which is rewritten later
            if (argument != null && !hasSideEffects(argument) && !(argument instanceof ThisReferenceExpression)) {
                _capturedParameters.put(parameter, argument);
                _parametersToRemove.add(parameter);
                markConstructorParameterForRemoval(node, parameter);
            }
        }

        private void markConstructorParameterForRemoval(final AssignmentExpression node, final ParameterDefinition parameter) {
            final ConstructorDeclaration constructorDeclaration = node.getParent(ConstructorDeclaration.class);

            if (constructorDeclaration != null) {
                final AstNodeCollection<ParameterDeclaration> parameters = constructorDeclaration.getParameters();

                for (final ParameterDeclaration p : parameters) {
                    if (p.getUserData(Keys.PARAMETER_DEFINITION) == parameter) {
                        _nodesToRemove.add(p);
                        break;
                    }
                }
            }
        }
    }

    private static boolean isLocalOrAnonymous(final TypeDefinition type) {
        return type != null && (type.isLocalClass() || type.isAnonymous());
    }

    private static boolean hasSideEffects(final Expression e) {
        return !(e instanceof IdentifierExpression ||
                 e instanceof PrimitiveExpression ||
                 e instanceof ThisReferenceExpression ||
                 e instanceof SuperReferenceExpression ||
                 e instanceof NullReferenceExpression ||
                 e instanceof ClassOfExpression);
    }

    private static final class ClosureRewriterPhaseTwoVisitor extends ContextTrackingVisitor<Void> {
        private final Map<String, Expression> _replacements;
        private final Map<String, Expression> _initializers;
        private final Map<ParameterDefinition, Expression> _capturedParameters;

        protected ClosureRewriterPhaseTwoVisitor(
            final DecompilerContext context,
            final Map<String, Expression> replacements,
            final Map<String, Expression> initializers,
            final Map<ParameterDefinition, Expression> capturedParameters) {

            super(context);

            _capturedParameters = VerifyArgument.notNull(capturedParameters, "capturedParameters");

            _replacements = VerifyArgument.notNull(replacements, "replacements");
            _initializers = VerifyArgument.notNull(initializers, "initializers");
        }

        @Override
        public Void visitIdentifierExpression(final IdentifierExpression node, final Void p) {
            super.visitIdentifierExpression(node, p);

            final Variable variable = node.getUserData(Keys.VARIABLE);

            if (variable != null && variable.isParameter()) {
                final Expression replacement = _capturedParameters.get(variable.getOriginalParameter());

                if (replacement != null) {
                    node.replaceWith(replacement.clone());
                }
            }

            return null;
        }

        @Override
        public Void visitFieldDeclaration(final FieldDeclaration node, final Void data) {
            super.visitFieldDeclaration(node, data);

            final FieldDefinition field = node.getUserData(Keys.FIELD_DEFINITION);

            if (field != null &&
                !_initializers.isEmpty() &&
                node.getVariables().size() == 1 &&
                node.getVariables().firstOrNullObject().getInitializer().isNull()) {

                final Expression initializer = _initializers.get(field.getFullName());

                if (initializer != null) {
                    node.getVariables().firstOrNullObject().setInitializer(initializer.clone());
                }
            }

            return null;
        }

        @Override
        public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void p) {
            super.visitMemberReferenceExpression(node, p);

            if (node.getParent() instanceof AssignmentExpression &&
                node.getRole() == AssignmentExpression.LEFT_ROLE) {

                return null;
            }

            final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

            if (member instanceof FieldReference) {
                final Expression replacement = _replacements.get(member.getFullName());

                if (replacement != null) {
                    node.replaceWith(replacement.clone());
                }
            }

            return null;
        }
    }

    private static class ThisReferenceReplacingVisitor extends ContextTrackingVisitor<Void> {
        private final TypeDefinition _innerClass;

        public ThisReferenceReplacingVisitor(final DecompilerContext context, final TypeDefinition innerClass) {
            super(context);
            _innerClass = innerClass;
        }

        @Override
        public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
            super.visitMemberReferenceExpression(node, data);

            if (node.getTarget() instanceof ThisReferenceExpression) {
                final ThisReferenceExpression thisReference = (ThisReferenceExpression) node.getTarget();
                final Expression target = thisReference.getTarget();

                if (target == null || target.isNull()) {
                    MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

                    if (member == null && node.getParent() instanceof InvocationExpression) {
                        member = node.getParent().getUserData(Keys.MEMBER_REFERENCE);
                    }

                    if (member != null &&
                        MetadataHelper.isEnclosedBy(_innerClass, member.getDeclaringType())) {

                        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                        if (astBuilder != null) {
                            thisReference.setTarget(
                                new TypeReferenceExpression(
                                    thisReference.getOffset(),
                                    astBuilder.convertType(
                                        member.getDeclaringType(),
                                        OUTER_TYPE_CONVERT_OPTIONS
                                    )
                                )
                            );
                        }
                    }
                }
            }

            return null;
        }
    }

    private static final class IntroduceInitializersVisitor extends ContextTrackingVisitor<Void> {
        public IntroduceInitializersVisitor(final DecompilerContext context) {
            super(context);
        }

        @Override
        public Void visitSuperReferenceExpression(final SuperReferenceExpression node, final Void p) {
            super.visitSuperReferenceExpression(node, p);

            if (context.getCurrentMethod() != null &&
                context.getCurrentMethod().isConstructor() &&
                context.getCurrentMethod().getDeclaringType().isAnonymous() &&
                node.getParent() instanceof InvocationExpression &&
                node.getRole() == Roles.TARGET_EXPRESSION) {

                //
                // For anonymous classes, take all statements after the base constructor call and move them
                // into an instance initializer block.
                //

                final Statement parentStatement = firstOrDefault(node.getAncestors(Statement.class));
                final ConstructorDeclaration constructor = firstOrDefault(node.getAncestors(ConstructorDeclaration.class));

                if (parentStatement == null ||
                    constructor == null ||
                    constructor.getParent() == null ||
                    parentStatement.getNextStatement() == null) {

                    return null;
                }

                final InstanceInitializer initializer = new InstanceInitializer();
                final BlockStatement initializerBody = new BlockStatement();

                for (Statement current = parentStatement.getNextStatement(); current != null; ) {
                    final Statement next = current.getNextStatement();

                    current.remove();
                    initializerBody.addChild(current, current.getRole());
                    current = next;
                }

                initializer.setBody(initializerBody);
                constructor.getParent().insertChildAfter(constructor, initializer, Roles.TYPE_MEMBER);
            }

            return null;
        }
    }
}
