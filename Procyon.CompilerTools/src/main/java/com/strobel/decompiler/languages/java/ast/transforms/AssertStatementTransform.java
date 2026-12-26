/*
 * AssertStatementTransform.java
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

import com.strobel.core.StringUtilities;

import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MetadataResolver;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;

import static com.strobel.core.CollectionUtilities.*;

public class AssertStatementTransform extends ContextTrackingVisitor<Void> {
    private static final String ASSERTIONS_DISABLED_CHECK_NAME = "assertionsDisabledCheck";
    private static final String ASSERTIONS_DISABLED_FIELD_NAME = "$assertionsDisabled";
    private static final String CONDITION_NAME = "condition";
    private static final String MESSAGE_NAME = "message";

    public AssertStatementTransform(final DecompilerContext context) {
        super(context);
    }

    private static final IfElseStatement ASSERT_PATTERN;
    private static final BinaryOperatorExpression WHILE_ASSERT_CONDITION_PATTERN;
    private static final ThrowStatement THROW_ASSERTION_ERROR_PATTERN;
    private static final AssignmentExpression ASSERTIONS_DISABLED_PATTERN;

    static {
        ASSERT_PATTERN = new IfElseStatement(
            Expression.MYSTERY_OFFSET,
            new Choice(
                new UnaryOperatorExpression(
                    UnaryOperatorType.NOT,
                    new Choice(
                        new BinaryOperatorExpression(
                            new LeftmostBinaryOperandNode(
                                new NamedNode(
                                    ASSERTIONS_DISABLED_CHECK_NAME,
                                    new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType(Pattern.ANY_STRING)).member(ASSERTIONS_DISABLED_FIELD_NAME)
                                ),
                                BinaryOperatorType.LOGICAL_OR,
                                true
                            ).toExpression(),
                            BinaryOperatorType.LOGICAL_OR,
                            new AnyNode(CONDITION_NAME).toExpression()
                        ),
                        new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType(Pattern.ANY_STRING)).member(ASSERTIONS_DISABLED_FIELD_NAME)
                    ).toExpression()
                ),
                new BinaryOperatorExpression(
                    new LeftmostBinaryOperandNode(
                        new UnaryOperatorExpression(
                            UnaryOperatorType.NOT,
                            new NamedNode(
                                ASSERTIONS_DISABLED_CHECK_NAME,
                                new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType(Pattern.ANY_STRING)).member(ASSERTIONS_DISABLED_FIELD_NAME)
                            ).toExpression()
                        ),
                        BinaryOperatorType.LOGICAL_AND,
                        true
                    ).toExpression(),
                    BinaryOperatorType.LOGICAL_AND,
                    new AnyNode("invertedCondition").toExpression()
                )
            ).toExpression(),
            new BlockStatement(
                new ThrowStatement(
                    new ObjectCreationExpression(
                        Expression.MYSTERY_OFFSET,
                        new SimpleType("AssertionError"),
                        new OptionalNode(new AnyNode(MESSAGE_NAME)).toExpression()
                    )
                )
            )
        );

        WHILE_ASSERT_CONDITION_PATTERN = new BinaryOperatorExpression(
            new TypeReferenceExpression(Expression.MYSTERY_OFFSET, new SimpleType(Pattern.ANY_STRING)).member(ASSERTIONS_DISABLED_FIELD_NAME),
            BinaryOperatorType.LOGICAL_OR,
            new AnyNode(CONDITION_NAME).toExpression()
        );

        THROW_ASSERTION_ERROR_PATTERN = new ThrowStatement(
            new ObjectCreationExpression(
                Expression.MYSTERY_OFFSET,
                new SimpleType("AssertionError"),
                new OptionalNode(new AnyNode(MESSAGE_NAME)).toExpression()
            )
        );

        ASSERTIONS_DISABLED_PATTERN = new AssignmentExpression(
            new NamedNode(
                ASSERTIONS_DISABLED_FIELD_NAME,
                new Choice(
                    new IdentifierExpression(Expression.MYSTERY_OFFSET, ASSERTIONS_DISABLED_FIELD_NAME),
                    new TypedNode(TypeReferenceExpression.class).toExpression().member(ASSERTIONS_DISABLED_FIELD_NAME)
                )
            ).toExpression(),
            new UnaryOperatorExpression(
                UnaryOperatorType.NOT,
                new InvocationExpression(
                    Expression.MYSTERY_OFFSET,
                    new MemberReferenceExpression(
                        Expression.MYSTERY_OFFSET,
                        new NamedNode(
                            "type",
                            new ClassOfExpression(
                                Expression.MYSTERY_OFFSET,
                                new SimpleType(Pattern.ANY_STRING)
                            )
                        ).toExpression(),
                        "desiredAssertionStatus"
                    )
                )
            )
        );
    }

    @Override
    public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
        super.visitIfElseStatement(node, data);

        transformAssert(node);

        return null;
    }

    @Override
    public Void visitWhileStatement(final WhileStatement node, final Void data) {
        super.visitWhileStatement(node, data);

        transformWhileAssert(node);

        return null;
    }

    private void transformWhileAssert(final WhileStatement node) {
        if (!(node.getEmbeddedStatement() instanceof BlockStatement)) {
            return;
        }

        final AstNode next = node.getNextSibling();

        if (!(next instanceof ThrowStatement) || node.getRole() != next.getRole()) {
            return;
        }

        final Match conditionMatch = WHILE_ASSERT_CONDITION_PATTERN.match(node.getCondition());
        final Match throwMatch = THROW_ASSERTION_ERROR_PATTERN.match(next);

        if (!conditionMatch.success() || !throwMatch.success() || hasBreakTargeting(node)) {
            return;
        }

        final Expression condition = firstOrDefault(conditionMatch.<Expression>get(CONDITION_NAME));
        condition.remove();

        final AssertStatement assertStatement = new AssertStatement(condition.getOffset());
        assertStatement.setCondition(condition);

        if (throwMatch.has(MESSAGE_NAME)) {
            final Expression message = firstOrDefault(throwMatch.<Expression>get(MESSAGE_NAME));
            message.remove();
            assertStatement.setMessage(message);
        }

        final BlockStatement body = (BlockStatement) node.getEmbeddedStatement();
        body.getStatements().insertBefore(body.getStatements().firstOrNullObject(), assertStatement);
        node.setCondition(new PrimitiveExpression(Expression.MYSTERY_OFFSET, Boolean.TRUE));
        next.remove();
    }

    private static boolean hasBreakTargeting(final WhileStatement loop) {
        final String label = loop.getParent() instanceof LabeledStatement
                             ? ((LabeledStatement) loop.getParent()).getLabel()
                             : null;

        for (final AstNode descendant : loop.getDescendantsAndSelf()) {
            if (!(descendant instanceof BreakStatement)) {
                continue;
            }
            final String target = ((BreakStatement) descendant).getLabel();
            if (StringUtilities.isNullOrEmpty(target) ? innermostBreakable(descendant) == loop : target.equals(label)) {
                return true;
            }
        }
        return false;
    }

    private static AstNode innermostBreakable(final AstNode node) {
        for (AstNode current = node.getParent(); current != null; current = current.getParent()) {
            if (current instanceof SwitchStatement || AstNode.isLoop(current)) {
                return current;
            }
        }
        return null;
    }

    @Override
    public Void visitAssignmentExpression(final AssignmentExpression node, final Void data) {
        super.visitAssignmentExpression(node, data);

        removeAssertionsDisabledAssignment(node);

        return null;
    }

    private void removeAssertionsDisabledAssignment(final AssignmentExpression node) {
        if (context.getSettings().getShowSyntheticMembers()) {
            return;
        }

        final Match m = ASSERTIONS_DISABLED_PATTERN.match(node);

        if (!m.success()) {
            return;
        }

        final AstNode parent = node.getParent();

        if (!(parent instanceof ExpressionStatement &&
              parent.getParent() instanceof BlockStatement &&
              parent.getParent().getParent() instanceof MethodDeclaration)) {

            return;
        }

        final MethodDeclaration staticInitializer = (MethodDeclaration) parent.getParent().getParent();
        final MethodDefinition methodDefinition = staticInitializer.getUserData(Keys.METHOD_DEFINITION);

        if (methodDefinition == null || !methodDefinition.isTypeInitializer()) {
            return;
        }

        final Expression field = first(m.<IdentifierExpression>get(ASSERTIONS_DISABLED_FIELD_NAME));
        final ClassOfExpression type = m.<ClassOfExpression>get("type").iterator().next();
        final MemberReference reference = field.getUserData(Keys.MEMBER_REFERENCE);

        if (!(reference instanceof FieldReference)) {
            return;
        }

        final FieldDefinition resolvedField = ((FieldReference) reference).resolve();

        if (resolvedField == null || !resolvedField.isSynthetic()) {
            return;
        }

        final TypeReference typeReference = type.getType().getUserData(Keys.TYPE_REFERENCE);

        if (typeReference != null &&
            (MetadataResolver.areEquivalent(context.getCurrentType(), typeReference) ||
             MetadataHelper.isEnclosedBy(context.getCurrentType(), typeReference))) {

            parent.remove();

            if (staticInitializer.getBody().getStatements().isEmpty()) {
                staticInitializer.remove();
            }
        }
    }

    /** Replaces the operation which has the value as an operand with its other operand. */
    private static void removeOperand(final Expression operand) {
        final BinaryOperatorExpression operation = (BinaryOperatorExpression) operand.getParent();
        final Expression other = operation.getLeft() == operand ? operation.getRight() : operation.getLeft();

        other.remove();
        operation.replaceWith(other);
    }

    private AssertStatement transformAssert(final IfElseStatement ifElse) {
        final Match m = ASSERT_PATTERN.match(ifElse);

        if (!m.success()) {
            return null;
        }

        final Expression assertionsDisabledCheck = firstOrDefault(m.<Expression>get(ASSERTIONS_DISABLED_CHECK_NAME));

        Expression condition = firstOrDefault(m.<Expression>get(CONDITION_NAME));

        if (condition == null) {
            condition = firstOrDefault(m.<Expression>get("invertedCondition"));

            if (condition != null) {
                // The leading check of whether assertions are disabled goes, and every other operand of the chain stays.
                if (assertionsDisabledCheck != null) {
                    removeOperand((Expression) assertionsDisabledCheck.getParent());
                    condition = ifElse.getCondition();
                }

                condition = condition.replaceWith(
                    input -> new UnaryOperatorExpression(UnaryOperatorType.NOT, (Expression) input)
                );
            }
        }
        else if (assertionsDisabledCheck != null) {
            removeOperand(assertionsDisabledCheck);
            condition = ((UnaryOperatorExpression) ifElse.getCondition()).getExpression();
        }

        final AssertStatement assertStatement = new AssertStatement(
            condition == null ? ifElse.getOffset() : condition.getOffset()
        );

        if (condition != null) {
            condition.remove();
            assertStatement.setCondition(condition);
        }
        else {
            assertStatement.setCondition(new PrimitiveExpression(Expression.MYSTERY_OFFSET, false));
        }

        if (m.has(MESSAGE_NAME)) {
            Expression message = firstOrDefault(m.<Expression>get(MESSAGE_NAME));

            while (message instanceof CastExpression) {
                message = ((CastExpression) message).getExpression();
            }

            message.remove();
            assertStatement.setMessage(message);
        }

        ifElse.replaceWith(assertStatement);

        return assertStatement;
    }
}
