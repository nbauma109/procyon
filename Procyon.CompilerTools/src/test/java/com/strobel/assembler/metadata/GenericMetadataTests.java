package com.strobel.assembler.metadata;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class GenericMetadataTests {
    public static class Parent<T extends Number> {
        public T value;

        public T read() {
            return value;
        }

        public T convert(final T input) {
            return input;
        }

        public T convert(final T input, final int offset) {
            if (offset == 0) {
                return value;
            }
            return input;
        }

        public T convert(final T input, final long offset) {
            if (offset == 0L) {
                return value;
            }
            return input;
        }

        public class Inner {
        }
    }

    public static class Child extends Parent<Integer> {
    }

    @Test
    public void resolvesNestedTypesAndGenericScopes() {
        final TypeDefinition parent = definition(Parent.class);
        final TypeDefinition child = definition(Child.class);
        final TypeDefinition inner = definition(Parent.Inner.class);
        assertTrue(MetadataHelper.areGenericsSupported(parent));
        assertFalse(MetadataHelper.areGenericsSupported(null));
        assertEquals(definition(GenericMetadataTests.class).getInternalName(),
            MetadataHelper.getOutermostEnclosingType(inner).getInternalName());
        assertTrue(MetadataHelper.isEnclosedBy(inner, parent));
        assertFalse(MetadataHelper.isEnclosedBy(parent, inner));
        assertFalse(MetadataHelper.isEnclosedBy(inner, null));
        assertTrue(MetadataHelper.canReferenceTypeVariablesOf(parent, inner));
        assertTrue(MetadataHelper.canReferenceTypeVariablesOf(parent, parent));
        assertFalse(MetadataHelper.canReferenceTypeVariablesOf(child, child));
        assertFalse(MetadataHelper.canReferenceTypeVariablesOf(null, inner));
    }

    @Test
    public void substitutesInheritedGenericMembers() {
        final TypeDefinition parent = definition(Parent.class);
        final TypeDefinition child = definition(Child.class);
        final TypeReference closed = MetadataHelper.asSuper(parent, child);
        assertNotNull(closed);
        assertEquals("L" + parent.getInternalName() + "<Ljava/lang/Integer;>;", closed.getSignature());
        assertEquals(1, MetadataHelper.getUnboundGenericParameterCount(parent));
        assertEquals(0, MetadataHelper.getUnboundGenericParameterCount(closed));
        assertEquals(0, MetadataHelper.getUnboundGenericParameterCount(null));

        final List<MethodReference> readers = MetadataHelper.findMethods(child, method -> method.getName().equals("read"));
        assertEquals(1, readers.size());
        assertEquals("java/lang/Integer", readers.get(0).getReturnType().getInternalName());
        final FieldDefinition field = parent.getDeclaredFields().get(0);
        assertEquals("value", field.getName());
        assertEquals("java/lang/Integer", MetadataHelper.asMemberOf(field, closed).getFieldType().getInternalName());
    }

    @Test
    public void findsOverloadsAndErasesGenericSignatures() {
        final TypeDefinition parent = definition(Parent.class);
        final TypeDefinition child = definition(Child.class);
        final List<MethodReference> methods = MetadataHelper.findMethods(child, method -> method.getName().equals("convert"));
        assertEquals(3, methods.size());
        for (final MethodReference method : methods) {
            assertEquals("java/lang/Integer", method.getReturnType().getInternalName());
            assertEquals("java/lang/Integer", method.getParameters().get(0).getParameterType().getInternalName());
            assertEquals(method.getParameters().size() == 2, MetadataHelper.isOverloadCheckingRequired(method));
        }
        assertTrue(MetadataHelper.findMethods(child, method -> method.getName().equals("absent")).isEmpty());
        final TypeReference closed = MetadataHelper.asSuper(parent, child);
        final TypeReference array = closed.makeArrayType();
        assertEquals("[L" + parent.getInternalName() + ";", MetadataHelper.eraseRecursive(array).getSignature());
        final List<TypeReference> types = Arrays.asList(BuiltinTypes.Integer, array, BuiltinTypes.Long);
        final List<TypeReference> erased = MetadataHelper.eraseRecursive(types);
        assertSame(BuiltinTypes.Integer, erased.get(0));
        assertEquals("[L" + parent.getInternalName() + ";", erased.get(1).getSignature());
        assertSame(BuiltinTypes.Long, erased.get(2));
    }

    private static TypeDefinition definition(final Class<?> type) {
        final TypeDefinition definition = MetadataSystem.instance()
            .lookupType(type.getName().replace('.', '/')).resolve();
        assertNotNull(definition);
        return definition;
    }
}
