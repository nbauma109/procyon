package com.strobel.reflection.emit;

import com.strobel.assembler.metadata.Buffer;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

/** The constant pool of the emitter, read back by the class file reader of the decompiler. */
public class EmitterConstantPoolTests {
    private static final String TEXT = "t\u00e9xt\u0000";

    private final ConstantPool pool = new ConstantPool();
    private final ConstantPool.Utf8StringConstant text = pool.getUtf8StringConstant(TEXT);
    private final ConstantPool.StringConstant string = pool.getStringConstant("literal");
    private final ConstantPool.IntegerConstant integer = pool.getIntegerConstant(-7);
    private final ConstantPool.FloatConstant single = pool.getFloatConstant(-0.0f);
    private final ConstantPool.LongConstant large = pool.getLongConstant(1L << 40);
    private final ConstantPool.DoubleConstant real = pool.getDoubleConstant(2.5d);
    private final ConstantPool.TypeInfo type = pool.getTypeInfo(Types.String);
    private final ConstantPool.FieldReference field = pool.getFieldReference(Type.of(System.class).getField("out"));
    private final ConstantPool.MethodReference method = pool.getMethodReference(Types.String.getMethod("length"));
    private final ConstantPool.InterfaceMethodReference interfaceMethod =
        pool.getInterfaceMethodReference(Type.of(List.class).getMethod("size"));
    private final ConstantPool.MethodType methodType = pool.getMethodType(pool.getUtf8StringConstant("()V").index);
    private final ConstantPool.MethodHandle handle =
        pool.getMethodHandle(ConstantPool.ReferenceKind.InvokeVirtual, method.index);
    private final ConstantPool.InvokeDynamicInfo dynamic =
        pool.getInvokeDynamicInfo(0, pool.getNameAndTypeDescriptor("run", "()V").index);

    @Test
    public void valuesAskedForAgainAreShared() {
        assertSame(text, pool.getUtf8StringConstant(TEXT));
        assertSame(string, pool.getStringConstant("literal"));
        assertSame(integer, pool.getIntegerConstant(-7));
        assertSame(single, pool.getFloatConstant(-0.0f));
        assertNotSame(single, pool.getFloatConstant(0.0f));
        assertSame(large, pool.getLongConstant(1L << 40));
        assertSame(real, pool.getDoubleConstant(2.5d));
    }

    @Test
    public void referencesAskedForAgainAreShared() {
        assertSame(type, pool.getTypeInfo(Types.String));
        assertSame(field, pool.getFieldReference(Type.of(System.class).getField("out")));
        assertSame(method, pool.getMethodReference(Types.String.getMethod("length")));
        assertSame(interfaceMethod, pool.getInterfaceMethodReference(Type.of(List.class).getMethod("size")));
        assertSame(methodType, pool.getMethodType(methodType.descriptorIndex));
        assertSame(handle, pool.getMethodHandle(ConstantPool.ReferenceKind.InvokeVirtual, method.index));
        assertSame(dynamic, pool.getInvokeDynamicInfo(0, dynamic.nameAndTypeDescriptorIndex));
    }

    @Test
    public void referencesLeadToWhatTheyName() {
        assertEquals("java/lang/String", type.getName());
        assertEquals("java/lang/System", field.getClassName());
        assertEquals("out", field.getNameAndTypeInfo().getName());
        assertEquals("Ljava/io/PrintStream;", field.getNameAndTypeInfo().getType());
        assertEquals("()V", methodType.getType());
        assertSame(method, handle.getReference());
        assertEquals("run", dynamic.getNameAndTypeDescriptor().getName());
    }

    @Test
    public void entriesAreFoundByTheirIndex() {
        final int textIndex = text.index;
        final int secondSlot = large.index + 1;

        assertThrows(IllegalStateException.class, () -> pool.get(textIndex, ConstantPool.Tag.IntegerConstant));
        assertThrows(IndexOutOfBoundsException.class, () -> pool.get(secondSlot));

        for (final ConstantPool.Entry entry : Arrays.<ConstantPool.Entry>asList(
            text, string, integer, single, large, real, type, field, method, interfaceMethod, methodType, handle,
            dynamic
        )) {
            assertSame(entry, pool.get(entry.index));
            assertTrue(entry.toString(), entry.toString().toLowerCase(Locale.ROOT).contains("index"));
        }
    }

    @Test
    public void everyKindOfConstantCanBeReadBack() {
        final CodeStream stream = new CodeStream();

        pool.write(stream);

        final byte[] bytes = Arrays.copyOf(stream.getData(), stream.getLength());
        final Buffer buffer = new Buffer(bytes);
        final com.strobel.assembler.ir.ConstantPool read = com.strobel.assembler.ir.ConstantPool.read(buffer);

        assertEquals(bytes.length, buffer.position());
        assertEquals(TEXT, read.lookupUtf8Constant(text.index));
        assertEquals("literal", read.lookupStringConstant(string.index));
        assertEquals(-7, read.lookupIntegerConstant(integer.index));
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(read.lookupFloatConstant(single.index)));
        assertEquals(1L << 40, read.lookupLongConstant(large.index));
        assertEquals(2.5d, read.lookupDoubleConstant(real.index), 0d);

        final com.strobel.assembler.ir.ConstantPool.MethodHandleEntry readHandle = read.getEntry(handle.index);

        assertEquals("InvokeVirtual", readHandle.referenceKind.name());
        assertEquals(method.index, readHandle.referenceIndex);
    }

    @Test
    public void entriesTakeTheLengthTheyAnnounce() {
        pool.getMethodHandle(ConstantPool.ReferenceKind.InvokeStatic, method.index);
        pool.getDoubleConstant(1d);
        pool.getLongConstant(1L);
        pool.getIntegerConstant(1);
        pool.getFloatConstant(1f);
        pool.getStringConstant("中");

        final CodeStream stream = new CodeStream();

        pool.write(stream);

        int length = 2;

        for (int i = 1; ; i++) {
            final ConstantPool.Entry entry;

            try {
                entry = pool.get(i);
            }
            catch (final IllegalArgumentException | IndexOutOfBoundsException end) {
                break;
            }

            length += entry.byteLength();
            i += entry.size() - 1;
        }

        assertEquals(length, stream.getLength());
    }
}
