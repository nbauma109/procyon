/*
 * InsertNecessaryConversionsTransform.java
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

import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.ConversionType;
import com.strobel.assembler.metadata.IMethodSignature;
import com.strobel.assembler.metadata.JvmType;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.Predicates;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.languages.java.utilities.RedundantCastUtility;
import com.strobel.decompiler.languages.java.utilities.TypeUtilities;
import com.strobel.decompiler.patterns.INode;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayDeque;

import static com.strobel.core.CollectionUtilities.*;

public class InsertNecessaryConversionsTransform extends ContextTrackingVisitor<Void> {
    private static final ConvertTypeOptions NO_IMPORT_OPTIONS;
    private static final INode TRUE_NODE;
    private static final INode FALSE_NODE;

    static {
        NO_IMPORT_OPTIONS = new ConvertTypeOptions();
        NO_IMPORT_OPTIONS.setAddImports(false);

        TRUE_NODE = new PrimitiveExpression(Expression.MYSTERY_OFFSET, true);
        FALSE_NODE = new PrimitiveExpression(Expression.MYSTERY_OFFSET, false);
    }

    private final JavaResolver _resolver;
    private final ArrayDeque<INode> _stack;

    public InsertNecessaryConversionsTransform(final DecompilerContext context) {
        super(context);
        _resolver = new JavaResolver(context);
        _stack = new ArrayDeque<>();
    }

    @Override
    public Void visitCastExpression(final CastExpression node, final Void data) {
        super.visitCastExpression(node, data);

        final Expression operand = node.getExpression();
        final ResolveResult targetResult = _resolver.apply(node.getType());

        if (targetResult == null || targetResult.getType() == null) {
            return null;
        }

        final ResolveResult valueResult = _resolver.apply(operand);

        if (valueResult == null || valueResult.getType() == null) {
            return null;
        }

        final ConversionType conversionType = MetadataHelper.getConversionType(targetResult.getType(), valueResult.getType());

        if (conversionType == ConversionType.NONE) {
            addCastForAssignment(node.getType(), node.getExpression());
        }

        if (RedundantCastUtility.isCastRedundant(_resolver, node) &&
            !RemoveRedundantCastsTransform.isNeededOnResult(_resolver, node)) {
            RedundantCastUtility.removeCast(node);
        }

        return null;
    }

    @Override
    public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
        super.visitMemberReferenceExpression(node, data);

        MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null && node.getParent() != null && node.getRole() == Roles.TARGET_EXPRESSION) {
            member = node.getParent().getUserData(Keys.MEMBER_REFERENCE);
        }

        if (member == null) {
            return null;
        }
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null) {
            return null;
        }

        final Expression target = node.getTarget();
        final ResolveResult valueResult = _resolver.apply(target);

        TypeReference declaringType = member.getDeclaringType();

        if (valueResult != null &&
            valueResult.getType() != null) {

            if (target instanceof LambdaExpression || target instanceof MethodGroupExpression) {
                final TypeReference finalDeclaringType = adjustDeclaringType(valueResult, declaringType);

                target.replaceWith(
                    input -> new CastExpression(astBuilder.convertType(finalDeclaringType), target)
                );

                recurse(node);

                return null;
            }

            if (MetadataHelper.isAssignableFrom(declaringType, valueResult.getType())) {
                return null;
            }

            // The type arguments of the member are those its arguments suggest.  The instance already has the member,
            // and cannot be cast to other type arguments of its own supertype.
            if (target instanceof ThisReferenceExpression &&
                MetadataHelper.isSubType(MetadataHelper.erase(valueResult.getType()), MetadataHelper.erase(declaringType))) {

                return null;
            }

            declaringType = adjustDeclaringType(valueResult, declaringType);
        }

        addCastForAssignment(astBuilder.convertType(declaringType, NO_IMPORT_OPTIONS), target);

        return null;
    }

    private static TypeReference adjustDeclaringType(final ResolveResult valueResult, final TypeReference declaringType) {
        if (valueResult.getType().isGenericType() &&
            (declaringType.isGenericType() ||
             MetadataHelper.isRawType(declaringType))) {

            final TypeReference asSuper = MetadataHelper.asSuper(declaringType, valueResult.getType());

            if (asSuper != null) {
                return asSuper;
            }
        }
        return declaringType;
    }

    @Override
    public Void visitAssignmentExpression(final AssignmentExpression node, final Void data) {
        super.visitAssignmentExpression(node, data);

        addCastForAssignment(node.getLeft(), node.getRight());

        return null;
    }

    @Override
    public Void visitVariableDeclaration(final VariableDeclarationStatement node, final Void data) {
        super.visitVariableDeclaration(node, data);

        for (final VariableInitializer initializer : node.getVariables()) {
            addCastForAssignment(node, initializer.getInitializer());
        }

        return null;
    }

    @Override
    public Void visitReturnStatement(final ReturnStatement node, final Void data) {
        super.visitReturnStatement(node, data);

        final AstNode function = firstOrDefault(
            node.getAncestors(),
            Predicates.or(
                Predicates.<AstNode>instanceOf(MethodDeclaration.class),
                Predicates.<AstNode>instanceOf(LambdaExpression.class)
            )
        );

        if (function == null) {
            return null;
        }

        final AstType left;

        if (function instanceof MethodDeclaration) {
            left = ((MethodDeclaration) function).getReturnType();
        }
        else {
            final TypeReference expectedType = TypeUtilities.getExpectedTypeByParent(_resolver, (Expression) function);

            if (expectedType == null) {
                return null;
            }

            final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

            if (astBuilder == null) {
                return null;
            }

            final IMethodSignature method = TypeUtilities.getLambdaSignature((LambdaExpression) function);

            if (method == null) {
                return null;
            }

            left = astBuilder.convertType(method.getReturnType(), NO_IMPORT_OPTIONS);
        }

        final Expression right = node.getExpression();

        addCastForAssignment(left, right);

        return null;
    }

    @Override
    public Void visitArrayInitializerExpression(final ArrayInitializerExpression node, final Void data) {
        super.visitArrayInitializerExpression(node, data);

        final ArrayCreationExpression creation = firstOrDefault(ofType(node.getAncestors(), ArrayCreationExpression.class));

        if (creation == null || !creation.getAdditionalArraySpecifiers().hasSingleElement()) {
            return null;
        }

        for (final Expression element : node.getElements()) {
            addCastForAssignment(creation.getType(), element);
        }

        return null;
    }

        /**
     * Returns what javac takes a member of a type variable to be where it is read through a cast to a raw type: the
     * erasure of the variable.  Returns nothing for any other value.
     */
    private TypeReference erasedThroughRawReceiver(final Expression value) {
        final boolean invoked = value instanceof InvocationExpression;
        final Expression access = invoked ? ((InvocationExpression) value).getTarget() : value;

        if (!(access instanceof MemberReferenceExpression)) {
            return null;
        }

        Expression receiver = ((MemberReferenceExpression) access).getTarget();

        while (receiver instanceof ParenthesizedExpression) {
            receiver = ((ParenthesizedExpression) receiver).getExpression();
        }

        if (!(receiver instanceof CastExpression) || !isWrittenRaw(((CastExpression) receiver).getType())) {
            return null;
        }

        final Object member = (invoked ? value : access).getUserData(Keys.MEMBER_REFERENCE);
        TypeReference declared = null;

        if (member instanceof MethodReference) {
            final MethodDefinition method = ((MethodReference) member).resolve();
            declared = method != null && !method.isStatic() ? method.getReturnType() : null;
        }
        else if (member instanceof FieldReference) {
            final FieldDefinition field = ((FieldReference) member).resolve();
            declared = field != null && !field.isStatic() ? field.getFieldType() : null;
        }

        return declared != null && declared.isGenericParameter() ? MetadataHelper.erase(declared) : null;
    }

    private static boolean isWrittenRaw(final AstType type) {
        if (!(type instanceof SimpleType) || !((SimpleType) type).getTypeArguments().isEmpty()) {
            return false;
        }

        final TypeReference reference = type.toTypeReference();
        final TypeDefinition definition = reference != null ? reference.resolve() : null;

        return definition != null && definition.isGenericType();
    }

