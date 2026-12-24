/*
 * RewriteForLegacyTargetTransform.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.LanguageFeature;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstBuilder;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.CastExpression;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.ExpressionStatement;
import com.strobel.decompiler.languages.java.ast.InvocationExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.MemberReferenceExpression;
import com.strobel.decompiler.languages.java.ast.SimpleType;

/**
 * Writes what a class compiled before Java 5 needs, so that it can be compiled for the same target again: the types of
 * the libraries it uses have no type arguments there, and cloning an array gives no more than an object.
 */
public class RewriteForLegacyTargetTransform extends ContextTrackingVisitor<Void> {

    public RewriteForLegacyTargetTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public void run(final AstNode compilationUnit) {
        if (!context.isSupported(LanguageFeature.GENERICS)) {
            super.run(compilationUnit);
        }
    }

    @Override
    public Void visitSimpleType(final SimpleType node, final Void data) {
        super.visitSimpleType(node, data);
        node.getTypeArguments().clear();
        return null;
    }

    @Override
    public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
        super.visitMemberReferenceExpression(node, data);
        node.getTypeArguments().clear();
        return null;
    }

    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void data) {
        super.visitInvocationExpression(node, data);

        final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE) != null
                                       ? node.getUserData(Keys.MEMBER_REFERENCE)
                                       : node.getTarget().getUserData(Keys.MEMBER_REFERENCE);

        if (node.getArguments().isEmpty() &&
            member instanceof MethodReference &&
            "clone".equals(member.getName()) &&
            !(node.getParent() instanceof CastExpression) &&
            !(node.getParent() instanceof ExpressionStatement)) {

            final TypeReference arrayType = member.getDeclaringType();

            if (arrayType.isArray()) {
                final AstBuilder builder = context.getUserData(Keys.AST_BUILDER);

                if (builder != null) {
                    node.replaceWith(e -> new CastExpression(builder.convertType(arrayType), (Expression) e));
                }
            }
        }

        return null;
    }
}
