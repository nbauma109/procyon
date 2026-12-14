package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstType;
import com.strobel.decompiler.languages.java.ast.CastExpression;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.JavaResolver;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.LambdaExpression;
import com.strobel.decompiler.languages.java.ast.MethodGroupExpression;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.List;

/**
 * Casts through the raw type where the type arguments of a cast clash with those of its value: javac rejects
 * {@code (Factory<List>) factory} for a {@code Factory<ArrayList>}, although the bytecode only checks the class,
 * and accepts {@code (Factory<List>) (Factory) factory}.
 */
public class CastThroughRawTypeTransform extends ContextTrackingVisitor<Void> {
    private final JavaResolver _resolver;

    public CastThroughRawTypeTransform(final DecompilerContext context) {
        super(context);
        _resolver = new JavaResolver(context);
    }

    @Override
    public Void visitCastExpression(final CastExpression node, final Void data) {
        super.visitCastExpression(node, data);

        final TypeReference target = node.getType().toTypeReference();
        final ResolveResult value = _resolver.apply(node.getExpression());
        final TypeReference source = value != null ? value.getType() : null;

        // A lambda or a method reference takes its type from the cast, so there is nothing to go through.
        if (target != null && source != null && !isFunction(node.getExpression()) && clashes(target, source)) {
            final AstType raw = node.getType().clone();

            if (raw instanceof SimpleType) {
                ((SimpleType) raw).getTypeArguments().clear();
                raw.putUserData(Keys.TYPE_REFERENCE, MetadataHelper.erase(target));

                final Expression operand = node.getExpression();

                operand.remove();
                node.setExpression(new CastExpression(raw, operand));
            }
        }

        return null;
    }

    private static boolean isFunction(final Expression expression) {
        Expression value = expression;

        while (value instanceof CastExpression) {
            value = ((CastExpression) value).getExpression();
        }

        return value instanceof LambdaExpression || value instanceof MethodGroupExpression;
    }

    /** Whether both are of one generic class, with arguments which no value could have at once. */
    private static boolean clashes(final TypeReference target, final TypeReference source) {
        if (!(target instanceof IGenericInstance) || !(source instanceof IGenericInstance) ||
            !target.getInternalName().equals(source.getInternalName())) {

            return false;
        }

        final List<TypeReference> expected = ((IGenericInstance) target).getTypeArguments();
        final List<TypeReference> actual = ((IGenericInstance) source).getTypeArguments();

        if (expected.size() != actual.size()) {
            return false;
        }

        for (int i = 0; i < expected.size(); i++) {
            final TypeReference a = expected.get(i);
            final TypeReference b = actual.get(i);

            if (a.isWildcardType()) {
                if (b.isWildcardType()) {
                    continue;
                }
                if (a.hasExtendsBound() && !MetadataHelper.isSubType(b, a.getExtendsBound())) {
                    return true;
                }
                if (a.hasSuperBound() && !MetadataHelper.isSubType(a.getSuperBound(), b)) {
                    return true;
                }
                continue;
            }

            // javac may take a wildcard for anything within its bounds, and one type variable for another.
            if (!b.isWildcardType() && !(a.isGenericParameter() && b.isGenericParameter()) &&
                !MetadataHelper.isSameType(a, b, true)) {

                return true;
            }
        }

        return false;
    }
}
