package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class ConstantPoolCases {
    private ConstantPoolCases() {}

    public static class ConstantPoolReferenceTests {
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

    /** A constant pool read from a class file has to be written back byte for byte. */
    public static class ConstantPoolRewriteTests {
        /** The magic number and the two version numbers come before the constant pool. */
        private static final int HEADER_LENGTH = 8;

        @Test
        public void poolsOfTheClassLibraryAreWrittenBack() throws IOException {
            final File library = new File(System.getProperty("java.home"), "lib/rt.jar");

            // Later class libraries are not packaged as an archive.
            assumeTrue(library.isFile());

            final List<String> failures = new ArrayList<>();
            int checked = 0;

            try (final JarFile jar = new JarFile(library)) {
                int index = 0;

                for (final Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                    final JarEntry entry = entries.nextElement();

                    if (entry.getName().endsWith(".class") && index++ % 16 == 0) {
                        try (final InputStream stream = jar.getInputStream(entry)) {
                            if (!isWrittenBack(read(stream))) {
                                failures.add(entry.getName());
                            }
                        }

                        checked++;
                    }
                }
            }

            assertTrue(String.valueOf(checked), checked > 500);
            assertTrue(failures.size() + " pools differ: " + failures, failures.isEmpty());
        }

        private static boolean isWrittenBack(final byte[] classFile) {
            final Buffer source = new Buffer(classFile);

            source.position(HEADER_LENGTH);

            final ConstantPool pool = ConstantPool.read(source);
            final Buffer target = new Buffer(0);

            pool.write(target);

            final List<ConstantPool.Entry> entries = new ArrayList<>();

            for (int i = 1, count = unsignedShort(classFile, HEADER_LENGTH); i < count; i++) {
                final ConstantPool.Entry entry = pool.get(i);

                assertSame(entry, pool.get(i, entry.getTag()));
                assertNotNull(entry.toString());
                entries.add(entry);

                // The two slots of a long or a double hold a single entry.
                i += entry.size() - 1;
            }

            int length = 2;

            for (final ConstantPool.Entry entry : entries) {
                length += entry.byteLength();
            }

            final byte[] expected = Arrays.copyOfRange(classFile, HEADER_LENGTH, source.position());
            final byte[] written = Arrays.copyOf(target.array(), target.position());

            return length == expected.length && Arrays.equals(expected, written);
        }

        private static int unsignedShort(final byte[] bytes, final int offset) {
            return (bytes[offset] & 0xff) << 8 | bytes[offset + 1] & 0xff;
        }

        private static byte[] read(final InputStream stream) throws IOException {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];

            for (int count = stream.read(buffer); count >= 0; count = stream.read(buffer)) {
                bytes.write(buffer, 0, count);
            }

            return bytes.toByteArray();
        }
    }

    public static class ConstantPoolRoundTripTests {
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
}
