package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.ir.ConstantPool;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.Buffer;
import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.MetadataParser;
import com.strobel.assembler.metadata.TypeReference;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.Assert.*;

public class GeneratedClassRoundTripTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void infersUnboundMethodReferenceReceiversWithoutDebugInformation() throws Exception {
        final String name = "UnboundReferences";
        final String source =
            "import java.util.function.*;\n" +
            "public class UnboundReferences {\n" +
            "    public static String run() {\n" +
            "        Function<String, Integer> length = String::length;\n" +
            "        Function<String, Integer> interfaceLength = CharSequence::length;\n" +
            "        BiFunction<String, Integer, Character> at = String::charAt;\n" +
            "        Function<Integer, Integer> narrow = Number::intValue;\n" +
            "        String prefix = String.valueOf(7);\n" +
            "        Supplier<String> captured = () -> prefix + \"!\";\n" +
            "        return length.apply(\"abc\") + \":\" + interfaceLength.apply(\"abcd\") + \":\" + at.apply(\"xy\", 1) + \":\" + narrow.apply(7) + \":\" + captured.get();\n" +
            "    }\n" +
            "}\n";

        final File original = compile(name, source);
        final String decompiled = decompile(name, Files.readAllBytes(new File(original, name + ".class").toPath()));
        assertFalse(decompiled, decompiled.contains("Function<T,"));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals("3:4:y:7:7!", expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void infersLambdaParametersWithoutDebugInformation() throws Exception {
        final String name = "LambdaParameters";
        final String source =
            "import java.util.function.*;\n" +
            "public class LambdaParameters {\n" +
            "    static int nested(int a) {\n" +
            "        Function<Integer, Function<Integer, Integer>> add = x -> y -> x + y + a;\n" +
            "        return add.apply(1).apply(2);\n" +
            "    }\n" +
            "    static boolean intersection() {\n" +
            "        Runnable r = (Runnable & java.io.Serializable) () -> {};\n" +
            "        return r instanceof java.io.Serializable;\n" +
            "    }\n" +
            "    static Predicate<java.util.List<String>> contextual() {\n" +
            "        return words -> words.get(0).length() > 2;\n" +
            "    }\n" +
            "    public static String run() {\n" +
            "        BinaryOperator<String> longest = (a, b) -> a.length() >= b.length() ? a : b;\n" +
            "        UnaryOperator<Number> narrower = n -> n.intValue() + 1;\n" +
            "        return nested(10) + \":\" + longest.apply(\"alpha\", \"pi\") + \":\" + narrower.apply(2.0) +\n" +
            "               \":\" + intersection() + \":\" + contextual().test(java.util.Arrays.asList(\"abc\"));\n" +
            "    }\n" +
            "}\n";

        final File original = compile(name, source);
        final String decompiled = decompile(name, Files.readAllBytes(new File(original, name + ".class").toPath()));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals("13:alpha:3:true:true", expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void preservesLambdaResultWiderThanAnotherGenericArgument() throws Exception {
        final String name = "ContextLambda";
        final String source =
            "import java.util.*;\n" +
            "import java.util.function.*;\n" +
            "public class ContextLambda {\n" +
            "    interface Shape {}\n" +
            "    static class Small implements Shape {}\n" +
            "    static class Big implements Shape {}\n" +
            "    static <T extends Shape> T create(T existing, BiFunction<? super String, ? super List<Integer>, T> factory) {\n" +
            "        return factory.apply(\"x\", Arrays.asList(7));\n" +
            "    }\n" +
            "    static Shape make(String name, int size) { return new Big(); }\n" +
            "    static Shape convert(Small input) { return create(input, (s, l) -> make(s, l.get(0))); }\n" +
            "    public static String run() { return convert(new Small()).getClass().getSimpleName(); }\n" +
            "}\n";

        final File original = compile(name, source);
        final DecompilerSettings settings = defaultSettings();
        settings.setMergeVariables(true);
        settings.setSimplifyMemberReferences(true);
        settings.setForcedCompilerTarget(CompilerTarget.JDK1_7);
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, name + ".class").getAbsolutePath(), output, settings);
        final String decompiled = output.toString();
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals("Big", expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void preservesGenericLambdaReturnsAndNarrowedMarkerInterfaces() throws Exception {
        final String name = "LambdaReturnAndMarker";
        final String source =
            "import java.util.*;\n" +
            "public class LambdaReturnAndMarker {\n" +
            "    interface Result<T> { List<T> apply(String s); }\n" +
            "    interface Child extends Runnable {}\n" +
            "    static Result<Integer> result() { return s -> Collections.singletonList(s.length()); }\n" +
            "    static boolean narrowed() { return ((Child & Runnable) () -> {}) instanceof Runnable; }\n" +
            "    public static String run() { return result().apply(\"abc\").get(0) + \":\" + narrowed(); }\n" +
            "}\n";

        final File original = compile(name, source);
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, name + ".class").getAbsolutePath(), output, defaultSettings());
        final String decompiled = output.toString();
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals("3:true", expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void removesRedundantStringValueOfInConcatenation() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        assertStringConcatenationRoundTrip(8);
        if (compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_9"))) {
            assertStringConcatenationRoundTrip(9);
        }
    }

    private void assertStringConcatenationRoundTrip(final int release) throws Exception {
        final String name = "StringConversions";
        final String source =
            "public class StringConversions {\n" +
            "    static int state;\n" +
            "    static class Trace { public String toString() { return \"\" + state; } }\n" +
            "    static String suffix() { state = 2; return \"!\"; }\n" +
            "    static String clean(int i, String s, Object o) { return String.valueOf(i) + String.valueOf(s) + String.valueOf(o); }\n" +
            "    static String first(Object o) { return String.valueOf(o) + suffix(); }\n" +
            "    static String chars(char[] c) { return \"chars:\" + String.valueOf(c); }\n" +
            "    static String widened(float f) { return \"float:\" + String.valueOf((double) f); }\n" +
            "    static String small(byte b, short s, char c) { return String.valueOf(b) + \":\" + String.valueOf(s) + \":\" + String.valueOf(c); }\n" +
            "    static String slice(char[] c) { return \"slice:\" + String.valueOf(c, 1, 1); }\n" +
            "    static String numeric(int a, int b) { return String.valueOf(a) + b; }\n" +
            "    static String constant() { return String.valueOf(1) + \"!\"; }\n" +
            "    static String builderConstant() { return new StringBuilder().append(\"a\").append(\"b\").append(String.valueOf(1)).toString(); }\n" +
            "    static String builderVariable(int i) { return new StringBuilder().append(\"a\").append(i).append(String.valueOf(2)).toString(); }\n" +
            "    static String valueOf(int i) { return \"custom\" + i; }\n" +
            "    static String custom(int i) { return \"prefix\" + valueOf(i); }\n" +
            "    public static String run() {\n" +
            "        state = 1; String earlier = first(new Trace());\n" +
            "        return clean(3, null, new Trace()) + \":\" + earlier + \":\" + chars(new char[] {'a', 'b'}) + \":\" +\n" +
            "               small((byte) 3, (short) 4, 'x') + \":\" + slice(new char[] {'a', 'b'}) + \":\" + widened(0.1f) + \":\" + numeric(1, 2) + \":\" + (constant() == \"1!\") + \":\" + custom(7) + \":\" + (builderConstant() == \"ab1\") + \":\" + builderVariable(2);\n" +
            "    }\n" +
            "}\n";
        final File original = compile(name, source, release);
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, name + ".class").getAbsolutePath(), output, defaultSettings());
        final String decompiled = output.toString();
        final int clean = decompiled.indexOf("static String clean(");
        final int first = decompiled.indexOf("static String first(", clean);
        assertTrue(decompiled, clean >= 0 && first > clean);
        assertFalse(decompiled, decompiled.substring(clean, first).contains("String.valueOf("));
        final int builderVariable = decompiled.indexOf("static String builderVariable(");
        final int customValueOf = decompiled.indexOf("static String valueOf(", builderVariable);
        assertTrue(decompiled, builderVariable >= 0 && customValueOf > builderVariable);
        assertFalse(decompiled, decompiled.substring(builderVariable, customValueOf).contains("String.valueOf("));
        final File recompiled = compile(name, decompiled, release);
        try (final URLClassLoader before = loader(original);
             final URLClassLoader after = loader(recompiled)) {
            final Object expected = before.loadClass(name).getMethod("run").invoke(null);
            assertEquals("3null2:1!:chars:ab:3:4:x:slice:b:float:0.10000000149011612:12:false:prefixcustom7:false:a22", expected);
            assertEquals(decompiled, expected, after.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void decompilesInitializersWithoutLineNumberTables() throws Exception {
        final String name = "StrippedFixture";
        final String source =
            "public class StrippedFixture {\n" +
            "    private static int seed;\n" +
            "    private int value;\n" +
            "    static { seed = 7; }\n" +
            "    public StrippedFixture(int input) { this.value = input * seed; }\n" +
            "    public int read() { return value; }\n" +
            "}\n";
        final File original = compile(name, source);
        final byte[] bytecode = Files.readAllBytes(new File(original, name + ".class").toPath());
        final String decompiled = decompile(name, bytecode);
        assertTrue(decompiled, decompiled.contains("seed = 7"));
        assertTrue(decompiled, decompiled.contains("this.value ="));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Class<?> originalType = first.loadClass(name);
            final Class<?> recompiledType = second.loadClass(name);
            for (final int value : new int[]{-3, 0, 6}) {
                final Object expected = originalType.getConstructor(int.class).newInstance(value);
                final Object actual = recompiledType.getConstructor(int.class).newInstance(value);
                assertEquals(value * 7, originalType.getMethod("read").invoke(expected));
                assertEquals(originalType.getMethod("read").invoke(expected),
                    recompiledType.getMethod("read").invoke(actual));
            }
        }
    }

    /** The Eclipse compiler leaves the first of two consecutive loops through a block which only jumps on. */
    @Test
    public void keepsConsecutiveLoopsOfTheEclipseCompilerApart() throws Exception {
        final String name = "ConsecutiveLoops";
        final File original = temporaryFolder.newFolder();

        try (final InputStream input = getClass().getResourceAsStream("/fixtures/ecj/" + name + ".class")) {
            Files.copy(input, new File(original, name + ".class").toPath());
        }

        final String decompiled = decompile(name, Files.readAllBytes(new File(original, name + ".class").toPath()));
        assertFalse(decompiled, decompiled.contains("while (true)"));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            assertEquals(first.loadClass(name).getMethod("run").invoke(null),
                second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    /** A default jump must skip the shared bodies of the other cases. */
    @Test
    public void keepsDefaultJumpOfEclipseStringSwitch() throws Exception {
        assertEcjRoundTrip("StringSwitchFallThrough", "12.2.34.34...", 8);
    }

    @Test
    public void keepsThrowingDefaultOfEclipseStringSwitchExpression() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_14")));
        assertEcjRoundTrip("SwitchExpressionDefault", "<ab><cc>:d", 14);
    }

    @Test
    public void inlinesVoidFieldAccessorsOfEclipseInnerClasses() throws Exception {
        final String name = "VoidFieldAccessors";
        final File original = temporaryFolder.newFolder();

        for (final String suffix : new String[] { "", "$Member", "$Member$Deeper" }) {
            final String file = name + suffix + ".class";
            try (final InputStream input = getClass().getResourceAsStream("/fixtures/ecj/" + file + ".b64")) {
                assertNotNull(file, input);
                Files.copy(Base64.getMimeDecoder().wrap(input), new File(original, file).toPath());
            }
        }

        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, name + ".class").getAbsolutePath(), output,
                             DecompilerSettings.javaDefaults());
        final String decompiled = output.toString();
        assertFalse(decompiled, decompiled.contains("static /* synthetic */ void access$"));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals("0:1:2:4:2", expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    private void assertEcjRoundTrip(final String name, final String result, final int release) throws Exception {
        final File original = temporaryFolder.newFolder();

        try (final InputStream input = getClass().getResourceAsStream("/fixtures/ecj/" + name + ".class")) {
            Files.copy(input, new File(original, name + ".class").toPath());
        }

        final String decompiled = decompile(name, Files.readAllBytes(new File(original, name + ".class").toPath()));
        final File recompiled = compile(name, decompiled, release);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Object expected = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals(result, expected);
            assertEquals(decompiled, expected, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    @Test
    public void recompilesAndExecutesMethodHandleConstants() throws Throwable {
        final String name = "HandleFixture";
        final byte[] bytecode = methodHandleClass(name);
        final File original = temporaryFolder.newFolder();
        Files.write(new File(original, name + ".class").toPath(), bytecode);

        final String decompiled = decompile(name, bytecode);
        assertTrue(decompiled, decompiled.contains(".findStatic(Integer.class, \"parseInt\", type)"));
        assertTrue(decompiled, decompiled.contains(".findVirtual(String.class, \"length\", type)"));
        assertTrue(decompiled, decompiled.contains(".findConstructor(StringBuilder.class, type)"));
        assertTrue(decompiled, decompiled.contains("HANDLE = handle;"));
        final File recompiled = compile(name, decompiled);

        try (final URLClassLoader first = loader(original);
             final URLClassLoader second = loader(recompiled)) {
            final Class<?> originalType = first.loadClass(name);
            final Class<?> recompiledType = second.loadClass(name);
            assertHandleResult(originalType, recompiledType, "staticHandle", 42, "42");
            assertHandleResult(originalType, recompiledType, "virtualHandle", 5, "hello");
            assertHandleResult(originalType, recompiledType, "duplicateHandle", -7, "-7");
            final MethodHandle originalConstructor = handle(originalType, "constructorHandle");
            final MethodHandle recompiledConstructor = handle(recompiledType, "constructorHandle");
            assertEquals(originalConstructor.type(), recompiledConstructor.type());
            final StringBuilder expected = (StringBuilder) originalConstructor.invokeExact();
            final StringBuilder actual = (StringBuilder) recompiledConstructor.invokeExact();
            assertEquals(expected.length(), actual.length());
        }
    }

    private File compile(final String name, final String source) throws IOException {
        return compile(name, source, 8);
    }

    private File compile(final String name, final String source, final int release) throws IOException {
        final File directory = temporaryFolder.newFolder();
        final File file = new File(directory, name + ".java");
        Files.write(file.toPath(), source.getBytes(StandardCharsets.UTF_8));
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("A Java development kit is required.", compiler);
        final String[] arguments = release == 8
                                 ? new String[] { "-g:none", "-source", "8", "-target", "8", "-d", directory.getPath(), file.getPath() }
                                 : new String[] { "-g:none", "--release", Integer.toString(release), "-d", directory.getPath(), file.getPath() };
        assertEquals(source, 0, compiler.run(null, null, null, arguments));
        return directory;
    }

    private static URLClassLoader loader(final File directory) throws IOException {
        return new URLClassLoader(new URL[]{directory.toURI().toURL()}, null);
    }

    private static String decompile(final String name, final byte[] bytecode) {
        final DecompilerSettings settings = defaultSettings();
        settings.setTypeLoader(new CompositeTypeLoader(new ArrayTypeLoader(bytecode), new InputTypeLoader()));
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(name, output, settings);
        return output.toString();
    }

    private static MethodHandle handle(final Class<?> type, final String name) throws Exception {
        return (MethodHandle) type.getMethod(name).invoke(null);
    }

    private static void assertHandleResult(final Class<?> original, final Class<?> recompiled,
                                           final String name, final Object expected,
                                           final Object argument) throws Throwable {
        final MethodHandle originalHandle = handle(original, name);
        final MethodHandle recompiledHandle = handle(recompiled, name);
        assertEquals(originalHandle.type(), recompiledHandle.type());
        assertEquals(expected, originalHandle.invokeWithArguments(argument));
        assertEquals(expected, recompiledHandle.invokeWithArguments(argument));
    }

    private static byte[] methodHandleClass(final String name) {
        final ConstantPool pool = new ConstantPool();
        final MetadataParser parser = new MetadataParser();
        final int thisClass = pool.getTypeInfo(parser.parseTypeDescriptor(name)).index;
        final int superClass = pool.getTypeInfo(parser.parseTypeDescriptor("java/lang/Object")).index;
        final int descriptor = pool.getUtf8StringConstant("()Ljava/lang/invoke/MethodHandle;").index;
        final int code = pool.getUtf8StringConstant("Code").index;
        final int staticHandle = constant(pool, parser, "java/lang/Integer", "parseInt",
            "(Ljava/lang/String;)I", ConstantPool.ReferenceKind.InvokeStatic);
        final int virtualHandle = constant(pool, parser, "java/lang/String", "length",
            "()I", ConstantPool.ReferenceKind.InvokeVirtual);
        final int constructorHandle = constant(pool, parser, "java/lang/StringBuilder", "<init>",
            "()V", ConstantPool.ReferenceKind.NewInvokeSpecial);
        final String[] methods = {"staticHandle", "virtualHandle", "constructorHandle", "duplicateHandle"};
        final int[] handles = {staticHandle, virtualHandle, constructorHandle, staticHandle};
        final int[] names = new int[methods.length];
        for (int index = 0; index < methods.length; index++) {
            names[index] = pool.getUtf8StringConstant(methods[index]).index;
        }

        final Buffer buffer = new Buffer(0);
        buffer.writeInt(0xCAFEBABE).writeShort(0).writeShort(52);
        pool.write(buffer);
        buffer.writeShort(0x0021).writeShort(thisClass).writeShort(superClass);
        buffer.writeShort(0).writeShort(0).writeShort(names.length);
        for (int index = 0; index < names.length; index++) {
            writeHandleMethod(buffer, names[index], descriptor, code, handles[index], index != methods.length - 1);
        }
        buffer.writeShort(0);
        return Arrays.copyOf(buffer.array(), buffer.position());
    }

    private static int constant(final ConstantPool pool, final MetadataParser parser, final String owner,
                                final String name, final String descriptor, final ConstantPool.ReferenceKind kind) {
        final TypeReference type = parser.parseTypeDescriptor(owner);
        final int reference = pool.getMethodReference(parser.parseMethod(type, name, descriptor)).index;
        return new ConstantPool.MethodHandleEntry(pool, kind, reference).index;
    }

    private static void writeHandleMethod(final Buffer buffer, final int name, final int descriptor,
                                          final int code, final int handle, final boolean wide) {
        buffer.writeShort(0x0009).writeShort(name).writeShort(descriptor).writeShort(1);
        final int codeLength;
        if (wide) {
            codeLength = 4;
        }
        else {
            codeLength = 3;
        }
        buffer.writeShort(code).writeInt(12 + codeLength);
        buffer.writeShort(1).writeShort(0).writeInt(codeLength);
        if (wide) {
            buffer.writeByte(OpCode.LDC_W.getCode()).writeShort(handle);
        }
        else {
            buffer.writeByte(OpCode.LDC.getCode()).writeByte(handle);
        }
        buffer.writeByte(OpCode.ARETURN.getCode());
        buffer.writeShort(0).writeShort(0);
    }
}