private boolean addCastForAssignment(final AstNode left, final Expression right) {
        final ResolveResult targetResult = _resolver.apply(left);

        if (targetResult == null || targetResult.getType() == null) {
            return false;
        }

        final ResolveResult valueResult = _resolver.apply(right);

        if (valueResult == null || valueResult.getType() == null) {
            return false;
        }

        final TypeReference unboxedTargetType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(targetResult.getType());
        final TypeReference erasedType = erasedThroughRawReceiver(right);
        final TypeReference valueType = erasedType != null ? erasedType : valueResult.getType();

        if (right instanceof PrimitiveExpression &&
            TypeUtilities.isValidPrimitiveLiteralAssignment(unboxedTargetType, ((PrimitiveExpression) right).getValue())) {

            return false;
        }

        final ConversionType conversionType = MetadataHelper.getConversionType(targetResult.getType(), valueType);

        AstNode replacement = null;

        if (conversionType == ConversionType.EXPLICIT || conversionType == ConversionType.EXPLICIT_TO_UNBOXED) {
            final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

            if (astBuilder == null) {
                return false;
            }

            final ConvertTypeOptions convertTypeOptions = new ConvertTypeOptions();

            convertTypeOptions.setAllowWildcards(false);

            // A primitive becomes a wrapper of another type by widening to the primitive: (long) 3 is boxed, (Long) 3 is not allowed.
            final boolean widensBeforeBoxing = valueType.isPrimitive() && unboxedTargetType.isPrimitive();
            final AstType castToType = astBuilder.convertType(widensBeforeBoxing ? unboxedTargetType : targetResult.getType(), convertTypeOptions);

            replacement = right.replaceWith(
                e -> new CastExpression(castToType, right)
            );
        }
        else if (conversionType == ConversionType.NONE) {
            if (valueType.getSimpleType() == JvmType.Boolean &&
                targetResult.getType().getSimpleType() != JvmType.Boolean &&
                targetResult.getType().getSimpleType().isNumeric()) {

                replacement = convertBooleanToNumeric(right);

                if (targetResult.getType().getSimpleType().bitWidth() < 32) {
                    final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                    if (astBuilder != null) {
                        replacement = replacement.replaceWith(
                            input -> new CastExpression(astBuilder.convertType(targetResult.getType()), (Expression) input)
                        );
                    }
                }
            }
            else if (targetResult.getType().getSimpleType() == JvmType.Boolean &&
                     valueType.getSimpleType() != JvmType.Boolean &&
                     valueType.getSimpleType().isNumeric()) {

                replacement = convertNumericToBoolean(right, valueType);
            }
            else {
                final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                if (astBuilder != null) {
                    replacement = right.replaceWith(
                        input -> new CastExpression(astBuilder.convertType(BuiltinTypes.Object), right)
                    );
                }
            }
        }

        if (replacement != null) {
            recurse(replacement);
            return true;
        }

        return false;
    }

    @Override
    public Void visitUnaryOperatorExpression(final UnaryOperatorExpression node, final Void data) {
        super.visitUnaryOperatorExpression(node, data);

        switch (node.getOperator()) {
            case NOT: {
                final Expression operand = node.getExpression();
                final ResolveResult result = _resolver.apply(operand);

                if (result != null &&
                    result.getType() != null &&
                    !TypeUtilities.isBoolean(result.getType()) &&
                    MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(result.getType()).getSimpleType().isNumeric()) {

                    final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(result.getType());

                    operand.replaceWith(
                        input -> new BinaryOperatorExpression(
                            operand,
                            BinaryOperatorType.INEQUALITY,
                            new PrimitiveExpression(Expression.MYSTERY_OFFSET, JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0))
                        )
                    );
                }

                break;
            }
        }

        return null;
    }

    @Override
    public Void visitBinaryOperatorExpression(final BinaryOperatorExpression node, final Void data) {
        super.visitBinaryOperatorExpression(node, data);

        switch (node.getOperator()) {
            case EQUALITY:
            case INEQUALITY:
            case GREATER_THAN:
            case GREATER_THAN_OR_EQUAL:
            case LESS_THAN:
            case LESS_THAN_OR_EQUAL:
            case ADD:
            case SUBTRACT:
            case MULTIPLY:
            case DIVIDE:
            case MODULUS:
            case SHIFT_LEFT:
            case SHIFT_RIGHT:
            case UNSIGNED_SHIFT_RIGHT: {
                final Expression left = node.getLeft();
                final Expression right = node.getRight();

                final ResolveResult leftResult = _resolver.apply(left);
                final ResolveResult rightResult = _resolver.apply(right);

                if (leftResult != null &&
                    rightResult != null &&
                    TypeUtilities.isBoolean(leftResult.getType()) ^ TypeUtilities.isBoolean(rightResult.getType())) {

                    if (TypeUtilities.isArithmetic(rightResult.getType())) {
                        convertBooleanToNumeric(left);
                    }
                    else if (TypeUtilities.isArithmetic(leftResult.getType())) {
                        convertBooleanToNumeric(right);
                    }
                }

                break;
            }

            case LOGICAL_AND:
            case LOGICAL_OR: {
                // The bytecode computes booleans as integers, and a combination of them may only be known as one.
                for (final Expression operand : new Expression[] { node.getLeft(), node.getRight() }) {
                    final ResolveResult result = _resolver.apply(operand);

                    if (result != null && result.getType() != null && TypeUtilities.isArithmetic(result.getType())) {
                        convertNumericToBoolean(operand, result.getType());
                    }
                }

                break;
            }

            case BITWISE_AND:
            case BITWISE_OR:
            case EXCLUSIVE_OR:
                final Expression left = node.getLeft();
                final Expression right = node.getRight();

                final ResolveResult leftResult = _resolver.apply(left);
                final ResolveResult rightResult = _resolver.apply(right);

                if (leftResult != null &&
                    leftResult.getType() != null &&
                    rightResult != null &&
                    rightResult.getType() != null &&
                    TypeUtilities.isBoolean(leftResult.getType()) ^ TypeUtilities.isBoolean(rightResult.getType())) {

                    if (TypeUtilities.isBoolean(leftResult.getType()) &&
                        TypeUtilities.isArithmetic(rightResult.getType())) {

                        final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(rightResult.getType());

                        if (TRUE_NODE.matches(left)) {
                            ((PrimitiveExpression) left).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 1));
                        }
                        else if (FALSE_NODE.matches(left)) {
                            ((PrimitiveExpression) left).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0));
                        }
                        else {
                            convertBooleanToNumeric(left);
                        }
                    }
                    else if (TypeUtilities.isArithmetic(leftResult.getType())) {
                        final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(leftResult.getType());

                        if (TRUE_NODE.matches(right)) {
                            ((PrimitiveExpression) right).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 1));
                        }
                        else if (FALSE_NODE.matches(right)) {
                            ((PrimitiveExpression) right).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0));
                        }
                        else {
                            convertBooleanToNumeric(right);
                        }
                    }
                }
                else {
                    final TypeReference expectedType = TypeUtilities.getExpectedTypeByParent(_resolver, node);

                    if (expectedType != null && TypeUtilities.isBoolean(expectedType)) {
                        final ResolveResult result = _resolver.apply(node);

                        if (result != null &&
                            result.getType() != null &&
                            TypeUtilities.isArithmetic(result.getType())) {

                            convertNumericToBoolean(node, result.getType());
                        }
                    }
                }

                break;
        }

        return null;
    }

    @Override
    public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
        super.visitIfElseStatement(node, data);

        final Expression condition = node.getCondition();
        final ResolveResult conditionResult = _resolver.apply(condition);

        if (conditionResult != null &&
            TypeUtilities.isArithmetic(conditionResult.getType())) {

            convertNumericToBoolean(condition, conditionResult.getType());
        }

        return null;
    }

    @Override
    public Void visitConditionalExpression(final ConditionalExpression node, final Void data) {
        super.visitConditionalExpression(node, data);

        final Expression condition = node.getCondition();
        final ResolveResult conditionResult = _resolver.apply(condition);

        if (conditionResult != null &&
            TypeUtilities.isArithmetic(conditionResult.getType())) {

            convertNumericToBoolean(condition, conditionResult.getType());
        }

        final ResolveResult trueResult = _resolver.apply(node.getTrueExpression());
        final ResolveResult falseResult = _resolver.apply(node.getFalseExpression());
        final TypeReference trueType = trueResult != null ? trueResult.getType() : null;
        final TypeReference falseType = falseResult != null ? falseResult.getType() : null;

        if (trueType != null && falseType != null &&
            trueType.isPrimitive() && falseType.isPrimitive()) {

            convertBooleanBranch(node.getTrueExpression(), trueType, falseType);
            convertBooleanBranch(node.getFalseExpression(), falseType, trueType);
        }

        return null;
    }

    private void convertBooleanBranch(final Expression branch, final TypeReference branchType, final TypeReference otherType) {
        if (TypeUtilities.isBoolean(branchType) && TypeUtilities.isArithmetic(otherType)) {
            convertBooleanToNumeric(branch);
        }
    }

    private Expression convertNumericToBoolean(final Expression node, final TypeReference type) {
        return node.replaceWith(
            input -> new BinaryOperatorExpression(
                node,
                BinaryOperatorType.INEQUALITY,
                new PrimitiveExpression(
                    Expression.MYSTERY_OFFSET,
                    JavaPrimitiveCast.cast(
                        MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(type)
                                      .getSimpleType(),
                        0
                    )
                )
            )
        );
    }

    private Expression convertBooleanToNumeric(final Expression operand) {
        final boolean invert;

        Expression e = operand;

        if (e instanceof UnaryOperatorExpression &&
            ((UnaryOperatorExpression) e).getOperator() == UnaryOperatorType.NOT) {

            final Expression inner = ((UnaryOperatorExpression) e).getExpression();

            inner.remove();
            e.replaceWith(inner);
            e = inner;
            invert = true;
        }
        else {
            invert = false;
        }

        return e.replaceWith(
            input -> new ConditionalExpression(
                (Expression) input,
                new PrimitiveExpression(Expression.MYSTERY_OFFSET, invert ? 0 : 1),
                new PrimitiveExpression(Expression.MYSTERY_OFFSET, invert ? 1 : 0)
            )
        );
    }

    private void recurse(final AstNode replacement) {
        final AstNode parent = replacement.getParent();
        final AstNode toRecurse = parent != null ? parent : replacement;

        if (_stack.contains(toRecurse)) {
            return;
        }

        _stack.addFirst(toRecurse);

        try {
            toRecurse.acceptVisitor(this, null);
        }
        finally {
            _stack.removeFirst();
        }
    }
}
