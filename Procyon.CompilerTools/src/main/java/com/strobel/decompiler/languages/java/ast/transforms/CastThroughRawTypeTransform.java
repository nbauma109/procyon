package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.TypeDefinition;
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

    /** Whether the value is, or extends, the generic class of the target with arguments which no value could have at once. */
    private static boolean clashes(final TypeReference target, final TypeReference source) {
        if (!(target instanceof IGenericInstance)) {
            return false;
        }

        TypeReference seen = source;

        if (!target.getInternalName().equals(source.getInternalName())) {
            final TypeDefinition targetClass = target.resolve();

            seen = targetClass != null ? MetadataHelper.asSuper(targetClass, source) : null;
        }

        if (!(seen instanceof IGenericInstance)) {
            return false;
        }

        final List<TypeReference> expected = ((IGenericInstance) target).getTypeArguments();
        final List<TypeReference> actual = ((IGenericInstance) seen).getTypeArguments();

        if (expected.size() != actual.size()) {
            return false;
        }

        for (int i = 0; i < expected.size(); i++) {
            if (argumentClashes(expected.get(i), actual.get(i))) {
                return true;
            }
        }

        return false;
    }

    private static boolean argumentClashes(final TypeReference a, final TypeReference b) {
        if (a.isWildcardType()) {
            if (b.isWildcardType()) {
                return false;
            }
            if (a.hasExtendsBound() && !MetadataHelper.isSubType(b, a.getExtendsBound())) {
                return true;
            }
            return a.hasSuperBound() && !MetadataHelper.isSubType(a.getSuperBound(), b);
        }

        // javac may take a wildcard for anything within its bounds, and one type variable for another.
        return !b.isWildcardType() && !(a.isGenericParameter() && b.isGenericParameter()) &&
               !MetadataHelper.isSameType(a, b, true);
    }
}
