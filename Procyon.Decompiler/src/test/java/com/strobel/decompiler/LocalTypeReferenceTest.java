package com.strobel.decompiler;

import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.core.StrongBox;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.languages.java.ast.transforms.DeclareLocalClassesTransform;
import org.junit.Test;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * A local type has to be declared before an intersection naming it.  Only local interfaces occur in
 * the intersections which are written, and Java 8 has none to compile, hence the syntax built here.
 */
public class LocalTypeReferenceTest {
    @Test
    public void findsTheTypesNamedByAnIntersection() {
        final Statement statement = new ExpressionStatement(
            new CastExpression(
                new IntersectionType(type("java/lang/Runnable"), type("java/lang/Cloneable")),
                new NullReferenceExpression(Expression.MYSTERY_OFFSET)
            )
        );

        final BlockStatement block = new BlockStatement();

        block.add(statement);

        assertSame(statement, declarationPoint("java/lang/Runnable", block));
        assertSame(statement, declarationPoint("java/lang/Cloneable", block));
        assertNull(declarationPoint("java/lang/Comparable", block));
    }

    private static Statement declarationPoint(final String name, final BlockStatement block) {
        final TypeDeclaration declaration = new TypeDeclaration();
        final StrongBox<Statement> result = new StrongBox<>();

        declaration.putUserData(Keys.TYPE_DEFINITION, resolve(name));
        DeclareLocalClassesTransform.findDeclarationPoint(declaration, block, result, null);

        return result.get();
    }

    private static AstType type(final String name) {
        final TypeDefinition definition = resolve(name);
        final SimpleType type = new SimpleType(definition.getSimpleName());

        type.putUserData(Keys.TYPE_REFERENCE, definition);

        return type;
    }

    private static TypeDefinition resolve(final String name) {
        return MetadataSystem.instance().lookupType(name).resolve();
    }
}
