package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.WildcardType;
import com.strobel.core.StrongBox;
import com.strobel.decompiler.languages.java.ast.BlockStatement;
import com.strobel.decompiler.languages.java.ast.Keys;
import com.strobel.decompiler.languages.java.ast.SimpleType;
import com.strobel.decompiler.languages.java.ast.Statement;
import com.strobel.decompiler.languages.java.ast.VariableDeclarationStatement;
import org.junit.Test;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class DeclareLocalClassesTransformTests {
    private static final MetadataSystem METADATA = MetadataSystem.instance();
    private static final TypeReference TARGET = METADATA.lookupType("java/lang/String");
    private static final TypeDefinition LIST = METADATA.lookupType("java/util/List").resolve();
    private static final TypeDefinition MAP = METADATA.lookupType("java/util/Map").resolve();

    private static void assertReference(final TypeReference reference,
                                        final TypeReference target,
                                        final boolean expected) {
        final SimpleType syntax = new SimpleType("Type");
        syntax.putUserData(Keys.TYPE_REFERENCE, reference);
        final VariableDeclarationStatement statement = new VariableDeclarationStatement(syntax, "value");
        final StrongBox<Statement> point = new StrongBox<>();

        DeclareLocalClassesTransform.findDeclarationPoint(target, true, new BlockStatement(statement), point, null);

        if (expected) {
            assertSame(statement, point.get());
        }
        else {
            assertNull(point.get());
        }
    }

    @Test
    public void findsReferencesThroughArraysBoundsAndArguments() {
        assertReference(TARGET.makeArrayType(), TARGET.makeArrayType(), true);
        assertReference(WildcardType.makeExtends(TARGET), TARGET, true);
        assertReference(WildcardType.makeSuper(TARGET), TARGET, true);
        assertReference(LIST.makeGenericType(TARGET), TARGET, true);
        assertReference(LIST, TARGET, false);
        assertReference(WildcardType.makeSuper(LIST), TARGET, false);
        assertReference(WildcardType.makeExtends(new GenericParameter("T")), TARGET, false);
    }

    @Test
    public void ignoresMissingTypeMetadata() {
        assertReference(null, TARGET, false);
        assertReference(TARGET, null, false);
    }

    @Test
    public void recursiveBoundsDoNotHideLaterTypeArguments() {
        final TypeDefinition enumType = METADATA.lookupType("java/lang/Enum").resolve();
        final TypeReference recursive = enumType.getGenericParameters().get(0);

        assertReference(recursive, TARGET, false);
        assertReference(MAP.makeGenericType(recursive, TARGET), TARGET, true);
        assertReference(MAP.makeGenericType(recursive, recursive), TARGET, false);
    }
}
