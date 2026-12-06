package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeReference;
import org.junit.Test;

import static org.junit.Assert.*;

public class ConstantPoolRoundTripTests {
    @Test
    public void serializesAndReadsEveryLiteralKind() {
        final ConstantPool pool = new ConstantPool();
        final int text = pool.getUtf8StringConstant("a\u0000é中").index;
        final int string = pool.getStringConstant("hello").index;
        final int integer = pool.getIntegerConstant(-123456).index;
        final int wide = pool.getLongConstant(123456789012345L).index;
        final int floating = pool.getFloatConstant(-3.25f).index;
        final int decimal = pool.getDoubleConstant(123.456d).index;
        assertSame(pool.get(integer), pool.getIntegerConstant(-123456));
        assertSame(pool.get(wide), pool.getLongConstant(123456789012345L));
        assertSame(pool.get(floating), pool.getFloatConstant(-3.25f));
        assertSame(pool.get(decimal), pool.getDoubleConstant(123.456d));
        assertSame(pool.get(string), pool.getStringConstant("hello"));
        final Buffer buffer = new Buffer();
        pool.write(buffer);
        buffer.flip();
        final ConstantPool restored = ConstantPool.read(buffer);
        assertEquals("a\u0000é中", restored.lookupUtf8Constant(text));
        assertEquals("hello", restored.lookupStringConstant(string));
        assertEquals(-123456, restored.lookupIntegerConstant(integer));
        assertEquals(123456789012345L, restored.lookupLongConstant(wide));
        assertEquals(-3.25f, restored.lookupFloatConstant(floating), 0.0f);
        assertEquals(123.456d, restored.lookupDoubleConstant(decimal), 0.0d);
        assertEquals(Integer.valueOf(-123456), restored.lookupConstant(integer));
        assertThrows(IllegalStateException.class, () -> restored.lookupStringConstant(integer));
        assertThrows(IndexOutOfBoundsException.class, () -> restored.get(wide + 1));
    }

    @Test
    public void serializesTypeAndDescriptorEntries() {
        final ConstantPool pool = new ConstantPool();
        final TypeReference type = MetadataSystem.instance().lookupType("java/lang/String");
        final ConstantPool.TypeInfoEntry entry = pool.getTypeInfo(type);
        final ConstantPool.NameAndTypeDescriptorEntry descriptor = pool.getNameAndTypeDescriptor("length", "()I");
        assertSame(entry, pool.getTypeInfo(type));
        assertSame(descriptor, pool.getNameAndTypeDescriptor("length", "()I"));
        final Buffer buffer = new Buffer();
        pool.write(buffer);
        buffer.flip();
        final ConstantPool restored = ConstantPool.read(buffer);
        final ConstantPool.TypeInfoEntry restoredType = restored.getEntry(entry.index);
        final ConstantPool.NameAndTypeDescriptorEntry restoredDescriptor = restored.getEntry(descriptor.index);
        assertEquals("java/lang/String", restoredType.getName());
        assertEquals("length", restoredDescriptor.getName());
        assertEquals("()I", restoredDescriptor.getType());
    }

    @Test
    public void frozenPoolReusesExistingEntriesAndRejectsNewLiterals() {
        final ConstantPool pool = new ConstantPool();
        final ConstantPool.IntegerConstantEntry existing = pool.getIntegerConstant(42);
        pool.freeze();
        assertSame(existing, pool.getIntegerConstant(42));
        assertNull(pool.getIntegerConstant(43));
        assertNull(pool.getLongConstant(43L));
        assertNull(pool.getFloatConstant(43.0f));
        assertNull(pool.getDoubleConstant(43.0d));
        assertNull(pool.getUtf8StringConstant("missing"));
    }
}
