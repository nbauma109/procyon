package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.WildcardType;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstType;
import com.strobel.decompiler.languages.java.ast.CastExpression;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CastThroughRawTypeTransformTests {
    private static boolean insertsRawCast(final TypeReference sourceArg, final TypeReference targetArg) {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeDefinition listDef = metadata.lookupType("java/util/List").resolve();
        final TypeReference sourceType = listDef.makeGenericType(sourceArg);
        final TypeReference targetType = listDef.makeGenericType(targetArg);

        final AstType targetAstType = new SimpleType("List");
        targetAstType.putUserData(Keys.TYPE_REFERENCE, targetType);
        ((SimpleType) targetAstType).getTypeArguments().add(new SimpleType("Object"));

        final AstType sourceAstType = new SimpleType("List");
        sourceAstType.putUserData(Keys.TYPE_REFERENCE, sourceType);
        ((SimpleType) sourceAstType).getTypeArguments().add(new SimpleType("Object"));

        final CastExpression sourceCast = new CastExpression(
            sourceAstType,
            new IdentifierExpression(Expression.MYSTERY_OFFSET, "list")
        );

        final CastExpression cast = new CastExpression(targetAstType, sourceCast);
        new CastThroughRawTypeTransform(new DecompilerContext()).run(cast);
        return cast.getExpression() != sourceCast;
    }

    @Test
    public void insertsRawCastWhenWildcardBoundsClash() {
        final MetadataSystem metadata = MetadataSystem.instance();
        final TypeReference numberType = metadata.lookupType("java/lang/Number");
        final TypeReference integerType = metadata.lookupType("java/lang/Integer");
        final TypeReference stringType = metadata.lookupType("java/lang/String");

        assertTrue(insertsRawCast(stringType, WildcardType.makeExtends(numberType)));
        assertFalse(insertsRawCast(integerType, WildcardType.makeExtends(numberType)));

        assertTrue(insertsRawCast(stringType, WildcardType.makeSuper(integerType)));
        assertFalse(insertsRawCast(numberType, WildcardType.makeSuper(integerType)));

        assertFalse(insertsRawCast(WildcardType.unbounded(), WildcardType.makeExtends(numberType)));
        assertFalse(insertsRawCast(BuiltinTypes.Object, WildcardType.unbounded()));
    }
}
