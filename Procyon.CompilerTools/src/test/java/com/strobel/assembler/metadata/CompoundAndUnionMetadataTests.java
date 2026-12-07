package com.strobel.assembler.metadata;

import org.junit.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class CompoundAndUnionMetadataTests {
    @Test
    public void formatsIntersectionWithClassBound() {
        final TypeReference number = type(Number.class);
        final TypeReference serializable = type(Serializable.class);
        final CompoundTypeReference intersection =
            new CompoundTypeReference(number, Collections.singletonList(serializable));
        assertTrue(intersection.isCompoundType());
        assertSame(number, intersection.getUnderlyingType());
        assertEquals("Ljava/lang/Number;:Ljava/io/Serializable;", intersection.getSignature());
        assertEquals("Ljava/lang/Number;", intersection.getErasedSignature());
        assertFalse(intersection.containsGenericParameters());
    }

    @Test
    public void resolvesIntersectionWithoutClassBound() {
        final TypeReference runnable = type(Runnable.class);
        final TypeReference serializable = type(Serializable.class);
        final CompoundTypeReference intersection =
            new CompoundTypeReference(null, Arrays.asList(runnable, serializable));
        assertEquals(":Ljava/lang/Runnable;:Ljava/io/Serializable;", intersection.getSignature());
        final TypeDefinition resolved = intersection.resolve();
        assertTrue(resolved.isCompoundType());
        assertEquals(intersection.getSignature(), resolved.getSignature());
        assertEquals(runnable.getInternalName(), resolved.getUnderlyingType().getInternalName());
    }

    @Test
    public void preservesIntersectionWhenCallerChangesInterfaceList() {
        final TypeReference runnable = type(Runnable.class);
        final List<TypeReference> interfaces = new ArrayList<>();
        interfaces.add(runnable);
        final CompoundTypeReference intersection = new CompoundTypeReference(null, interfaces);
        interfaces.clear();
        assertEquals(Collections.singletonList(runnable), intersection.getInterfaces());
        assertEquals(runnable.getInternalName(), intersection.getInternalName());
        final List<TypeReference> bounds = intersection.getInterfaces();
        assertThrows(UnsupportedOperationException.class, bounds::clear);
    }

    @Test
    public void preservesResolvedIntersectionWhenCallerChangesInterfaceList() {
        final TypeReference runnable = type(Runnable.class);
        final List<TypeReference> interfaces = new ArrayList<>();
        interfaces.add(runnable);
        final CompoundTypeDefinition intersection =
            new CompoundTypeDefinition(null, interfaces, MetadataSystem.instance());
        interfaces.clear();
        assertEquals(Collections.singletonList(runnable), intersection.getInterfaces());
        final List<TypeReference> bounds = intersection.getInterfaces();
        assertThrows(UnsupportedOperationException.class, bounds::clear);
    }

    @Test
    public void flattensUnionsAndPreservesFirstOccurrenceOrder() {
        final TypeReference first = type(IllegalArgumentException.class);
        final TypeReference second = type(IllegalStateException.class);
        final TypeReference third = type(UnsupportedOperationException.class);
        final TypeReference union = UnionType.of(first, UnionType.of(second, third), first);
        assertTrue(union.isUnionType());
        assertEquals(Arrays.asList(first, second, third), ((UnionType) union).getAlternatives());
        assertEquals("IllegalArgumentException | IllegalStateException | UnsupportedOperationException",
                     union.getSimpleName());
        assertSame(first, UnionType.of(first, first));
        assertSame(first, UnionType.of(first));
    }

    private static TypeReference type(final Class<?> type) {
        return MetadataSystem.instance().lookupType(type.getName().replace('.', '/'));
    }
}
