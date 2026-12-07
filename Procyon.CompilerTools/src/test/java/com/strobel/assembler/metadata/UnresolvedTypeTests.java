package com.strobel.assembler.metadata;

import org.junit.Test;

import static org.junit.Assert.*;

/** A class which cannot be loaded is still described by what its descriptor says. */
public class UnresolvedTypeTests {
    private final MetadataParser parser = new MetadataParser(MetadataSystem.instance());

    @Test
    public void describesAMissingTopLevelClass() {
        final TypeReference type = parser.parseTypeDescriptor("no/such/Type");

        assertEquals("Type", type.getName());
        assertEquals("Type", type.getSimpleName());
        assertEquals("no.such", type.getPackageName());
        assertEquals("no.such.Type", type.getFullName());
        assertEquals("no/such/Type", type.getInternalName());
        assertEquals("Lno/such/Type;", type.getSignature());
        assertEquals("Lno/such/Type;", type.getErasedSignature());
        assertFalse(type.isGenericDefinition());
        assertFalse(type.isGenericType());
        assertFalse(type.isPrimitive());
        assertTrue(type.getGenericParameters().isEmpty());
        assertNull(type.resolve());
        assertNull(type.getDeclaringType());
    }

    @Test
    public void describesAMissingClassInTheDefaultPackage() {
        final TypeReference type = parser.parseTypeDescriptor("missing");

        assertEquals("missing", type.getFullName());
        assertEquals("", type.getPackageName());
        assertEquals("Lmissing;", type.getSignature());
        assertNull(type.resolve());
    }

    @Test
    public void describesAMissingNestedClassThroughItsOwner() {
        final TypeReference type = parser.parseTypeDescriptor("no/such/Outer$Inner");

        assertEquals("no/such/Outer$Inner", type.getInternalName());
        assertEquals("no.such", type.getPackageName());
        assertTrue(type.getFullName(), type.getFullName().endsWith("Inner"));
        assertTrue(type.getSimpleName(), type.getSimpleName().endsWith("Inner"));
    }

    @Test
    public void instantiatesAMissingGenericClass() {
        final TypeReference raw = parser.parseTypeDescriptor("no/such/Box");
        final TypeReference string = parser.parseTypeDescriptor("java/lang/String");
        final TypeReference box = parser.parseTypeSignature("Lno/such/Box<Ljava/lang/String;>;");

        assertEquals("no.such.Box", raw.getFullName());
        assertEquals(raw.getInternalName(), box.getInternalName());
        assertTrue(box.isGenericType());
        assertFalse(box.isGenericDefinition());
        assertEquals("Lno/such/Box<Ljava/lang/String;>;", box.getSignature());
        assertEquals("Lno/such/Box;", box.getErasedSignature());
        assertEquals(string.getInternalName(), ((IGenericInstance) box).getTypeArguments().get(0).getInternalName());

        final TypeReference made = raw.makeGenericType(string);

        assertTrue(made.isGenericType());
        assertEquals("Lno/such/Box<Ljava/lang/String;>;", made.getSignature());
        assertThrows(IllegalArgumentException.class, raw::makeGenericType);
    }
}
