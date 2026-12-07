package com.strobel.decompiler.languages.java.ast;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.Assert.*;

public class CompilationUnitTests {
    @Test
    public void listsTopLevelTypesInSourceOrder() {
        final CompilationUnit unit = unit();

        assertEquals("[First, Second]", names(unit.getTypes(false)).toString());
        assertEquals("[First, Second]", names(unit.getTypes()).toString());
    }

    @Test
    public void listsInnerTypesAfterTheTypeWhichDeclaresThem() {
        assertEquals("[First, Inner, Second]", names(unit().getTypes(true)).toString());
    }

    @Test
    public void ends() {
        final Iterator<TypeDeclaration> iterator = unit().getTypes(false).iterator();

        assertTrue(iterator.hasNext());
        assertTrue(iterator.hasNext());
        iterator.next();
        iterator.next();
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertFalse(new CompilationUnit().getTypes(true).iterator().hasNext());
    }

    @Test
    public void remembersItsFileAndComparesByItsTypes() {
        final CompilationUnit unit = unit();
        final CompilationUnit same = unit();

        unit.setFileName("Source.java");

        assertEquals("Source.java", unit.getFileName());
        assertEquals(NodeType.UNKNOWN, unit.getNodeType());
        assertNull(unit.getTopExpression());
        assertTrue(unit.matches(same, com.strobel.decompiler.patterns.Match.createNew()));
        assertFalse(unit.matches(new CompilationUnit(), com.strobel.decompiler.patterns.Match.createNew()));
        assertFalse(unit.matches(new IdentifierExpression("x"), com.strobel.decompiler.patterns.Match.createNew()));
    }

    private static CompilationUnit unit() {
        final CompilationUnit unit = new CompilationUnit();
        final TypeDeclaration first = declaration("First");
        final TypeDeclaration second = declaration("Second");

        first.addChild(declaration("Inner"), Roles.TYPE_MEMBER);
        unit.addChild(first, CompilationUnit.TYPE_ROLE);
        unit.addChild(second, CompilationUnit.TYPE_ROLE);

        return unit;
    }

    private static TypeDeclaration declaration(final String name) {
        final TypeDeclaration declaration = new TypeDeclaration();

        declaration.setName(name);
        return declaration;
    }

    private static List<String> names(final Iterable<TypeDeclaration> types) {
        final List<String> names = new ArrayList<>();

        for (final TypeDeclaration type : types) {
            names.add(type.getName());
        }

        return names;
    }
}
