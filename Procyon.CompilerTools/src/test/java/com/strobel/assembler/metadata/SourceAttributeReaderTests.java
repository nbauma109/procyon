package com.strobel.assembler.metadata;

import com.strobel.assembler.ir.ConstantPool;
import com.strobel.assembler.ir.attributes.*;
import com.strobel.assembler.metadata.annotations.*;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** The static attribute reader has to decode class files as the format defines them. */
public class SourceAttributeReaderTests {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Inner {
        int value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Everything {
        byte b() default 1;

        char c() default 'c';

        short s() default 2;

        boolean z() default true;

        int i() default 3;

        long j() default 4L;

        float f() default 5f;

        double d() default 6d;

        String text() default "text";

        Class<?> type() default String.class;

        RetentionPolicy policy() default RetentionPolicy.CLASS;

        int[] numbers() default { 7, 8 };

        Inner nested() default @Inner(9);
    }

    @Target(java.lang.annotation.ElementType.PARAMETER)
    @interface Hidden {
    }

    static final class Sample {
        static final int CONSTANT = 42;

        @Everything(b = 10, c = 'x', s = 11, z = false, i = 12, j = 13L, f = 14f, d = 15d, text = "t",
                    type = Integer.class, policy = RetentionPolicy.SOURCE, numbers = { 16 }, nested = @Inner(17))
        void annotated(@Inner(18) final int first, @Hidden final String second) {
            // Only the attributes of the method and of its parameters are read.
        }

        int guarded(final String text) throws IOException, InterruptedException {
            if (text == null) {
                throw new IOException("no text");
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            try {
                return Integer.parseInt(text);
            }
            catch (final NumberFormatException e) {
                return CONSTANT;
            }
        }

        Callable<String> local() {
            class Local implements Callable<String> {
                @Override
                public String call() {
                    return "local";
                }
            }
            return new Local();
        }
    }

    private static final String EVERYTHING =
        "Everything(b=Byte 10, c=Character x, s=Short 11, z=Boolean false, i=Integer 12, j=Long 13, f=Float 14.0, " +
        "d=Double 15.0, text=String t, type=class java/lang/Integer, policy=RetentionPolicy.SOURCE, " +
        "numbers=[Integer 16], nested=Inner(value=Integer 17))";

    @Test
    public void readsTheAttributesOfACompiledClass() throws IOException {
        final ClassFile sample = parse(bytes(Sample.class));
        final Map<String, SourceAttribute> annotated = sample.method("annotated");
        final Map<String, SourceAttribute> guarded = sample.method("guarded");

        assertEquals(42, ((ConstantValueAttribute) sample.field("CONSTANT").get("ConstantValue")).getValue());
        assertEquals("SourceAttributeReaderTests.java",
                     ((SourceFileAttribute) sample.attributes.get("SourceFile")).getSourceFile());

        final AnnotationsAttribute annotations = (AnnotationsAttribute) annotated.get("RuntimeVisibleAnnotations");

        assertEquals(EVERYTHING, describe(annotations.getAnnotations()[0]));

        final ParameterAnnotationsAttribute visible =
            (ParameterAnnotationsAttribute) annotated.get("RuntimeVisibleParameterAnnotations");
        final ParameterAnnotationsAttribute invisible =
            (ParameterAnnotationsAttribute) annotated.get("RuntimeInvisibleParameterAnnotations");

        assertEquals("Inner(value=Integer 18)", describe(visible.getAnnotations()[0][0]));
        assertEquals(0, visible.getAnnotations()[1].length);
        assertEquals(0, invisible.getAnnotations()[0].length);
        assertEquals("Hidden()", describe(invisible.getAnnotations()[1][0]));

        final ExceptionsAttribute thrown = (ExceptionsAttribute) guarded.get("Exceptions");

        assertEquals("java/io/IOException", thrown.getExceptionTypes().get(0).getInternalName());
        assertEquals("java/lang/InterruptedException", thrown.getExceptionTypes().get(1).getInternalName());

        final CodeAttribute code = (CodeAttribute) guarded.get("Code");

        assertEquals("java/lang/NumberFormatException",
                     code.getExceptionTableEntries().get(0).getCatchType().getInternalName());

        final LocalVariableTableAttribute variables = find(code.getAttributes(), "LocalVariableTable");
        final Map<String, String> types = new LinkedHashMap<>();

        for (final LocalVariableTableEntry entry : variables.getEntries()) {
            assertFalse(entry.toString(), entry.isBadType());
            types.put(entry.getName(), entry.getType().getInternalName());
        }

        assertEquals("java/lang/String", types.get("text"));
        assertEquals("java/lang/NumberFormatException", types.get("e"));

        final CodeAttribute parameters = (CodeAttribute) annotated.get("Code");
        final LocalVariableTableAttribute arguments = find(parameters.getAttributes(), "LocalVariableTable");

        assertEquals("I", arguments.getEntries().get(1).getType().getInternalName());

        final LineNumberTableAttribute lines = find(code.getAttributes(), "LineNumberTable");

        assertTrue(lines.getEntries().size() >= 3);

        final ClassFile local = parse(bytes(sample.name + "$1Local"));
        final EnclosingMethodAttribute enclosing = (EnclosingMethodAttribute) local.attributes.get("EnclosingMethod");

        assertEquals(sample.name, enclosing.getEnclosingType().getInternalName());
        assertEquals("local", enclosing.getEnclosingMethod().getName());

        final ClassFile everything = parse(bytes(Everything.class));
        final AnnotationDefaultAttribute fallback =
            (AnnotationDefaultAttribute) everything.method("numbers").get("AnnotationDefault");

        assertEquals("[Integer 7, Integer 8]", describe(fallback.getDefaultValue()));
    }

