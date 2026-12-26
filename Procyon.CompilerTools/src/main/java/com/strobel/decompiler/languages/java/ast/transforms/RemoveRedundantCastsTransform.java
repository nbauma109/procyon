/*
 * RemoveRedundantCastsTransform.java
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

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.ParameterDeclaration;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.InvocationExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.MemberReferenceExpression;
import com.strobel.decompiler.semantics.ResolveResult;
import com.strobel.annotations.Nullable;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;
import com.strobel.decompiler.languages.java.ast.CastExpression;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.JavaResolver;
import com.strobel.decompiler.languages.java.ast.ParenthesizedExpression;
import com.strobel.decompiler.languages.java.utilities.RedundantCastUtility;

import java.util.List;

public class RemoveRedundantCastsTransform extends ContextTrackingVisitor<Void> {
    private final JavaResolver _resolver;

    public RemoveRedundantCastsTransform(final DecompilerContext context) {
        super(context);
        _resolver = new JavaResolver(context);
    }

    @Override
    public void run(final AstNode compilationUnit) {
        if (context.getSettings().getRetainRedundantCasts()) {
            return;
        }
        super.run(compilationUnit);
    }

    @Override
    public Void visitCastExpression(final CastExpression node, final Void data) {
        super.visitCastExpression(node, data);

        final List<CastExpression> redundantCasts = RedundantCastUtility.getRedundantCastsInside(
            _resolver,
            skipParenthesesUp(node.getParent())
        );

        if (redundantCasts.contains(node) && !isNeededOnResult(_resolver, node) && !decidesBox(_resolver, node)) {
            RedundantCastUtility.removeCast(node);
        }

        return null;
    }

    /** Tells whether a cast which stands for a boxing call changes the type of its value, hence the class of the box. */
    static boolean decidesBox(final JavaResolver resolver, final CastExpression cast) {
        if (cast.getUserData(Keys.BOXING_CAST) == null) {
            return false;
        }

        AstNode parent = cast.getParent();

        while (parent instanceof ParenthesizedExpression) {
            parent = parent.getParent();
        }

        // Nothing is boxed where the value is cast on to a primitive type.
        if (parent instanceof CastExpression) {
            final TypeReference outer = ((CastExpression) parent).getType().toTypeReference();

            if (outer != null && outer.isPrimitive()) {
                return false;
            }
        }

        final ResolveResult value = resolver.apply(cast.getExpression());
        final TypeReference type = cast.getType().toTypeReference();

        return value != null && value.getType() != null && type != null && type != BuiltinTypes.Boolean && !MetadataHelper.isSameType(type, MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(value.getType()));
    }

    /**
     * Whether an expression is what a member of a raw receiver returns where it declares a type variable of its
     * class.  javac only sees the erasure there, although the types of the call may have been inferred from
     * the cast itself: {@code (String) iterator.next()} on a raw {@code Iterator}.
     */
    static boolean isNeededOnResult(final JavaResolver resolver, final CastExpression cast) {
        final TypeReference type = cast.getType().toTypeReference();

        return type != null && !"java/lang/Object".equals(type.getInternalName()) &&
               isResultOfRawReceiver(resolver, cast.getExpression(), type);
    }

    private static boolean isResultOfRawReceiver(final JavaResolver resolver, final Expression value, final TypeReference castType) {
        // There are no parentheses yet: they are inserted after the transformations.
        if (!(value instanceof InvocationExpression) ||
            !(((InvocationExpression) value).getTarget() instanceof MemberReferenceExpression)) {

            return false;
        }

        final MemberReferenceExpression target = (MemberReferenceExpression) ((InvocationExpression) value).getTarget();
        final MemberReference reference = value.getUserData(Keys.MEMBER_REFERENCE);

        // javac types an implicit lambda parameter from the target of the lambda, not as it was inferred here.
        if (isLambdaParameter(target.getTarget())) {
            return false;
        }

        final ResolveResult receiver = resolver.apply(target.getTarget());
        final MethodDefinition method = reference instanceof MethodReference ? ((MethodReference) reference).resolve() : null;

        if (receiver == null || receiver.getType() == null || method == null || method.isStatic() ||
            !method.getReturnType().containsGenericParameters()) {

            return false;
        }

        final TypeReference type = receiver.getType();

        if (type.isGenericDefinition() || MetadataHelper.isRawType(type)) {
            return true;
        }

        // A receiver of HashMap<Object, Object> returns objects, although the call was typed by the cast.
        // A type variable of the class, not one of the method, whose value the arguments give.
        if (!method.getReturnType().isGenericParameter() ||
            !(((GenericParameter) method.getReturnType()).getOwner() instanceof TypeReference)) {
            return false;
        }

        final GenericParameter variable = (GenericParameter) method.getReturnType();

        // What a variable of an enclosing class stands for is not among the arguments of this class: the cast
        // is kept, as it compiles whether it is needed or not.
        if (!((TypeReference) variable.getOwner()).getInternalName().equals(method.getDeclaringType().getInternalName())) {
            return true;
        }

        final TypeReference declaring = MetadataHelper.asSuper(method.getDeclaringType(), type);

        // The call was typed by the cast, but the receiver only gives what its type arguments say: {@code (Constant) entries.get(i)} on a List<Entry>.
        return declaring instanceof IGenericInstance && isDowncastFrom(castType, ((IGenericInstance) declaring).getTypeArguments().get(variable.getPosition()));
    }

    private static boolean isLambdaParameter(final Expression expression) {
        if (!(expression instanceof IdentifierExpression)) {
            return false;
        }

        final String name = ((IdentifierExpression) expression).getIdentifier();

        for (AstNode node = expression.getParent(); node != null; node = node.getParent()) {
            if (node instanceof LambdaExpression) {
                for (final ParameterDeclaration parameter : ((LambdaExpression) node).getParameters()) {
                    if (parameter.getName().equals(name)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    @Nullable
    private static AstNode skipParenthesesUp(final AstNode e) {
        AstNode result = e;

        while (result instanceof ParenthesizedExpression) {
            result = result.getParent();
        }

        return result;
    }

    /** Tells whether the cast narrows what the receiver returns: to a subtype of the type argument, or from an Object. */
    private static boolean isDowncastFrom(final TypeReference castType, final TypeReference argument) {
        return "java/lang/Object".equals(argument.getInternalName()) ||
               !MetadataHelper.isAssignableFrom(castType, argument) && MetadataHelper.isAssignableFrom(argument, castType);
    }
}
