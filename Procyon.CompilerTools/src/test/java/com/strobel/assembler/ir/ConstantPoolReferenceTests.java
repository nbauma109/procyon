package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import org.junit.Test;

import static org.junit.Assert.*;

public class ConstantPoolReferenceTests {
    @Test
    public void serializesFieldMethodAndInterfaceReferences() {
        final ConstantPool pool = new ConstantPool();
        final TypeDefinition fixture = resolve(Fixture.class);
        final FieldDefinition field = fixture.getDeclaredFields().get(0);
        final MethodDefinition method = method(fixture, "value");
        final MethodDefinition interfaceMethod = method(resolve(Operation.class), "apply");
        final ConstantPool.FieldReferenceEntry fieldEntry = pool.getFieldReference(field);
        final ConstantPool.MethodReferenceEntry methodEntry = pool.getMethodReference(method);
        final ConstantPool.InterfaceMethodReferenceEntry interfaceEntry = pool.getInterfaceMethodReference(interfaceMethod);
        assertSame(fieldEntry, pool.getFieldReference(field));
        assertSame(methodEntry, pool.getMethodReference(method));
        assertSame(interfaceEntry, pool.getInterfaceMethodReference(interfaceMethod));

        final ConstantPool restored = roundTrip(pool);
        assertReference(restored, fieldEntry, ConstantPool.Tag.FieldReference, "number", "I");
        assertReference(restored, methodEntry, ConstantPool.Tag.MethodReference, "value", "()I");
        assertReference(restored, interfaceEntry, ConstantPool.Tag.InterfaceMethodReference, "apply", "(I)I");
    }

    @Test
    public void serializesMethodHandlesAndDynamicCallSites() {
        final ConstantPool pool = new ConstantPool();
        final ConstantPool.MethodReferenceEntry method = pool.getMethodReference(method(resolve(Fixture.class), "value"));
        final ConstantPool.MethodHandleEntry handle = pool.getMethodHandle(ConstantPool.ReferenceKind.InvokeVirtual, method.index);
        final ConstantPool.Utf8StringConstantEntry signature = pool.getUtf8StringConstant("()I");
        final ConstantPool.MethodTypeEntry methodType = pool.getMethodType(signature.index);
        final ConstantPool.NameAndTypeDescriptorEntry descriptor = pool.getNameAndTypeDescriptor("value", "()I");
        final ConstantPool.InvokeDynamicInfoEntry dynamic = pool.getInvokeDynamicInfo(0, descriptor.index);
        assertSame(handle, pool.getMethodHandle(ConstantPool.ReferenceKind.InvokeVirtual, method.index));
        assertSame(methodType, pool.getMethodType(signature.index));
        assertSame(dynamic, pool.getInvokeDynamicInfo(0, descriptor.index));
        final ConstantPool restored = roundTrip(pool);
        final ConstantPool.MethodHandleEntry restoredHandle = restored.getEntry(handle.index);
        final ConstantPool.MethodTypeEntry restoredType = restored.getEntry(methodType.index);
        final ConstantPool.InvokeDynamicInfoEntry restoredDynamic = restored.getEntry(dynamic.index);
        assertEquals(method.index, restoredHandle.getReference().index);
        assertEquals(ConstantPool.ReferenceKind.InvokeVirtual, restoredHandle.referenceKind);
        assertEquals("()I", restoredType.getType());
        assertEquals("value", restoredDynamic.getNameAndTypeDescriptor().getName());
        assertEquals("()I", restoredDynamic.getNameAndTypeDescriptor().getType());
    }

    private static void assertReference(final ConstantPool pool, final ConstantPool.ReferenceEntry expected,
                                        final ConstantPool.Tag tag, final String name, final String signature) {
        final ConstantPool.ReferenceEntry actual = pool.getEntry(expected.index);
        assertEquals(tag, actual.getTag());
        assertEquals(expected.getClassName(), actual.getClassName());
        assertEquals(name, actual.getNameAndTypeInfo().getName());
        assertEquals(signature, actual.getNameAndTypeInfo().getType());
    }

    private static ConstantPool roundTrip(final ConstantPool pool) {
        final Buffer buffer = new Buffer();
        pool.write(buffer);
        buffer.flip();
        return ConstantPool.read(buffer);
    }

    private static TypeDefinition resolve(final Class<?> type) {
        return MetadataSystem.instance().lookupType(type.getName().replace('.', '/')).resolve();
    }

    private static MethodDefinition method(final TypeDefinition type, final String name) {
        for (final MethodDefinition method : type.getDeclaredMethods()) {
            if (name.equals(method.getName())) {
                return method;
            }
        }
        throw new AssertionError("Missing fixture method: " + name);
    }

    public interface Operation {
        int apply(int value);
    }

    public static class Fixture {
        public int number;

        public int value() {
            return number;
        }
    }
}
