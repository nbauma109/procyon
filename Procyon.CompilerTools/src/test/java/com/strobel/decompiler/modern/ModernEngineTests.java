/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class ModernEngineTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void defaultPipelineRecompilesAndPreservesArithmetic() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int run(int a, int b) { return (a + 11) * (b - 3) ^ 9; } " +
            "public static long wide(long a, long b) { return (a - b) * 123L; } " +
            "public static double fraction(double a, double b) { return (a + 2.5) / b; } " +
            "public static int identity(int a) { return a; } "+
            "public static int choose(int a, int b) { if (a < b) return a + 1; return b - 1; } }");
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getPath(), output);
        final File rebuilt = compile(output.toString());
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int x : new int[]{0, -1, 123, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
                assertEquals(left.getMethod("run", int.class, int.class).invoke(null, x, 9),
                             right.getMethod("run", int.class, int.class).invoke(null, x, 9));
            }
            for (int x : new int[]{-1, 0, 1, 10}) {
                assertEquals(left.getMethod("choose", int.class, int.class).invoke(null, x, 1),
                             right.getMethod("choose", int.class, int.class).invoke(null, x, 1));
            }
            assertEquals(left.getMethod("wide", long.class, long.class).invoke(null, Long.MIN_VALUE, 2L),
                         right.getMethod("wide", long.class, long.class).invoke(null, Long.MIN_VALUE, 2L));
            assertEquals(left.getMethod("fraction", double.class, double.class).invoke(null, 2d, 0d),
                         right.getMethod("fraction", double.class, double.class).invoke(null, 2d, 0d));
        }
    }

    @Test
    public void lambdaCapturesAndDescriptorAdaptationRoundTrip() throws Exception {
        final File original = compile("import java.util.function.*; public class Fixture { " +
            "static int effects; int count; Fixture(int count) { this.count = count; } " +
            "static Fixture receiver() { effects++; return new Fixture(7); } " +
            "static long widen(int n) { effects++; return n + 2L; } " +
            "int value() { return count; } " +
            "int capturingThis(int n) { IntSupplier s = () -> count + n; count++; return s.getAsInt(); } " +
            "static Supplier<? extends Number> generic(int n) { return () -> n; } " +
            "public static String run(int n) { effects = 0; IntSupplier[] steps = new IntSupplier[3]; " +
            "for (int i = 0; i < steps.length; i++) { int copy = i * n; steps[i] = () -> copy; } " +
            "IntSupplier bound = receiver()::value; Function<Integer,Long> f = Fixture::widen; " +
            "Fixture self = new Fixture(8); return steps[0].getAsInt() + \",\" + steps[2].getAsInt() + \",\" + " +
            "bound.getAsInt() + \",\" + f.apply(n) + \",\" + self.capturingThis(n) + \",\" + generic(n).get() + \",\" + effects; } " +
            "public static int checkBadArgument() { effects = 0; Function f = (Function<Integer,Long>) Fixture::widen; " +
            "try { f.apply(\"bad\"); return -1; } catch (ClassCastException e) { return effects; } } " +
            "public static int checkNullReceiver() { String s = null; effects = 0; " +
            "try { Supplier<Integer> r = s::length; effects++; return -1; } catch (NullPointerException e) { return effects; } } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("->"));
        assertTrue(source, source.contains("Supplier<? extends Number>"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int n : new int[]{-3, 0, 9})
                assertEquals(left.getMethod("run", int.class).invoke(null, n), right.getMethod("run", int.class).invoke(null, n));
            for (String check : new String[]{"checkBadArgument", "checkNullReceiver"})
                assertEquals(left.getMethod(check).invoke(null), right.getMethod(check).invoke(null));
        }
    }

    @Test
    public void serializableLambdaMarkersAndCapturesRoundTrip() throws Exception {
        final File original = compile("import java.util.function.*; import java.io.Serializable; public class Fixture { " +
            "public interface Marker {} " +
            "public static IntSupplier capture(int n, long extra, String text) { " +
            "return (IntSupplier & Marker & Serializable) () -> n + (int) extra + text.length(); } " +
            "public static Function<String,Integer> reference() { return (Function<String,Integer> & Serializable) String::length; } " +
            "public static Runnable marker() { return (Runnable & Marker) () -> {}; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("Serializable"));
        assertTrue(source, source.contains("(Marker)"));
        assertFalse(source, source.contains("$deserializeLambda$"));
        final File rebuilt = compile(source);
        for (final File classes : new File[]{original, rebuilt}) {
            try (URLClassLoader classLoader = loader(classes)) {
                final Class<?> fixture = classLoader.loadClass("Fixture");
                final Class<?> marker = classLoader.loadClass("Fixture$Marker");
                final Object captured = fixture.getMethod("capture", int.class, long.class, String.class)
                    .invoke(null, 4, 7L, "abc");
                assertTrue(marker.isInstance(captured));
                assertTrue(captured instanceof java.io.Serializable);
                final Object copy = serializationRoundTrip(captured, classLoader);
                assertTrue(marker.isInstance(copy));
                assertEquals(14, ((java.util.function.IntSupplier) copy).getAsInt());
                final Object reference = fixture.getMethod("reference").invoke(null);
                assertEquals(4, ((java.util.function.Function) serializationRoundTrip(reference, classLoader)).apply("abcd"));
                final Object marked = fixture.getMethod("marker").invoke(null);
                assertTrue(marker.isInstance(marked));
                assertFalse(marked instanceof java.io.Serializable);
            }
        }
    }

    private static Object serializationRoundTrip(final Object value, final ClassLoader loader) throws Exception {
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream output = new java.io.ObjectOutputStream(bytes)) {
            output.writeObject(value);
        }
        try (java.io.ObjectInputStream input = new java.io.ObjectInputStream(
            new java.io.ByteArrayInputStream(bytes.toByteArray())) {
            @Override
            protected Class<?> resolveClass(final java.io.ObjectStreamClass descriptor)
                throws java.io.IOException, ClassNotFoundException {
                try { return Class.forName(descriptor.getName(), false, loader); }
                catch (ClassNotFoundException e) { return super.resolveClass(descriptor); }
            }
        }) {
            return input.readObject();
        }
    }

    @Test
    public void modifiedDeserializationAdapterIsNotSilentlyRemoved() throws Exception {
        final File original = compile("public class Fixture { static Object run() { " +
            "return (Runnable & java.io.Serializable) () -> {}; } }");
        final java.nio.file.Path classFile = new File(original, "Fixture.class").toPath();
        final org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(java.nio.file.Files.readAllBytes(classFile)).accept(node, 0);
        final org.objectweb.asm.tree.MethodNode adapter = node.methods.stream()
            .filter(m -> "$deserializeLambda$".equals(m.name)).findFirst().get();
        adapter.instructions.insert(new org.objectweb.asm.tree.MethodInsnNode(
            INVOKESTATIC, "java/lang/System", "gc", "()V", false));
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        java.nio.file.Files.write(classFile, writer.toByteArray());
        try {
            decompile(original);
            fail("An arbitrary synthetic method must not be discarded");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("deserialization adapter"));
        }
    }

    @Test
    public void alternateLambdaBridgeSignaturesStillFailExplicitly() {
        final org.objectweb.asm.Handle bootstrap = new org.objectweb.asm.Handle(H_INVOKESTATIC,
            "java/lang/invoke/LambdaMetafactory", "altMetafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;", false);
        final org.objectweb.asm.Handle helper = new org.objectweb.asm.Handle(
            H_INVOKESTATIC, "Fixture", "body", "(Ljava/lang/String;)Ljava/lang/String;", false);
        final org.objectweb.asm.tree.InvokeDynamicInsnNode indy = new org.objectweb.asm.tree.InvokeDynamicInsnNode(
            "apply", "()Ljava/util/function/Function;", bootstrap,
            org.objectweb.asm.Type.getMethodType("(Ljava/lang/Object;)Ljava/lang/Object;"), helper,
            org.objectweb.asm.Type.getMethodType("(Ljava/lang/String;)Ljava/lang/String;"), 4, 1,
            org.objectweb.asm.Type.getMethodType("(Ljava/lang/String;)Ljava/lang/String;"));
        try {
            LambdaLowering.implementation(indy);
            fail("Additional bridge signatures are not yet reconstructed");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("bridge signatures"));
        }
    }

    @Test
    public void staticMemberTypesAndNonGenericHierarchyRoundTrip() throws Exception {
        final File original = compile("public class Fixture { " +
            "interface Step { int apply(int n) throws IllegalArgumentException; default int twice(int n) { return apply(n) * 2; } } " +
            "abstract static class Base implements Step { int count; public abstract int apply(int n); } " +
            "static final class Dollar$Name extends Base { public int apply(int n) { count += n; return count; } " +
            "static class Deeper { static int value() { return 7; } } } " +
            "static Step create() { return new Dollar$Name(); } " +
            "public static int run(int n) { Step step = create(); return step.twice(n) + step.apply(2) + Dollar$Name.Deeper.value(); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("class Dollar$Name extends Base"));
        assertTrue(source, source.contains("interface Step"));
        assertTrue(source, source.contains("default int twice"));
        assertTrue(source, source.contains("Dollar$Name.Deeper.value()"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            for (int n : new int[]{-3, 0, 9})
                assertEquals(a.loadClass("Fixture").getMethod("run", int.class).invoke(null, n),
                             b.loadClass("Fixture").getMethod("run", int.class).invoke(null, n));
            assertEquals(a.loadClass("Fixture$Dollar$Name").getSuperclass().getName(),
                         b.loadClass("Fixture$Dollar$Name").getSuperclass().getName());
        }
        final byte[] root = Files.readAllBytes(new File(original, "Fixture.class").toPath());
        assertEquals(source, ModernDecompiler.decompile(root,
            name -> Files.readAllBytes(new File(original, name + ".class").toPath())).source);
        try {
            ModernDecompiler.decompile(root);
            fail("Missing member bytes must not silently erase the nested declaration");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("missing member class"));
        }
    }

    @Test
    public void enumConstructorParametersAndConstantBodiesRoundTrip() throws Exception {
        final File original = compile("public class Fixture { " +
            "enum Kind { FIRST(\"a\", 2, 9L, 3.5), SECOND(\"b\", 7, 11L, 2.5) { " +
            "String label() { return super.label() + \"!\"; } }; " +
            "private final String text; private final int number; private final long wide; private final double fraction; " +
            "Kind(String text, int number, long wide, double fraction) { " +
            "this.text = text; this.number = number; this.wide = wide; this.fraction = fraction; } " +
            "String label() { return text + number + \":\" + wide + \":\" + fraction; } } " +
            "public static String run() { return Kind.FIRST.label() + Kind.SECOND.label() + " +
            "Kind.valueOf(\"SECOND\").ordinal() + Kind.SECOND.getClass().getName(); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("private Kind(String p0, int p1, long p2, double p3)"));
        assertTrue(source, source.contains("super.label()"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals(a.loadClass("Fixture").getMethod("run").invoke(null),
                         b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void typedCatchInsideSwitchAndLoopKeepsItsNormalContinuation() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int run(int n) { int total = 0; " +
            "for (int i = 0; i < 4; i++) { switch(i) { case 1: " +
            "try { total += 100 / n; } catch (ArithmeticException ex) { total -= 5; } " +
            "break; case 2: total += 7; break; default: total += i; } total += 10; } return total; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("catch (ArithmeticException"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            for (int n : new int[]{0, 1, -3, 10})
                assertEquals(a.loadClass("Fixture").getMethod("run", int.class).invoke(null, n),
                             b.loadClass("Fixture").getMethod("run", int.class).invoke(null, n));
        }
    }

    @Test
    public void simpleEnumsKeepOrdinalsValuesIsolationAndUserMethods() throws Exception {
        final File original = compile("public class Fixture { " +
            "interface Named { String label(); } " +
            "enum Color implements Named { BLUE, RED, GREEN; public String label() { return name(); } } " +
            "enum Empty {} " +
            "public static String run() { Color[] copy = Color.values(); copy[0] = Color.GREEN; " +
            "return Color.values()[0].label() + Color.valueOf(\"RED\").ordinal() + " +
            "copy[0].name() + Empty.values().length; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("enum Color implements Named"));
        assertTrue(source, source.contains("BLUE,"));
        assertTrue(source, source.contains("GREEN;"));
        assertFalse(source, source.contains("$VALUES"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals(a.loadClass("Fixture").getMethod("run").invoke(null),
                         b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void rejectsModifiedEnumOrdinalRatherThanDiscardingTheInitializer() throws Exception {
        final File original = compile("public enum Fixture { FIRST, SECOND }");
        final java.nio.file.Path classFile = new File(original, "Fixture.class").toPath();
        final org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(Files.readAllBytes(classFile)).accept(node, 0);
        final org.objectweb.asm.tree.MethodNode initializer = node.methods.stream()
            .filter(m -> "<clinit>".equals(m.name)).findFirst().get();
        final org.objectweb.asm.tree.AbstractInsnNode ordinal = java.util.stream.StreamSupport
            .stream(initializer.instructions.spliterator(), false).filter(i -> i.getOpcode() == ICONST_0).findFirst().get();
        initializer.instructions.set(ordinal, new org.objectweb.asm.tree.InsnNode(ICONST_1));
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        Files.write(classFile, writer.toByteArray());
        try {
            decompile(original);
            fail("A noncanonical ordinal must not be discarded");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("unsupported enum"));
        }
    }

    @Test
    public void missingPermittedTypeIsNotSilentlyDropped() {
        final ClassWriter writer = new ClassWriter(0);
        writer.visit(V17, ACC_PUBLIC | ACC_INTERFACE | ACC_ABSTRACT, "Fixture", null, "java/lang/Object", null);
        writer.visitPermittedSubclass("Missing");
        writer.visitEnd();
        try {
            ModernDecompiler.decompile(writer.toByteArray());
            fail("Incomplete sealed hierarchies are not yet reconstructed");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("permitted subtype"));
        }
    }

    @Test
    public void delegatedConstructorsAndBlankStaticFinalsPreserveEvaluationOrder() throws Exception {
        final File original = compile("public class Fixture { " +
            "static int effects; static final Child t0; static { t0 = new Child(2); } " +
            "static String mark(String value) { effects = effects * 10 + 1; return value; } " +
            "static int markInt(int n) { effects = effects * 10 + 2; return n; } " +
            "static class Parent { int n; String value; Parent(String value, int n) { " +
            "this.value = value; this.n = n; effects = effects * 10 + 3; } } " +
            "static class Child extends Parent { Child(int n) { this(n, \"x\"); } " +
            "Child(int n, String value) { super(mark(value), markInt(n + 1)); effects = effects * 10 + 4; } } " +
            "static class Words { String[] words; Words(String... words) { this.words = words; } } " +
            "public static String run() { int before = effects; effects = 0; " +
            "Child child = new Child(6); Words words = new Words(\"a\", null, \"b\"); " +
            "return before + \":\" + effects + \":\" + t0.n + \":\" + child.n + child.value + java.util.Arrays.toString(words.words); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("this(n,"));
        assertTrue(source, source.contains("super("));
        assertTrue(source, source.contains("static final Child t0;"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals(a.loadClass("Fixture").getMethod("run").invoke(null),
                         b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void capturedMemberTypesRecoverEnclosingInstance() throws Exception {
        final File original = compile("public class Fixture { int n; class Member { int get() { return n; } } " +
            "public static int run() { Fixture f = new Fixture(); f.n = 42; return f.new Member().get(); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("Fixture.this"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals(42, a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals(42, b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void unsupportedBytecodeDoesNotFallBackOrEmitPartialClass() throws Exception {
        final File original = compile("public class Fixture { static int count; public static int run(int a) { try { return 100 / a; } finally { if (a > 0) return count++; } } }");
        final String path = new File(original, "Fixture.class").getPath();
        final PlainTextOutput output = new PlainTextOutput();
        try {
            Decompiler.decompile(path, output);
            fail("Expected the unsupported modern opcode to be reported");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("Modern engine:"));
            assertEquals("", output.toString());
        }
        Decompiler.decompile(path, output, DecompilerSettings.legacyDefaults());
        assertTrue(output.toString(), output.toString().contains("class Fixture"));
    }


    @Test
    public void typedCatchPreservesProtectedBoundariesAndPropagation() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int effects; " +
            "static int fail(int value) { effects++; if (value == 0) throw new ArithmeticException(\"zero\"); return value; } " +
            "public static int run(int mode) { " +
            "effects = 0; fail(mode == 0 ? 0 : 1); int result; " +
            "try { result = fail(mode == 1 || mode == 2 ? 0 : 9); } " +
            "catch (ArithmeticException e) { effects += 10; if (mode == 2) throw e; result = -1; } " +
            "fail(mode == 3 ? 0 : 1); return result; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("catch (ArithmeticException"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int mode = 0; mode < 5; mode++) {
                assertEquals("mode " + mode, outcome(left, mode), outcome(right, mode));
                assertEquals("effects for mode " + mode, left.getField("effects").get(null),
                             right.getField("effects").get(null));
            }
        }
    }

    private static Object outcome(final Class<?> type, final int mode) throws Exception {
        try {
            return type.getMethod("run", int.class).invoke(null, mode);
        }
        catch (final java.lang.reflect.InvocationTargetException e) {
            return e.getCause().getClass().getName() + ": " + e.getCause().getMessage();
        }
    }

    @Test
    public void loopsLocalsAndBranchesRoundTrip() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static long run(int n) { long total = 0; for (int i = 0; i < n; i++) { " +
            "if (i % 2 == 0) total += (long) i * i; else total -= i; } return total; } " +
            "public static int nested(int n) { int sum = 0; for (int i = 0; i < n; i++) { " +
            "for (int j = 0; j < i; j++) sum += j; } return sum; } " +
            "public static int choose(int a) { int x; if (a < 0) x = 5; else x = a * 2; return x + 1; } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("while ("));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            for (String method : new String[] {"run", "nested", "choose"}) {
                for (int n : new int[] {-10, 0, 1, 2, 9, 100}) {
                    assertEquals(method + " " + n, a.loadClass("Fixture").getMethod(method, int.class).invoke(null, n),
                        b.loadClass("Fixture").getMethod(method, int.class).invoke(null, n));
                }
            }
        }
    }

    @Test
    public void fieldsCallsAndConstructorsRoundTrip() throws Exception {
        final File original = compile("public class Fixture { private int count; private static int calls; " +
            "public Fixture(int n) { count = n; } " +
            "public int step(int n) { count += n; return count; } " +
            "public static int tick() { calls++; return calls; } " +
            "public static int order() { return tick() * 10 + tick(); } " +
            "public static int overloaded(int x) { return 1; } " +
            "public static int overloaded(long x) { return 2; } " +
            "public static int overload() { return overloaded(4L); } " +
            "public static int postincrement(int n) { return n++; } " +
            "public static int fieldPostincrement() { return calls++; } " +
            "public static String message() { return \"Hello\\nworld!\"; } " +
            "public static void main(String[] args) { System.out.println(message()); } }");
        final String source = decompile(original);
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            final Object l = left.getConstructor(int.class).newInstance(7);
            final Object r = right.getConstructor(int.class).newInstance(7);
            for (int n : new int[] {0, 1, -3, Integer.MAX_VALUE})
                assertEquals(left.getMethod("step", int.class).invoke(l, n), right.getMethod("step", int.class).invoke(r, n));
            for (String method : new String[] {"order", "order", "overload", "fieldPostincrement", "fieldPostincrement", "message"})
                assertEquals(left.getMethod(method).invoke(null), right.getMethod(method).invoke(null));
            assertEquals(left.getMethod("postincrement", int.class).invoke(null, Integer.MAX_VALUE),
                         right.getMethod("postincrement", int.class).invoke(null, Integer.MAX_VALUE));
            assertEquals(captureMain(left), captureMain(right));
        }
    }

    @Test
    public void stackJoinsPreserveEvaluationOrderAndCategoryTwoValues() throws Exception {
        final File original = compile("public class Fixture { private static int calls; " +
            "public static int tick() { return ++calls; } " +
            "public static int joined(boolean b) { return tick() * 100 + (b ? tick() * 10 : tick() + 4); } " +
            "public static long wide(boolean b, long n) { return n + (b ? 200L : -300L); } " +
            "public static String reference(boolean b) { return b ? \"hello\" : null; } " +
            "public static boolean check(Object a, Object b) { return a == b || a == null; } " +
            "public static boolean less(double a, double b) { return a < b; } " +
            "public static boolean greater(double a, double b) { return a > b; } " +
            "public static boolean longLess(long a, long b) { return a < b; } }");
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (boolean flag : new boolean[] {true, false, false, true}) {
                assertEquals(left.getMethod("joined", boolean.class).invoke(null, flag),
                             right.getMethod("joined", boolean.class).invoke(null, flag));
                assertEquals(left.getMethod("wide", boolean.class, long.class).invoke(null, flag, Long.MAX_VALUE),
                             right.getMethod("wide", boolean.class, long.class).invoke(null, flag, Long.MAX_VALUE));
                assertEquals(left.getMethod("reference", boolean.class).invoke(null, flag),
                             right.getMethod("reference", boolean.class).invoke(null, flag));
            }
            for (double x : new double[] {Double.NaN, -0.0, 0.0, Double.NEGATIVE_INFINITY, 1.0})
                for (String method : new String[] {"less", "greater"})
                    assertEquals(left.getMethod(method, double.class, double.class).invoke(null, x, 0.0),
                                 right.getMethod(method, double.class, double.class).invoke(null, x, 0.0));
            assertEquals(left.getMethod("longLess", long.class, long.class).invoke(null, Long.MIN_VALUE, Long.MAX_VALUE),
                         right.getMethod("longLess", long.class, long.class).invoke(null, Long.MIN_VALUE, Long.MAX_VALUE));
            final Object same = new Object();
            for (Object x : new Object[] { null, same, new Object() })
                assertEquals(left.getMethod("check", Object.class, Object.class).invoke(null, x, same),
                             right.getMethod("check", Object.class, Object.class).invoke(null, x, same));
        }
    }

    @Test
    public void arraysAndStackPermutationsRoundTrip() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int arrays(int n) { int[] a = {1, 3, 5}; int old = a[1]++; a[2] += n; " +
            "return old + a.length + a[1] + a[2]; } " +
            "public static long wide(long n) { long[] a = {n}; return a[0]++ + a[0]; } " +
            "public static int multi(int n) { int[][] a = new int[n][2]; a[0][1] = 17; return a[0][1] + a.length; } " +
            "public static int narrow(byte n) { byte[] a = {n}; return ++a[0]; } " +
            "public static boolean bits(boolean b) { boolean[] a = {b, !b}; return a[0] ^ a[1]; } " +
            "public static Object cast(Object o) { return o instanceof String ? (String) o : null; } " +
            "public static void covariance(Object[] a, Object x) { a[0] = x; } }");
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int n : new int[] {1, 7, 127}) {
                assertEquals(left.getMethod("arrays", int.class).invoke(null, n), right.getMethod("arrays", int.class).invoke(null, n));
                assertEquals(left.getMethod("multi", int.class).invoke(null, n), right.getMethod("multi", int.class).invoke(null, n));
                assertEquals(left.getMethod("narrow", byte.class).invoke(null, (byte) n),
                             right.getMethod("narrow", byte.class).invoke(null, (byte) n));
            }
            assertEquals(left.getMethod("wide", long.class).invoke(null, Long.MAX_VALUE),
                         right.getMethod("wide", long.class).invoke(null, Long.MAX_VALUE));
            for (boolean flag : new boolean[] {false, true})
                assertEquals(left.getMethod("bits", boolean.class).invoke(null, flag),
                             right.getMethod("bits", boolean.class).invoke(null, flag));
            for (Object o : new Object[] {null, "test", 42})
                assertEquals(left.getMethod("cast", Object.class).invoke(null, o), right.getMethod("cast", Object.class).invoke(null, o));
            for (Class<?> type : new Class<?>[] {left, right}) {
                try {
                    type.getMethod("covariance", Object[].class, Object.class).invoke(null, new String[1], 42);
                    fail("Expected ArrayStoreException");
                }
                catch (java.lang.reflect.InvocationTargetException e) {
                    assertTrue(e.getCause().toString(), e.getCause() instanceof ArrayStoreException);
                }
            }
        }
    }

    @Test
    public void allocationConcatenationAndSwitchesRoundTrip() throws Exception {
        final File original = compile("public class Fixture { private static int calls; private int n; " +
            "public Fixture(int n) { this.n = n; } " +
            "public static int tick() { return ++calls; } " +
            "public String toString() { return \"n=\" + n + \":\" + tick(); } " +
            "public static String make() { return new Fixture(tick()) + \"/\" + tick() + \"/\" + String.valueOf((Object)null); } " +
            "public static int dense(int n) { int r = 0; switch(n) { " +
            "case 0: r += 1; case 1: r += 2; break; case 2: case 3: r += 4; break; " +
            "default: r += 8; case 5: r += 16; } return r; } " +
            "public static int sparse(int n) { switch(n) { case -1000000: return 1; " +
            "case 0: return 2; case 1000000: return 3; } return 4; } " +
            "public static int character(char c) { switch(c) { case 'a': return 1; default: return 2; } } " +
            "public static int selector() { switch(tick()) { case 1: return 10; default: return 20; } } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("switch ("));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int n : new int[] {-1000000, -1, 0, 1, 2, 3, 4, 5, 6, 1000000})
                for (String method : new String[] {"dense", "sparse"})
                    assertEquals(method + " " + n, left.getMethod(method, int.class).invoke(null, n),
                                 right.getMethod(method, int.class).invoke(null, n));
            for (char c : new char[] {'a', 'b', 0})
                assertEquals(left.getMethod("character", char.class).invoke(null, c),
                             right.getMethod("character", char.class).invoke(null, c));
            for (String method : new String[] {"selector", "make", "make", "selector"})
                assertEquals(left.getMethod(method).invoke(null), right.getMethod(method).invoke(null));
        }
    }

    @Test
    public void loopExitsAndSwitchContinuePreserveEffects() throws Exception {
        final File original = compile("public class Fixture { " +
            "public static int run(int[] values) { int sum = 0; outer: for (int n : values) { " +
            "switch(n) { case 0: continue; case 1: break; case 2: break outer; default: sum += n; } " +
            "sum += 100; } return sum; } " +
            "public static int early(int n) { int sum = 0; for(int i=0;i<n;i++) { " +
            "if(i==7) break; if(i==5) return -sum; if(i%2==0) continue; sum += i; } return sum; } }");
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (int[] values : new int[][] {{}, {0}, {2}, {0, 1, 5, 0, 1, 2, 9}, {7, 8}, {1, 1, 1}})
                assertEquals(left.getMethod("run", int[].class).invoke(null, (Object) values),
                             right.getMethod("run", int[].class).invoke(null, (Object) values));
            for (int n : new int[] {-1, 0, 1, 3, 5, 6, 8, 100})
                assertEquals(left.getMethod("early", int.class).invoke(null, n),
                             right.getMethod("early", int.class).invoke(null, n));
        }
    }

    @Test
    public void verifierCategoriesAllowSlotReuseAndAllocationPermutations() throws Exception {
        // Deliberately reuse a boolean parameter slot as an int, and then as
        // unrelated array types. Also exercise the ECJ NEW/DUP_X1/SWAP pattern.
        final ClassWriter writer = new ClassWriter(
            ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC,
                     "Fixture", null, "java/lang/Object", null);
        final MethodVisitor ctor = writer.visitMethod(
            ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        final MethodVisitor method = writer.visitMethod(
            ACC_PUBLIC | ACC_STATIC,
            "reuse", "(Z)I", null, null);
        method.visitCode();
        method.visitIntInsn(SIPUSH, 260);
        method.visitVarInsn(ISTORE, 0);
        method.visitVarInsn(ILOAD, 0);
        method.visitVarInsn(ISTORE, 1);
        method.visitInsn(ICONST_2);
        method.visitIntInsn(NEWARRAY, T_INT);
        method.visitVarInsn(ASTORE, 0);
        method.visitVarInsn(ALOAD, 0);
        method.visitInsn(ARRAYLENGTH);
        method.visitVarInsn(ILOAD, 1);
        method.visitInsn(IADD);
        method.visitVarInsn(ISTORE, 1);
        method.visitInsn(ICONST_3);
        method.visitIntInsn(NEWARRAY, T_CHAR);
        method.visitVarInsn(ASTORE, 0);
        method.visitVarInsn(ALOAD, 0);
        method.visitInsn(ARRAYLENGTH);
        method.visitVarInsn(ILOAD, 1);
        method.visitInsn(IADD);
        method.visitInsn(IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        final MethodVisitor permutation = writer.visitMethod(
            ACC_PUBLIC | ACC_STATIC,
            "permutation", "(Ljava/lang/String;)Ljava/lang/String;", null, null);
        permutation.visitCode();
        permutation.visitVarInsn(ALOAD, 0);
        permutation.visitTypeInsn(NEW, "java/lang/StringBuilder");
        permutation.visitInsn(DUP_X1);
        permutation.visitInsn(SWAP);
        permutation.visitMethodInsn(INVOKESPECIAL, "java/lang/StringBuilder",
                                    "<init>", "(Ljava/lang/String;)V", false);
        permutation.visitMethodInsn(INVOKEVIRTUAL, "java/lang/StringBuilder",
                                    "toString", "()Ljava/lang/String;", false);
        permutation.visitInsn(ARETURN);
        permutation.visitMaxs(0, 0);
        permutation.visitEnd();
        writer.visitEnd();

        final File original = folder.newFolder();
        Files.write(new File(original, "Fixture.class").toPath(), writer.toByteArray());
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            assertEquals(265, left.getMethod("reuse", boolean.class).invoke(null, false));
            assertEquals(left.getMethod("reuse", boolean.class).invoke(null, true),
                         right.getMethod("reuse", boolean.class).invoke(null, true));
            assertEquals(left.getMethod("permutation", String.class).invoke(null, "test"),
                         right.getMethod("permutation", String.class).invoke(null, "test"));
        }
    }

    private static String captureMain(final Class<?> type) throws Exception {
        final java.io.PrintStream old = System.out;
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.PrintStream capture = new java.io.PrintStream(bytes, true, "UTF-8")) {
            System.setOut(capture);
            type.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
        }
        finally { System.setOut(old); }
        return bytes.toString("UTF-8");
    }

    /** javac 23 and later select among repeated exact primitive labels. */
    @Test
    public void primitiveTypeSwitchKeepsTheRestartIndex() throws Exception {
        final ClassWriter type = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        type.visit(V21, ACC_PUBLIC | ACC_SUPER, "Fixture", null, "java/lang/Object", null);
        final MethodVisitor constructor = type.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        final ConstantDynamic label = new ConstantDynamic("I", "Ljava/lang/Class;", new Handle(H_INVOKESTATIC,
            "java/lang/invoke/ConstantBootstraps", "primitiveClass",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Class;", false));
        final MethodVisitor method = type.visitMethod(ACC_PUBLIC | ACC_STATIC, "run", "(II)I", null, null);
        method.visitCode();
        method.visitVarInsn(ILOAD, 0);
        method.visitVarInsn(ILOAD, 1);
        method.visitInvokeDynamicInsn("typeSwitch", "(II)I", new Handle(H_INVOKESTATIC,
            "java/lang/runtime/SwitchBootstraps", "typeSwitch", "(Ljava/lang/invoke/MethodHandles$Lookup;" +
            "Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;", false),
            label, label);
        method.visitInsn(IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        type.visitEnd();

        final String source = ModernDecompiler.decompile(type.toByteArray(), name -> null).source;
        try (URLClassLoader rebuilt = loader(compile(source))) {
            final java.lang.reflect.Method run = rebuilt.loadClass("Fixture").getMethod("run", int.class, int.class);
            for (int restart = 0; restart <= 2; restart++) assertEquals(source, restart, run.invoke(null, 7, restart));
            try {
                run.invoke(null, 7, 3);
                fail("A restart index past the labels must still be rejected");
            }
            catch (java.lang.reflect.InvocationTargetException expected) {
                assertTrue(expected.getCause() instanceof IndexOutOfBoundsException);
            }
        }
    }

    private String decompile(final File original) {
        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(new File(original, "Fixture.class").getPath(), output);
        return output.toString();
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[] { dir.toURI().toURL() }, null);
    }
}
