/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;

import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class CapturedLocalTypeTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String FIXTURE =
        "public class Fixture { private int count; " +
        "class Member { int next() { return ++Fixture.this.count; } } " +
        "static String local(String prefix, long count) { " +
        "class Local { String get(int prefix) { return count + \":\" + prefix; } " +
        "String text() { return prefix; } } " +
        "Local x = new Local(); return x.text()+x.get(2)+new Local().text(); } " +
        "static Runnable anon(String value) { return new Runnable() { " +
        "public void run() { Fixture.result=value; } }; } " +
        "static String result; public static String run() { Fixture f=new Fixture(); " +
        "Member m=f.new Member(); anon(\"captured\").run(); return m.next()+local(\"p\",5L)+result; } }";

    @Test
    public void preservesParameterCapturesAndAnonymousInterfaceBody() throws Exception {
        final File original = compile(FIXTURE);
        final String source = decompile(original);
        assertTrue(source, source.contains("class Local"));
        assertTrue(source, source.contains("new Runnable() {"));
        assertTrue(source, source.contains("procyonCapturedParameter"));
        assertFalse(source, source.contains("val$"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("1p5:2pcaptured", a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals("1p5:2pcaptured", b.loadClass("Fixture").getMethod("run").invoke(null));
            assertNotNull(b.loadClass("Fixture$1Local"));
            assertNotNull(b.loadClass("Fixture$1"));
        }
    }

    @Test
    public void preservesAnonymousObjectWithoutCapture() throws Exception {
        final File original = compile("public class Fixture { public static Object run() { " +
            "return new Object() { public String toString() { return \"anonymous\"; } }; } }");
        final File rebuilt = compile(decompile(original));
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("anonymous", a.loadClass("Fixture").getMethod("run").invoke(null).toString());
            assertEquals("anonymous", b.loadClass("Fixture").getMethod("run").invoke(null).toString());
        }
    }

    @Test
    public void acceptsNativeJavac8StaticAnonymousMetadata() throws Exception {
        final File original = compile("public class Fixture { static Object run(String text) { " +
            "return new Object() { public String toString() { return text; } }; } }");
        // Native javac 8 and modern javac targeting 8 differ in the
        // InnerClasses access flags, not in the lexical enclosing method.
        for (final String name : new String[]{"Fixture", "Fixture$1"}) {
            final ClassNode node = read(original, name);
            for (final InnerClassNode entry : node.innerClasses)
                if ("Fixture$1".equals(entry.name)) entry.access |= ACC_STATIC;
            write(original, node);
        }
        final String source = decompile(original);
        assertTrue(source, source.contains("new Object() {"));
        compile(source);
    }

    @Test
    public void preservesInstanceCapturesAndConstructorInitializers() throws Exception {
        final String fixture = "public class Fixture { private int base; static String result; " +
            "public Fixture(int x) { base=x; } " +
            "public String local(String prefix,int start) { class Counter { " +
            "final int count=start+base; String value(){ return prefix+count+base; } } " +
            "return new Counter().value(); } " +
            "public Runnable anonymous(String value) { return new Runnable() { " +
            "final String text=value+base; public void run(){ Fixture.result=text+base; } }; } " +
            "public static String run(){ Fixture f=new Fixture(3); f.anonymous(\"a\").run(); " +
            "return f.local(\"p\",7)+result; } }";
        final File original = compile(fixture);
        final String source = decompile(original);
        assertTrue(source, source.contains("Fixture.this"));
        assertTrue(source, source.contains("final int count;"));
        assertTrue(source, source.contains("final String text;"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("p103a33", a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals("p103a33", b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void rejectsWrongEnclosingReceiver() throws Exception {
        final File original = compile("public class Fixture { int x; " +
            "Object make(Fixture other) { return new Object() { public String toString() { return \"x\"+x; } }; } }");
        final ClassNode root = read(original, "Fixture");
        final MethodNode method = root.methods.stream().filter(m -> "make".equals(m.name)).findFirst().get();
        for (final AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == 0) {
                ((VarInsnNode) instruction).var = 1;
                break;
            }
        }
        write(original, root);
        reject(original, "invalid enclosing receiver");
    }

    @Test
    public void rejectsMutableHiddenConstructorSlot() throws Exception {
        final File original = compile("public class Fixture { int x; " +
            "Object make(int n) { return new Object() { public String toString() { return \"x\"+x+n; } }; } }");
        final ClassNode child = read(original, "Fixture$1");
        final MethodNode constructor = child.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().get();
        for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction.getOpcode() == RETURN) {
                constructor.instructions.insertBefore(instruction, new IincInsnNode(2, 1));
                break;
            }
        }
        write(original, child);
        reject(original, "mutable hidden constructor argument");
    }

    @Test
    public void avoidsCaptureNamesHiddenByInheritedInterfaceFields() throws Exception {
        final File original = compile("public class Fixture { interface Parent { " +
            "String procyonCapturedParameter0=\"wrong\"; } interface Named extends Parent { String value(); } " +
            "static Named make(String text) { return new Named() { public String value() { return text; } }; } " +
            "public static String run() { return make(\"right\").value(); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("procyonCapturedParameter0$"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("right", a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals("right", b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void rejectsComputedOrMutableCaptureInsteadOfDiscardingItsEvaluation() throws Exception {
        final File original = compile("public class Fixture { static String run(String text) { " +
            "class Local { String get() { return text; } } return new Local().get(); } }");
        final ClassNode root = read(original, "Fixture");
        final MethodNode method = root.methods.stream().filter(m -> "run".equals(m.name)).findFirst().get();
        for (final AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == 0) {
                method.instructions.set(instruction, new LdcInsnNode("different"));
                break;
            }
        }
        write(original, root);
        reject(original, "non-parameter capture");

        final File mutable = compile("public class Fixture { static String run(String text) { " +
            "class Local { String get() { return text; } } return new Local().get(); } }");
        final ClassNode changed = read(mutable, "Fixture");
        final MethodNode run = changed.methods.stream().filter(m -> "run".equals(m.name)).findFirst().get();
        final InsnList assignment = new InsnList();
        assignment.add(new LdcInsnNode("changed"));
        assignment.add(new VarInsnNode(ASTORE, 0));
        run.instructions.insert(assignment);
        write(mutable, changed);
        reject(mutable, "mutable or incompatible capture");
    }

    @Test
    public void rejectsUnverifiedCaptureFieldInitialization() throws Exception {
        final File original = compile("public class Fixture { static Object run(String text) { " +
            "return new Object() { public String toString() { return text; } }; } }");
        final ClassNode child = read(original, "Fixture$1");
        final MethodNode constructor = child.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().get();
        for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == 1) {
                constructor.instructions.set(instruction, new InsnNode(ACONST_NULL));
                break;
            }
        }
        write(original, child);
        reject(original, "capture store");
    }

    private static final String GENERIC =
        "import java.util.*; public class Fixture { " +
        "static Iterable<Integer> countdown(final int from) { return new Iterable<Integer>() { " +
        "public Iterator<Integer> iterator() { return new Iterator<Integer>() { int next = from; " +
        "public boolean hasNext() { return next > 0; } public Integer next() { return next--; } " +
        "public void remove() { throw new UnsupportedOperationException(); } }; } }; } " +
        "public static String run() { String out = \"\"; for (int n : countdown(3)) { out += n; } " +
        "Comparator<String> reversed = new Comparator<String>() { " +
        "public int compare(String a, String b) { return b.compareTo(a); } }; " +
        "return out + \",\" + reversed.compare(\"a\", \"b\"); } }";

    @Test
    public void preservesNestedGenericAnonymousClassesAndTheirBridges() throws Exception {
        final File original = compile(GENERIC);
        final String source = decompile(original);
        assertTrue(source, source.contains("new Iterable<Integer>() {"));
        assertTrue(source, source.contains("new Iterator<Integer>() {"));
        assertTrue(source, source.contains("new Comparator<String>() {"));
        assertFalse(source, source.contains("val$"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("321,1", a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals("321,1", b.loadClass("Fixture").getMethod("run").invoke(null));
            for (final String name : new String[]{"Fixture$1", "Fixture$1$1", "Fixture$2"}) {
                assertEquals(a.loadClass(name).getDeclaredMethods().length,
                             b.loadClass(name).getDeclaredMethods().length);
            }
        }
    }

    @Test
    public void rejectsBridgeWhichDoesMoreThanForward() throws Exception {
        final File original = compile(GENERIC);
        final ClassNode child = read(original, "Fixture$2");
        final MethodNode bridge = child.methods.stream()
            .filter(m -> (m.access & ACC_BRIDGE) != 0).findFirst().get();
        bridge.instructions.insert(new InsnNode(NOP));
        bridge.instructions.insert(new InsnNode(POP));
        bridge.instructions.insert(new InsnNode(ACONST_NULL));
        write(original, child);
        reject(original, "method declaration");
    }

    @Test
    public void rejectsAnonymousClassesAllocatedOutOfNumberOrder() throws Exception {
        final File original = compile("public class Fixture { " +
            "static Object first() { return new Object() { }; } " +
            "static Object second() { return new Object() { }; } }");
        final ClassNode root = read(original, "Fixture");
        java.util.Collections.swap(root.methods,
            root.methods.indexOf(root.methods.stream().filter(m -> "first".equals(m.name)).findFirst().get()),
            root.methods.indexOf(root.methods.stream().filter(m -> "second".equals(m.name)).findFirst().get()));
        write(original, root);
        reject(original, "anonymous type numbering");
    }

    @Test
    public void dropsTheEnclosingNullCheckOfJavac25Constructors() throws Exception {
        final File original = compile("public class Fixture { int value = 5; " +
            "class Reading { int get() { return Fixture.this.value; } } class Unused { int own = 2; } " +
            "int anonymous() { return new Object() { int one = 1; }.one; } " +
            "public static String run() { Fixture f = new Fixture(); " +
            "return \"\" + f.new Reading().get() + f.new Unused().own + f.anonymous(); } }");
        // Give javac 8 style classes the constructor check and version of javac 25.
        for (final String name : new String[]{"Fixture$Reading", "Fixture$Unused", "Fixture$1"}) {
            final ClassNode node = read(original, name);
            node.version = 69;
            final MethodNode constructor = node.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().get();
            final InsnList check = new InsnList();
            check.add(new MethodInsnNode(INVOKESTATIC, "java/util/Objects", "requireNonNull",
                "(Ljava/lang/Object;)Ljava/lang/Object;", false));
            check.add(new InsnNode(POP));
            AbstractInsnNode load = null;
            for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
                if (instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == 1) {
                    load = instruction;
                    break;
                }
            }
            if (load != null && load.getNext().getOpcode() == PUTFIELD) {
                check.insert(new InsnNode(DUP));
                constructor.instructions.insert(load, check);
            }
            else {
                check.insert(new InsnNode(DUP));
                check.insert(new VarInsnNode(ALOAD, 1));
                check.add(new InsnNode(POP));
                constructor.instructions.insert(check);
            }
            write(original, node);
        }
        final String source = decompile(original);
        assertFalse(source, source.contains("requireNonNull"));
        try (URLClassLoader b = loader(compile(source))) {
            assertEquals("521", b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    private static ClassNode read(final File dir, final String name) throws Exception {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(dir, name)).accept(node, 0);
        return node;
    }

    private static void write(final File dir, final ClassNode node) throws Exception {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        Files.write(new File(dir, node.name + ".class").toPath(), writer.toByteArray());
    }

    private static void reject(final File dir, final String message) throws Exception {
        try {
            decompile(dir);
            fail("Accepted unsupported capture bytecode");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(message));
        }
    }

    @Test
    public void preservesDelegatingLocalConstructorsAndCapturedLocalVariable() throws Exception {
        assertRoundTrip("public class Fixture { private int secret = 5; private static int shared = 1; " +
            "class Member { private int own = 2; class Deeper { int reach() { secret++; shared += 2; " +
            "return secret + shared + own++; } } } " +
            "String locals(final int offset) { class Counter { int count = offset; Counter() { } " +
            "Counter(int start) { this(); count += start; } int next() { return count++ + secret; } } " +
            "return new Counter(3).next() + \",\" + new Counter().next(); } " +
            "public static String run() { final Fixture outer = new Fixture(); " +
            "Member member = outer.new Member(); int reached = member.new Deeper().reach(); " +
            "int hidden = new Object() { int value = outer.secret + 1; }.value; " +
            "return reached - 1 + \",\" + outer.locals(hidden - 5) + hidden; } }", null);
    }

    @Test
    public void preservesGenericAndTypeAnnotatedDeclarations() throws Exception {
        final String source = assertRoundTrip("import java.lang.annotation.*; import java.util.*; " +
            "public class Fixture { @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE_USE) " +
            "@interface Mark { String value() default \"d\"; } " +
            "static class Box<T extends @Mark(\"bound\") Number> { " +
            "Map<String, ? extends @Mark(\"wildcard\") Object> map; @Mark String @Mark(\"second\") [] names; " +
            "T first(List<? super T> into) { return null; } } " +
            "public static String run() throws Exception { Class<?> box = Box.class; " +
            "return box.getTypeParameters()[0].getAnnotatedBounds()[0].getAnnotations().length + \":\" + " +
            "box.getDeclaredField(\"map\").getAnnotatedType().getType() + " +
            "box.getDeclaredField(\"names\").getAnnotatedType().getAnnotations().length + " +
            "box.getDeclaredMethod(\"first\", List.class).getGenericReturnType(); } }", null);
        assertTrue(source, source.contains("? extends java.lang.@Fixture.Mark(value = \"wildcard\") Object"));
    }

    @Test
    public void keepsAnnotatedObjectBoundWrittenAsUnbounded() throws Exception {
        final File original = compile("import java.lang.annotation.*; import java.util.*; " +
            "public class Fixture { @Target(ElementType.TYPE_USE) @interface Mark { } " +
            "List<? extends @Mark Object> values; }");
        final ClassNode node = read(original, "Fixture");
        // The signature shape of recent ECJ releases.
        node.fields.get(0).signature = "Ljava/util/List<*>;";
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        Files.write(new File(original, "Fixture.class").toPath(), writer.toByteArray());
        final String source = decompile(original);
        assertTrue(source, source.contains("? extends java.lang.@Fixture.Mark Object"));
        compile(source);
    }

    @Test
    public void restoresResourcesCatchParametersAndLambdaBodies() throws Exception {
        final File original = compileWithNames("public class Fixture { " +
            "static int first(String text) throws java.io.IOException { " +
            "try (java.io.StringReader reader = new java.io.StringReader(text)) { return reader.read(); } } " +
            "static String apply(String text, int times) { " +
            "java.util.function.Supplier<String> supplier = () -> text + \"!\"; " +
            "java.util.function.Function<String, String> twice = value -> value + value; " +
            "times++; final int count = times; " +
            "java.util.function.Supplier<String> counted = () -> text + count; " +
            "return twice.apply(supplier.get()) + counted.get(); } " +
            "public static String run() { try { return first(\"a\") + apply(\"b\", 1); } " +
            "catch (java.io.IOException problem) { return problem.getMessage(); } } }");
        final String source = decompile(original);
        // The JDK 8 compiler's resource shape is rewritten before it is read,
        // and the debug tables no longer match the rewritten instructions.
        if (!"1.8".equals(System.getProperty("java.specification.version"))) {
            assertTrue(source, source.contains("try (StringReader reader = new StringReader(text)) {"));
            assertTrue(source, source.contains("return reader.read();"));
        }
        assertTrue(source, source.contains("catch (IOException problem)"));
        assertTrue(source, source.contains("() -> text + \"!\";"));
        assertTrue(source, source.contains("value -> ((String) value) + ((String) value);"));
        assertFalse(source, source.contains("procyonLambdaBody"));
        final File rebuilt = compile(source);
        try (URLClassLoader loader = loader(rebuilt)) {
            assertEquals("97b!b!b2", loader.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void typesLocalsGenericallyOnlyWhereEveryUseProvesIt() throws Exception {
        final File original = compileWithNames("import java.util.function.*; public class Fixture { " +
            "static String pick(Object o) { return \"object\"; } static String pick(String s) { return \"string\"; } " +
            "static Object keep(Function<String, String> f) { return f; } " +
            "static String proven(String text) { Function<String, String> upper = String::toUpperCase; " +
            "return upper.apply(text); } " +
            "static String escapes() { Function<String, String> escaping = String::trim; " +
            "return \"\" + (keep(escaping) != null); } " +
            "static String widened() { Supplier<String> word = () -> \"w\"; Object o = word.get(); return pick(o); } " +
            "public static String run() { return proven(\"a\") + escapes() + widened(); } }");
        final String source = decompile(original);
        assertTrue(source, source.contains("Function<String, String> upper = String::toUpperCase;"));
        assertTrue(source, source.contains("return upper.apply(text);"));
        assertTrue(source, source.contains("Function escaping = "));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals(a.loadClass("Fixture").getMethod("run").invoke(null),
                b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    private File compileWithNames(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-source", "8", "-target", "8", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    @Test
    public void usesSourceNamesAndImportsOnlyWhereUnambiguous() throws Exception {
        final String fixture = "public class Fixture { " +
            "static String join(String left, java.util.List<String> values) { return left + values.size(); } " +
            "static String obscured(String java) { return java; } " +
            "static String both(java.util.Date first, java.sql.Date second) { return \"\" + (first == second); } " +
            "public static String run() { return join(\"a\", new java.util.ArrayList<String>()) + " +
            "obscured(\"c\"); } }";
        final File original = folder.newFolder();
        final File file = new File(original, "Fixture.java");
        Files.write(file.toPath(), fixture.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-g", "-source", "8", "-target", "8", "-d", original.getPath(), file.getPath()));
        final String source = decompile(original);
        assertTrue(source, source.contains("import java.util.List;"));
        assertTrue(source, source.contains("join(String left, List<String> values)"));
        // A parameter named like a package would obscure qualified names.
        assertTrue(source, source.contains("obscured(String p0)"));
        assertTrue(source, source.contains("both(java.util.Date first, java.sql.Date second)"));
        final File rebuilt = compile(source);
        try (URLClassLoader loader = loader(rebuilt)) {
            assertEquals("a0c", loader.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    /** Both the original and the rebuilt class must produce the same result. */
    private String assertRoundTrip(final String fixture, final String expected) throws Exception {
        final File original = compile(fixture);
        final String source = decompile(original);
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Object result = a.loadClass("Fixture").getMethod("run").invoke(null);
            if (expected != null) assertEquals(expected, result);
            assertEquals(source, result, b.loadClass("Fixture").getMethod("run").invoke(null));
        }
        return source;
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-source", "8", "-target", "8", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static byte[] bytes(final File dir, final String name) throws java.io.IOException {
        final File file = new File(dir, name + ".class");
        return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
    }

    private static String decompile(final File dir) throws Exception {
        return ModernDecompiler.decompile(bytes(dir, "Fixture"), name -> bytes(dir, name)).source;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
