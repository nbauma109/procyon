package com.strobel.assembler.metadata;

import org.junit.Test;

import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

public class LazyTypeReferenceTests {
    @Test
    public void testSharedMetadataSystem() {
        assertSame(MetadataSystem.instance(), MetadataSystem.instance());
    }

    @Test
    public void testRawAndArrayTypesAreCreatedOnce() {
        final TypeDefinition list = new MetadataSystem().lookupType("java/util/ArrayList").resolve();
        final TypeReference rawType = list.getRawType();
        final TypeReference arrayType = list.makeArrayType();

        assertNotSame(list, rawType);
        assertSame(rawType, list.getRawType());
        assertSame(arrayType, list.makeArrayType());
    }
}
