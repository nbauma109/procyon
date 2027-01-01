/*
 * EliminateSyntheticAccessorsTransform.java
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

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.*;
import com.strobel.core.SafeCloseable;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.*;

public class EliminateSyntheticAccessorsTransform extends ContextTrackingVisitor<Void> {
    private static final String RETURN_TYPE_NAME = "returnType";
    private static final String VALUE_NAME = "value";
    private static final String TEMP_VARIABLE_NAME = "tempVariable";

    private final List<AstNode> _nodesToRemove;
    private final Map<String, MethodDeclaration> _accessMethodDeclarations;
    private final Set<String> _visitedTypes;

    public EliminateSyntheticAccessorsTransform(final DecompilerContext context) {
        super(context);

        _nodesToRemove = new ArrayList<>();
        _accessMethodDeclarations = new HashMap<>();
        _visitedTypes = new HashSet<>();
    }

    @Override
    public void run(final AstNode compilationUnit) {
        //
        // First run through and locate any outer class member access methods.
        //
        new PhaseOneVisitor().run(compilationUnit);

        super.run(compilationUnit);

        for (final AstNode node : _nodesToRemove) {
            node.remove();
        }
    }

    private static String makeMethodKey(final MethodReference method) {
        return method.getFullName() + ":" + method.getErasedSignature();
    }

    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void data) {
        super.visitInvocationExpression(node, data);

        final Expression target = node.getTarget();
        final AstNodeCollection<Expression> arguments = node.getArguments();

        if (target instanceof MemberReferenceExpression) {
            final MemberReferenceExpression memberReference = (MemberReferenceExpression) target;

            MemberReference reference = memberReference.getUserData(Keys.MEMBER_REFERENCE);

            if (reference == null) {
                reference = node.getUserData(Keys.MEMBER_REFERENCE);
            }

            if (reference instanceof MethodReference) {
                final MethodReference method = (MethodReference) reference;
                final TypeReference declaringType = method.getDeclaringType();

                if (StringUtilities.equals(declaringType.getPackageName(), context.getCurrentType().getPackageName()) &&
                    !MetadataResolver.areEquivalent(context.getCurrentType(), declaringType) &&
                    !MetadataHelper.isEnclosedBy(context.getCurrentType(), declaringType) &&
                    !_visitedTypes.contains(declaringType.getInternalName())) {

                    final MethodDefinition md = method.resolve();

                    if (md != null && md.isSynthetic() && !md.isBridgeMethod() && md.isPackagePrivate()) {
                        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                        if (astBuilder != null) {
                            try (final SafeCloseable importSuppression = astBuilder.suppressImports()) {
                                final TypeDeclaration ownerTypeDeclaration = astBuilder.createType(md.getDeclaringType());

                                ownerTypeDeclaration.acceptVisitor(new PhaseOneVisitor(), data);
                            }
                        }
                    }
                }

                final String key = makeMethodKey(method);
                final MethodDeclaration declaration = _accessMethodDeclarations.get(key);

                if (declaration != null) {
                    final MethodDefinition definition = declaration.getUserData(Keys.METHOD_DEFINITION);
                    final List<ParameterDefinition> parameters = definition != null ? definition.getParameters() : null;

                    if (definition != null && parameters.size() == arguments.size()) {
                        final Map<ParameterDefinition, AstNode> parameterMap = new IdentityHashMap<>();

                        int i = 0;

                        for (final Expression argument : arguments) {
                            parameterMap.put(parameters.get(i++), argument);
                        }

                        //
                        // Clone the synthetic accessor so we can replace references to the target
                        // with the appropriate `super` or `Ancestor.this` expressions before inlining.
                        //

                        final MethodDeclaration clone = (MethodDeclaration) declaration.clone();

                        if (!declaration.getParameters().isEmpty() &&
                            !arguments.isEmpty() &&
                            isThisOrOuterThisReference(first(arguments))) {

                            new ReplaceSuperReferencesVisitor(
                                clone.getParameters().firstOrNullObject().getName(),
                                definition
                            ).run(clone.getBody());
                        }

                        final AstNode inlinedBody = InliningHelper.inlineMethod(clone, parameterMap);

                        if (inlinedBody instanceof Expression) {
                            node.replaceWith(inlinedBody);

                            if (inlinedBody instanceof InvocationExpression) {
                                qualifyStaticCall((InvocationExpression) inlinedBody);
                            }
                        }
                        else if (inlinedBody instanceof BlockStatement) {
                            final BlockStatement block = (BlockStatement) inlinedBody;

                            if (block.getStatements().size() == 2) {
                                final Statement setStatement = block.getStatements().firstOrNullObject();

                                if (setStatement instanceof ExpressionStatement) {
                                    final Expression expression = ((ExpressionStatement) setStatement).getExpression();

                                    if (expression instanceof AssignmentExpression) {
                                        expression.remove();
                                        node.replaceWith(expression);
                                    }
                                }
                            }
                            else if (block.getStatements().size() == 3) {
                                final Statement tempAssignment = block.getStatements().firstOrNullObject();
                                final Statement setStatement = getOrDefault(block.getStatements(), 1);

                                if (tempAssignment instanceof VariableDeclarationStatement &&
                                    setStatement instanceof ExpressionStatement) {

                                    final Expression expression = ((ExpressionStatement) setStatement).getExpression();

                                    if (expression instanceof AssignmentExpression) {
                                        final VariableDeclarationStatement tempVariable = (VariableDeclarationStatement) tempAssignment;
                                        final Expression initializer = tempVariable.getVariables().firstOrNullObject().getInitializer();
                                        final AssignmentExpression assignment = (AssignmentExpression) expression;

                                        initializer.remove();
                                        assignment.setRight(initializer);
                                        expression.remove();
                                        node.replaceWith(expression);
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

    /**
     * An accessor calls a static method of its own type by its simple name, which may not reach
     * that method from the place where the body is inlined.
     */
    private void qualifyStaticCall(final InvocationExpression invocation) {
        final Expression target = invocation.getTarget();
        final MemberReference reference = invocation.getUserData(Keys.MEMBER_REFERENCE);

        if (!(target instanceof MemberReferenceExpression) || !(reference instanceof MethodReference)) {
            return;
        }

        final MemberReferenceExpression memberReference = (MemberReferenceExpression) target;
        final MethodDefinition method = ((MethodReference) reference).resolve();
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (!memberReference.getTarget().isNull() || method == null || !method.isStatic() || astBuilder == null) {
            return;
        }

        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setIncludeTypeArguments(false);
        options.setIncludeTypeParameterDefinitions(false);
        options.setAllowWildcards(false);

        final TypeReferenceExpression qualifier = new TypeReferenceExpression(
            invocation.getOffset(),
            astBuilder.convertType(reference.getDeclaringType(), options)
        );

        memberReference.setTarget(qualifier);

        if (StaticReferenceSimplifier.canRemoveQualifier(memberReference, context.getCurrentType())) {
            qualifier.remove();
        }
    }

    private static boolean isThisOrOuterThisReference(final Expression e) {
        if (e == null || e.isNull()) {
            return false;
        }

        if (e instanceof ThisReferenceExpression && ((ThisReferenceExpression) e).getTarget().isNull()) {
            return true;
        }

        if (e instanceof MemberReferenceExpression) {
            final MemberReference m = e.getUserData(Keys.MEMBER_REFERENCE);

            if (m instanceof FieldReference) {
                final FieldDefinition resolvedField = ((FieldReference) m).resolve();

                if (resolvedField != null &&
                    resolvedField.isSynthetic() &&
                    resolvedField.getDeclaringType().isInnerClass() &&
                    resolvedField.getDeclaringType().getDeclaringType() != null &&
                    resolvedField.getDeclaringType().getDeclaringType().isEquivalentTo(resolvedField.getFieldType())) {

                    return true;
                }
            }
        }

        return false;
    }

    // <editor-fold defaultstate="collapsed" desc="ReplaceSuperReferencesVisitor Class">

    private class ReplaceSuperReferencesVisitor extends ContextTrackingVisitor<Void> {
        private final IdentifierExpression _identifierPattern;

        private final MethodDefinition _accessor;

        private ReplaceSuperReferencesVisitor(final String identifierName, final MethodDefinition accessor) {
            super(EliminateSyntheticAccessorsTransform.this.context);
            _identifierPattern = new IdentifierExpression(Expression.MYSTERY_OFFSET, identifierName);
            _accessor = accessor;
        }

        @Override
        public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
            super.visitMemberReferenceExpression(node, data);

            if (_identifierPattern.matches(node.getTarget())) {
                final MemberReference memberReference = node.getParent().getUserData(Keys.MEMBER_REFERENCE);

                if (memberReference == null) {
                    return null;
                }

                final TypeReference declaringType = memberReference.getDeclaringType();
                final TypeDefinition currentType = this.context.getCurrentType();

                if (MetadataResolver.areEquivalent(declaringType, currentType)) {
                    return null;
                }

                final TypeReference instanceType = _accessor.getParameters().get(0).getParameterType();

                // The accessor of a call of super.method() is the only way to make it from a nested class.
                if (isCallOfSuperclassMethod(_accessor, memberReference)) {
                    final SuperReferenceExpression superReference = new SuperReferenceExpression(node.getTarget().getOffset());
                    final SimpleType outerType = new SimpleType(instanceType.getSimpleName());

                    outerType.putUserData(Keys.TYPE_REFERENCE, instanceType);
                    superReference.putUserData(Keys.TYPE_REFERENCE, declaringType);
                    superReference.setTarget(new TypeReferenceExpression(node.getTarget().getOffset(), outerType));
                    node.getTarget().replaceWith(superReference);

                    return null;
                }

                // An inherited member is one of the enclosing class which takes it from its superclass or interface.
                final TypeReference qualifier = MetadataHelper.isEnclosedBy(currentType, declaringType) ? declaringType : instanceType;

                final ThisReferenceExpression s = new ThisReferenceExpression(
                    node.getTarget().getOffset(),
                    node.getTarget().getStartLocation()
                );

                final SimpleType type = new SimpleType(qualifier.getSimpleName());

                s.putUserData(Keys.TYPE_REFERENCE, qualifier);
                type.putUserData(Keys.TYPE_REFERENCE, qualifier);

                s.setTarget(
                    new TypeReferenceExpression(
                        node.getTarget().getOffset(),
                        type
                    )
                );

                node.getTarget().replaceWith(s);
            }

            return null;
        }
    }

    // </editor-fold>

    /** Tells whether the accessor calls the method as {@code super} does, without dispatching on the class of the instance. */
    private static boolean isCallOfSuperclassMethod(final MethodDefinition accessor, final MemberReference member) {
        if (!(member instanceof MethodReference) || accessor.getBody() == null) {
            return false;
        }

        final MethodDefinition method = ((MethodReference) member).resolve();

        if (method == null || method.isPrivate() || method.isConstructor()) {
            return false;
        }

        for (final Instruction instruction : accessor.getBody().getInstructions()) {
            if (instruction.getOpCode() == OpCode.INVOKESPECIAL) {
                return true;
            }
        }

        return false;
    }

    // <editor-fold defaultstate="collapsed" desc="PhaseOneVisitor Class">

    private static final MethodDeclaration SYNTHETIC_GET_ACCESSOR;
    private static final MethodDeclaration SYNTHETIC_SET_ACCESSOR;
    private static final MethodDeclaration SYNTHETIC_SET_ACCESSOR_ALT;
    private static final MethodDeclaration SYNTHETIC_STATIC_GET_ACCESSOR;
    private static final MethodDeclaration SYNTHETIC_STATIC_SET_ACCESSOR;
    private static final MethodDeclaration SYNTHETIC_STATIC_SET_ACCESSOR_ALT;

    static {
        final MethodDeclaration getAccessor = new MethodDeclaration();
        final MethodDeclaration setAccessor = new MethodDeclaration();

        getAccessor.setName(Pattern.ANY_STRING);
        getAccessor.getModifiers().add(new JavaModifierToken(Flags.Flag.STATIC));
        getAccessor.setReturnType(new AnyNode(RETURN_TYPE_NAME).toType());

        setAccessor.setName(Pattern.ANY_STRING);
        setAccessor.getModifiers().add(new JavaModifierToken(Flags.Flag.STATIC));
        setAccessor.setReturnType(new AnyNode(RETURN_TYPE_NAME).toType());

        final ParameterDeclaration getParameter = new ParameterDeclaration(
            Pattern.ANY_STRING,
            new AnyNode("targetType").toType()
        );

        getParameter.setAnyModifiers(true);
        getAccessor.getParameters().add(getParameter);

        final ParameterDeclaration setParameter1 = new ParameterDeclaration(
            Pattern.ANY_STRING,
            new AnyNode("targetType").toType()
        );

        final ParameterDeclaration setParameter2 = new ParameterDeclaration(
            Pattern.ANY_STRING,
            new AnyNode().toType()
        );

        setParameter1.setAnyModifiers(true);
        setParameter2.setAnyModifiers(true);

        setAccessor.getParameters().add(setParameter1);
        setAccessor.getParameters().add(new OptionalNode(setParameter2).toParameterDeclaration());

        getAccessor.setBody(
            new BlockStatement(
                new ReturnStatement(
                    Expression.MYSTERY_OFFSET,
                    new SubtreeMatch(
                        new MemberReferenceTypeNode(
                            new MemberReferenceExpression(
                                Expression.MYSTERY_OFFSET,
                                new ParameterReferenceNode(0).toExpression(),
                                Pattern.ANY_STRING
                            ),
                            FieldReference.class
                        )
                    ).toExpression()
                )
            )
        );

        final MethodDeclaration altSetAccessor = (MethodDeclaration) setAccessor.clone();

        setAccessor.setBody(
            new Choice(
                new BlockStatement(
                    new ExpressionStatement(
                        new AssignmentExpression(
                            new MemberReferenceTypeNode(
                                new MemberReferenceExpression(
                                    Expression.MYSTERY_OFFSET,
                                    new ParameterReferenceNode(0).toExpression(),
                                    Pattern.ANY_STRING
                                ),
                                FieldReference.class
                            ).toExpression(),
                            AssignmentOperatorType.ANY,
                            new Choice(
                                new ParameterReferenceNode(1, VALUE_NAME),
                                new CastExpression(
                                    new BackReference(RETURN_TYPE_NAME).toType(),
                                    new ParameterReferenceNode(1, VALUE_NAME).toExpression()
                                )
                            ).toExpression()
                        )
                    ),
                    new ReturnStatement(Expression.MYSTERY_OFFSET, new BackReference(VALUE_NAME).toExpression())
                ),
                new BlockStatement(
                    new ReturnStatement(
                        Expression.MYSTERY_OFFSET,
                        new AssignmentExpression(
                            new MemberReferenceTypeNode(
                                new MemberReferenceExpression(
                                    Expression.MYSTERY_OFFSET,
                                    new ParameterReferenceNode(0).toExpression(),
                                    Pattern.ANY_STRING
                                ),
                                FieldReference.class
                            ).toExpression(),
                            AssignmentOperatorType.ANY,
                            new Choice(
                                new ParameterReferenceNode(1, VALUE_NAME),
                                new CastExpression(
                                    new BackReference(RETURN_TYPE_NAME).toType(),
                                    new ParameterReferenceNode(1, VALUE_NAME).toExpression()
                                )
                            ).toExpression()
                        )
                    )
                )
            ).toBlockStatement()
        );

        final VariableDeclarationStatement tempVariable = new VariableDeclarationStatement(
            new AnyNode().toType(),
            Pattern.ANY_STRING,
            new AnyNode(VALUE_NAME).toExpression()
        );

        tempVariable.addModifier(Flags.Flag.FINAL);

        altSetAccessor.setBody(
            new BlockStatement(
                new NamedNode(TEMP_VARIABLE_NAME, tempVariable).toStatement(),
                new ExpressionStatement(
                    new AssignmentExpression(
                        new MemberReferenceTypeNode(
                            new MemberReferenceExpression(
                                Expression.MYSTERY_OFFSET,
                                new ParameterReferenceNode(0).toExpression(),
                                Pattern.ANY_STRING
                            ),
                            FieldReference.class
                        ).toExpression(),
                        AssignmentOperatorType.ANY,
                        new SubtreeMatch(new DeclaredVariableBackReference(TEMP_VARIABLE_NAME)).toExpression()
                    )
                ),
                new ReturnStatement(Expression.MYSTERY_OFFSET, new DeclaredVariableBackReference(TEMP_VARIABLE_NAME).toExpression())
            )
        );

        SYNTHETIC_GET_ACCESSOR = getAccessor;
        SYNTHETIC_SET_ACCESSOR = setAccessor;
        SYNTHETIC_SET_ACCESSOR_ALT = altSetAccessor;

        final MethodDeclaration staticGetAccessor = (MethodDeclaration) getAccessor.clone();
        final MethodDeclaration staticSetAccessor = (MethodDeclaration) setAccessor.clone();
        final MethodDeclaration altStaticSetAccessor = (MethodDeclaration) altSetAccessor.clone();

        staticGetAccessor.getParameters().clear();

        staticGetAccessor.setBody(
            new BlockStatement(
                new ReturnStatement(
                    Expression.MYSTERY_OFFSET,
                    new SubtreeMatch(
                        new MemberReferenceTypeNode(
                            new MemberReferenceExpression(
                                Expression.MYSTERY_OFFSET,
                                new TypedNode(TypeReferenceExpression.class).toExpression(),
                                Pattern.ANY_STRING
                            ),
                            FieldReference.class
                        )
                    ).toExpression()
                )
            )
        );

        staticSetAccessor.getParameters().firstOrNullObject().remove();

        staticSetAccessor.setBody(
            new Choice(
                new BlockStatement(
                    new ExpressionStatement(
                        new AssignmentExpression(
                            new MemberReferenceTypeNode(
                                new MemberReferenceExpression(
                                    Expression.MYSTERY_OFFSET,
                                    new TypedNode(TypeReferenceExpression.class).toExpression(),
                                    Pattern.ANY_STRING
                                ),
                                FieldReference.class
                            ).toExpression(),
                            AssignmentOperatorType.ANY,
                            new NamedNode(VALUE_NAME, new SubtreeMatch(new ParameterReferenceNode(0))).toExpression()
                        )
                    ),
                    new ReturnStatement(Expression.MYSTERY_OFFSET, new BackReference(VALUE_NAME).toExpression())
                ),
                new BlockStatement(
                    new ReturnStatement(
                        Expression.MYSTERY_OFFSET,
                        new AssignmentExpression(
                            new MemberReferenceTypeNode(
                                new MemberReferenceExpression(
                                    Expression.MYSTERY_OFFSET,
                                    new TypedNode(TypeReferenceExpression.class).toExpression(),
                                    Pattern.ANY_STRING
                                ),
                                FieldReference.class
                            ).toExpression(),
                            AssignmentOperatorType.ANY,
                            new NamedNode(VALUE_NAME, new SubtreeMatch(new ParameterReferenceNode(0))).toExpression()
                        )
                    )
                )
            ).toBlockStatement()
        );

        altStaticSetAccessor.getParameters().firstOrNullObject().remove();

        altStaticSetAccessor.setBody(
            new BlockStatement(
                new NamedNode(TEMP_VARIABLE_NAME, tempVariable).toStatement(),
                new ExpressionStatement(
                    new AssignmentExpression(
                        new MemberReferenceTypeNode(
                            new MemberReferenceExpression(
                                Expression.MYSTERY_OFFSET,
                                new TypedNode(TypeReferenceExpression.class).toExpression(),
                                Pattern.ANY_STRING
                            ),
                            FieldReference.class
                        ).toExpression(),
                        AssignmentOperatorType.ANY,
                        new SubtreeMatch(new DeclaredVariableBackReference(TEMP_VARIABLE_NAME)).toExpression()
                    )
                ),
                new ReturnStatement(Expression.MYSTERY_OFFSET, new DeclaredVariableBackReference(TEMP_VARIABLE_NAME).toExpression())
            )
        );

        SYNTHETIC_STATIC_GET_ACCESSOR = staticGetAccessor;
        SYNTHETIC_STATIC_SET_ACCESSOR = staticSetAccessor;
        SYNTHETIC_STATIC_SET_ACCESSOR_ALT = altStaticSetAccessor;
    }

    private class PhaseOneVisitor extends ContextTrackingVisitor<Void> {
        private PhaseOneVisitor() {
            super(EliminateSyntheticAccessorsTransform.this.context);
        }

        @Override
        protected Void visitTypeDeclarationOverride(final TypeDeclaration node, final Void p) {
            final TypeDefinition type = node.getUserData(Keys.TYPE_DEFINITION);

            if (type != null && !_visitedTypes.add(type.getInternalName())) {
                return null;
            }

            return super.visitTypeDeclarationOverride(node, p);
        }

        @Override
        protected Void visitMethodDeclarationOverride(final MethodDeclaration node, final Void p) {
            final MethodDefinition method = node.getUserData(Keys.METHOD_DEFINITION);

            if (method != null &&
                method.isSynthetic() && method.isStatic() &&
                (tryMatchAccessor(node) || tryMatchVoidSetter(node, method) || tryMatchCallWrapper(node))) {
                _accessMethodDeclarations.put(makeMethodKey(method), node);
            }

            return super.visitMethodDeclarationOverride(node, p);
        }

        private boolean tryMatchAccessor(final MethodDeclaration node) {
            return SYNTHETIC_GET_ACCESSOR.matches(node) ||
                   SYNTHETIC_SET_ACCESSOR.matches(node) ||
                   SYNTHETIC_SET_ACCESSOR_ALT.matches(node) ||
                   SYNTHETIC_STATIC_GET_ACCESSOR.matches(node) ||
                   SYNTHETIC_STATIC_SET_ACCESSOR.matches(node) ||
                   SYNTHETIC_STATIC_SET_ACCESSOR_ALT.matches(node);
        }

        /** ECJ can generate a void accessor for a field write whose result is not used. */
        private boolean tryMatchVoidSetter(final MethodDeclaration node, final MethodDefinition method) {
            if (!method.getReturnType().isVoid() || !node.getBody().getStatements().hasSingleElement()) {
                return false;
            }

            final Statement statement = node.getBody().getStatements().firstOrNullObject();
            if (!(statement instanceof ExpressionStatement)) {
                return false;
            }

            final Expression expression = ((ExpressionStatement) statement).getExpression();
            if (!(expression instanceof AssignmentExpression)) {
                return false;
            }

            final AssignmentExpression assignment = (AssignmentExpression) expression;
            if (assignment.getOperator() != AssignmentOperatorType.ASSIGN ||
                !(assignment.getLeft() instanceof MemberReferenceExpression)) {
                return false;
            }

            final MemberReferenceExpression left = (MemberReferenceExpression) assignment.getLeft();
            final MemberReference reference = left.getUserData(Keys.MEMBER_REFERENCE);
            final FieldDefinition field = reference instanceof FieldReference ? ((FieldReference) reference).resolve() : null;

            if (field == null || !MetadataResolver.areEquivalent(field.getDeclaringType(), method.getDeclaringType())) {
                return false;
            }

            if (field.isStatic()) {
                return method.getParameters().size() == 1 &&
                       left.getTarget() instanceof TypeReferenceExpression &&
                       new ParameterReferenceNode(0).matches(assignment.getRight());
            }

            return method.getParameters().size() == 2 &&
                   new ParameterReferenceNode(0).matches(left.getTarget()) &&
                   new ParameterReferenceNode(1).matches(assignment.getRight());
        }

        private boolean tryMatchCallWrapper(final MethodDeclaration node) {
            final AstNodeCollection<Statement> statements = node.getBody().getStatements();

            if (!statements.hasSingleElement()) {
                return false;
            }

            final Statement s = statements.firstOrNullObject();
            final InvocationExpression invocation;

            if (s instanceof ExpressionStatement) {
                final ExpressionStatement e = (ExpressionStatement) s;

                invocation = e.getExpression() instanceof InvocationExpression ? (InvocationExpression) e.getExpression()
                                                                               : null;
            }
            else if (s instanceof ReturnStatement) {
                final ReturnStatement r = (ReturnStatement) s;

                invocation = r.getExpression() instanceof InvocationExpression ? (InvocationExpression) r.getExpression()
                                                                               : null;
            }
            else {
                invocation = null;
            }

            if (invocation == null) {
                return false;
            }

            final MethodReference targetMethod = (MethodReference) invocation.getUserData(Keys.MEMBER_REFERENCE);
            final MethodDefinition resolvedTarget = targetMethod != null ? targetMethod.resolve() : null;

            if (resolvedTarget == null) {
                return false;
            }

            final int parametersStart = resolvedTarget.isStatic() ? 0 : 1;
            final List<ParameterDeclaration> parameterList = toList(node.getParameters());
            final List<Expression> argumentList = toList(invocation.getArguments());

            if (argumentList.size() != parameterList.size() - parametersStart) {
                return false;
            }

            if (!resolvedTarget.isStatic()) {
                if (!(invocation.getTarget() instanceof MemberReferenceExpression)) {
                    return false;
                }

                final MemberReferenceExpression m = (MemberReferenceExpression) invocation.getTarget();
                final Expression target = m.getTarget();

                if (!target.matches(new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterList.get(0).getName()))) {
                    return false;
                }
            }

            int i;
            int j;

            for (i = parametersStart, j = 0;
                 i < parameterList.size() && j < argumentList.size();
                 i++, j++)

            {
                final Expression pattern = new Choice(
                    new CastExpression(
                        new AnyNode().toType(),
                        new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterList.get(i).getName())
                    ),
                    new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterList.get(i).getName())
                ).toExpression();

                if (!pattern.matches(argumentList.get(j))) {
                    return false;
                }
            }

            return i == j + parametersStart;
        }
    }

    // </editor-fold>
}