    /** The annotation package has a reader of its own, which has to agree with the one used for class files. */
    @Test
    public void bothAnnotationReadersAgree() throws IOException {
        final ClassFile sample = parse(bytes(Sample.class));
        final Buffer blob = new Buffer(sample.raw("annotated", "RuntimeVisibleAnnotations"));

        assertEquals(1, blob.readUnsignedShort());

        final CustomAnnotation annotation =
            com.strobel.assembler.metadata.annotations.AnnotationReader.read(sample.scope, blob);

        assertEquals(EVERYTHING, describe(annotation));
        assertEquals(blob.size(), blob.position());
    }

    @Test
    public void consumesEveryAttributeOfTheClassLibrary() throws IOException {
        final File library = new File(System.getProperty("java.home"), "lib/rt.jar");

        // Later class libraries are not packaged as an archive.
        assumeTrue(library.isFile());

        final List<String> failures = new ArrayList<>();
        int checked = 0;

        try (final JarFile jar = new JarFile(library)) {
            int index = 0;

            for (final Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                final JarEntry entry = entries.nextElement();

                if (entry.getName().endsWith(".class") && index++ % 64 == 0) {
                    try (final InputStream stream = jar.getInputStream(entry)) {
                        parse(read(stream));
                    }
                    catch (final RuntimeException | AssertionError e) {
                        failures.add(entry.getName() + ": " + e);
                    }

                    checked++;
                }
            }
        }

        assertTrue(String.valueOf(checked), checked > 200);
        assertTrue(failures.size() + " classes failed: " + failures.subList(0, Math.min(5, failures.size())),
                   failures.isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static <T extends SourceAttribute> T find(final List<SourceAttribute> attributes, final String name) {
        return (T) SourceAttribute.find(name, attributes);
    }

    private static String describe(final CustomAnnotation annotation) {
        final StringBuilder text = new StringBuilder(annotation.getAnnotationType().getSimpleName()).append('(');
        String separator = "";

        // The simple name of a type parsed from a descriptor keeps its outer class.
        text.delete(0, text.lastIndexOf("$") + 1);

        for (final AnnotationParameter parameter : annotation.getParameters()) {
            text.append(separator).append(parameter.getMember()).append('=').append(describe(parameter.getValue()));
            separator = ", ";
        }

        return text.append(')').toString();
    }

    private static String describe(final AnnotationElement element) {
        if (element instanceof ConstantAnnotationElement) {
            final Object value = ((ConstantAnnotationElement) element).getConstantValue();
            return value.getClass().getSimpleName() + " " + value;
        }
        if (element instanceof ClassAnnotationElement) {
            return "class " + ((ClassAnnotationElement) element).getClassType().getInternalName();
        }
        if (element instanceof EnumAnnotationElement) {
            final EnumAnnotationElement constant = (EnumAnnotationElement) element;
            return constant.getEnumType().getSimpleName() + "." + constant.getEnumConstantName();
        }
        if (element instanceof AnnotationAnnotationElement) {
            return describe(((AnnotationAnnotationElement) element).getAnnotation());
        }

        final List<String> values = new ArrayList<>();

        for (final AnnotationElement value : ((ArrayAnnotationElement) element).getElements()) {
            values.add(describe(value));
        }

        return values.toString();
    }

    /** The attributes of a class and of its members, each decoded by the static reader. */
    private static final class ClassFile {
        private String name;
        private IMetadataScope scope;
        private final Map<String, Map<String, SourceAttribute>> fields = new LinkedHashMap<>();
        private final Map<String, Map<String, SourceAttribute>> methods = new LinkedHashMap<>();
        private final Map<String, byte[]> blobs = new LinkedHashMap<>();
        private Map<String, SourceAttribute> attributes;

        private Map<String, SourceAttribute> field(final String field) {
            return fields.get(field);
        }

        private Map<String, SourceAttribute> method(final String method) {
            return methods.get(method);
        }

        private byte[] raw(final String method, final String attribute) {
            return blobs.get(method + '/' + attribute);
        }
    }

    private static ClassFile parse(final byte[] bytes) {
        final Buffer buffer = new Buffer(bytes);

        // The magic number and the two version numbers.
        buffer.position(8);

        final ConstantPool pool = ConstantPool.read(buffer);
        final MetadataSystem system = new MetadataSystem(new ClasspathTypeLoader());

        buffer.readUnsignedShort();

        final ConstantPool.TypeInfoEntry thisClass = pool.getEntry(buffer.readUnsignedShort());
        final TypeDefinition type = new TypeDefinition();
        final String internalName = thisClass.getName();
        final int delimiter = internalName.lastIndexOf('/');

        type.setResolver(system);
        type.setPackageName(delimiter < 0 ? "" : internalName.substring(0, delimiter).replace('/', '.'));
        type.setName(internalName.substring(delimiter + 1));

        final ClassFile result = new ClassFile();

        result.name = internalName;
        result.scope = new ClassFileReader.Scope(new MetadataParser(type), type, pool);

        buffer.readUnsignedShort();

        final int interfaces = buffer.readUnsignedShort();

        buffer.position(buffer.position() + 2 * interfaces);

        for (final Map<String, Map<String, SourceAttribute>> members : Arrays.asList(result.fields, result.methods)) {
            for (int i = 0, count = buffer.readUnsignedShort(); i < count; i++) {
                buffer.readUnsignedShort();

                final String member = pool.lookupUtf8Constant(buffer.readUnsignedShort());

                buffer.readUnsignedShort();
                members.put(member, attributes(system, result, pool, buffer, member));
            }
        }

        result.attributes = attributes(system, result, pool, buffer, "");

        assertEquals(buffer.size(), buffer.position());

        return result;
    }

    private static Map<String, SourceAttribute> attributes(
        final MetadataSystem system,
        final ClassFile result,
        final ConstantPool pool,
        final Buffer buffer,
        final String member) {

        final Map<String, SourceAttribute> attributes = new LinkedHashMap<>();

        for (int i = 0, count = buffer.readUnsignedShort(); i < count; i++) {
            final int start = buffer.position();
            final String name = pool.lookupUtf8Constant(buffer.readUnsignedShort());
            final int length = buffer.readInt();
            final int end = start + 6 + length;

            result.blobs.put(member + '/' + name, Arrays.copyOfRange(buffer.array(), start + 6, end));

            // Inner classes are decoded by the class reader itself.
            if (!"InnerClasses".equals(name)) {
                buffer.position(start);
                attributes.put(name, SourceAttribute.readAttribute(system, result.scope, buffer));
                assertEquals(name, end, buffer.position());
            }

            buffer.position(end);
        }

        return Collections.unmodifiableMap(attributes);
    }

    private static byte[] bytes(final Class<?> type) throws IOException {
        return bytes(type.getName().replace('.', '/'));
    }

    private static byte[] bytes(final String internalName) throws IOException {
        try (final InputStream stream =
                 SourceAttributeReaderTests.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
            assertNotNull(internalName, stream);
            return read(stream);
        }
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
