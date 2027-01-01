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
        assertTrue(source, source.contains("new java.lang.Runnable() {"));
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
        assertTrue(source, source.contains("new java.lang.Object() {"));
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
        assertTrue(source, source.contains("final java.lang.String text;"));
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
