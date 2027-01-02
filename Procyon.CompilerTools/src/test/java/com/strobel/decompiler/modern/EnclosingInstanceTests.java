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
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.objectweb.asm.Opcodes.*;

public class EnclosingInstanceTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final String FIXTURE =
        "public class Fixture { int value; public static int effects; " +
        "public Fixture(int value) { this.value=value; } " +
        "class Member { int n; Member(int n) { this.n=n; } " +
        "int reach() { return Fixture.this.value+n; } " +
        "class Deeper { int reach() { return Member.this.reach()+Fixture.this.value; } } " +
        "Deeper deeper() { return new Deeper(); } } " +
        "static int argument() { effects++; return 4; } " +
        "public static int run(Fixture outer) { Member member=outer.new Member(argument()); " +
        "return member.new Deeper().reach(); } " +
        "public int own() { return new Member(3).deeper().reach(); } }";

    @Test
    public void preservesQualifiedAndImplicitEnclosingInstances() throws Exception {
        roundTrip(compile(FIXTURE));
    }

    private static final String DELEGATION =
        "public class Fixture { int base=4; static int effects; " +
        "static int mark(int n) { effects++; return n+2; } " +
        "class Member { final int sum; Member(){ this(mark(1)); effects+=10; } " +
        "Member(int n){ this(n,5); } Member(int n,int m){ sum=n+m+base; } } " +
        "public static String run(){ Fixture f=new Fixture(); " +
        "return f.new Member().sum+\":\"+f.new Member(7).sum+\":\"+effects; } }";

    @Test
    public void preservesMemberConstructorDelegationAndFinalInitialization() throws Exception {
        final File original = compile(DELEGATION);
        final String source = decompile(original);
        assertTrue(source, source.contains("this(Fixture.mark(1));"));
        assertTrue(source, source.contains("this(p1, 5);"));
        assertTrue(source, source.contains("final int sum;"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            assertEquals("12:16:11", a.loadClass("Fixture").getMethod("run").invoke(null));
            assertEquals("12:16:11", b.loadClass("Fixture").getMethod("run").invoke(null));
        }
    }

    @Test
    public void rejectsDelegationThatChangesTheHiddenEnclosingReceiver() throws Exception {
        final File original = compile(DELEGATION);
        final ClassNode member = read(original, "Fixture$Member");
        final MethodNode constructor = member.methods.stream().filter(m -> "<init>".equals(m.name) &&
            "(LFixture;)V".equals(m.desc)).findFirst().get();
        for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction.getOpcode() == ALOAD && ((VarInsnNode) instruction).var == 1) {
                constructor.instructions.set(instruction, new InsnNode(ACONST_NULL));
                break;
            }
        }
        write(original, member);
        reject(original, "enclosing instance constructor prefix");
    }

    @Test
    public void rejectsMutatingTheHiddenReceiverAfterInitialization() throws Exception {
        final File original = compile(DELEGATION);
        final ClassNode member = read(original, "Fixture$Member");
        final MethodNode constructor = member.methods.stream().filter(m -> "<init>".equals(m.name) &&
            "(LFixture;II)V".equals(m.desc)).findFirst().get();
        for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction.getOpcode() == RETURN) {
                final InsnList assignment = new InsnList();
                assignment.add(new InsnNode(ACONST_NULL));
                assignment.add(new VarInsnNode(ASTORE, 1));
                constructor.instructions.insertBefore(instruction, assignment);
                break;
            }
        }
        write(original, member);
        reject(original, "mutable enclosing parameter");
    }

    @Test
    public void rejectsMemberConstructorDelegationCycle() throws Exception {
        final File original = compile(DELEGATION);
        final ClassNode member = read(original, "Fixture$Member");
        final MethodNode constructor = member.methods.stream().filter(m -> "<init>".equals(m.name) &&
            "(LFixture;I)V".equals(m.desc)).findFirst().get();
        constructor.instructions.clear();
        constructor.instructions.add(new VarInsnNode(ALOAD, 0));
        constructor.instructions.add(new VarInsnNode(ALOAD, 1));
        constructor.instructions.add(new MethodInsnNode(INVOKESPECIAL, member.name, "<init>", "(LFixture;)V", false));
        constructor.instructions.add(new InsnNode(RETURN));
        constructor.localVariables = null;
        write(original, member);
        reject(original, "invalid constructor delegation");
    }

    @Test
    public void preservesEcjStyleNullCheckAndEnclosingAccessor() throws Exception {
        final File original = compile(FIXTURE);
        final ClassNode root = read(original, "Fixture");
        for (final MethodNode method : root.methods) {
            for (final AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    final MethodInsnNode call = (MethodInsnNode) instruction;
                    if ("java/util/Objects".equals(call.owner) && "requireNonNull".equals(call.name))
                        method.instructions.set(call, new MethodInsnNode(INVOKEVIRTUAL, "java/lang/Object",
                            "getClass", "()Ljava/lang/Class;", false));
                }
            }
        }
        write(original, root);
        final ClassNode member = read(original, "Fixture$Member");
        final MethodNode accessor = new MethodNode(ACC_STATIC | ACC_SYNTHETIC, "access$999",
            "(LFixture$Member;)LFixture;", null, null);
        final FieldNode outer = member.fields.stream().filter(f -> (f.access & ACC_SYNTHETIC) != 0).findFirst().get();
        accessor.instructions.add(new VarInsnNode(ALOAD, 0));
        accessor.instructions.add(new FieldInsnNode(GETFIELD, member.name, outer.name, outer.desc));
        accessor.instructions.add(new InsnNode(ARETURN));
        member.methods.add(accessor);
        write(original, member);
        final ClassNode deeper = read(original, "Fixture$Member$Deeper");
        boolean replaced = false;
        for (final MethodNode method : deeper.methods) {
            for (final AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof FieldInsnNode && instruction.getOpcode() == GETFIELD &&
                    member.name.equals(((FieldInsnNode) instruction).owner) &&
                    outer.name.equals(((FieldInsnNode) instruction).name)) {
                    method.instructions.set(instruction, new MethodInsnNode(INVOKESTATIC, member.name,
                        accessor.name, accessor.desc, false));
                    replaced = true;
                }
            }
        }
        assertTrue(replaced);
        write(original, deeper);
        roundTrip(original);
    }

    @Test
    public void rejectsUnverifiedEnclosingFieldInitialization() throws Exception {
        final File original = compile(FIXTURE);
        final ClassNode member = read(original, "Fixture$Member");
        final MethodNode constructor = member.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().get();
        for (final AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction instanceof VarInsnNode && instruction.getOpcode() == ALOAD &&
                ((VarInsnNode) instruction).var == 1) {
                constructor.instructions.set(instruction, new InsnNode(ACONST_NULL));
                break;
            }
        }
        write(original, member);
        reject(original, "enclosing instance");
    }

    @Test
    public void rejectsUncheckedQualifiedAllocation() throws Exception {
        final File original = compile(FIXTURE);
        final ClassNode root = read(original, "Fixture");
        final MethodNode run = root.methods.stream().filter(m -> "run".equals(m.name)).findFirst().get();
        final BlockBuilder graph = new BlockBuilder(run);
        boolean removed = false;
        for (int i = 1; i + 1 < graph.code.size(); i++) {
            if (graph.code.get(i) instanceof MethodInsnNode && graph.code.get(i - 1).getOpcode() == DUP &&
                graph.code.get(i + 1).getOpcode() == POP) {
                run.instructions.remove(graph.code.get(i - 1));
                run.instructions.remove(graph.code.get(i));
                run.instructions.remove(graph.code.get(i + 1));
                removed = true;
                break;
            }
        }
        assertTrue(removed);
        write(original, root);
        reject(original, "unchecked enclosing instance");
    }

    private void roundTrip(final File original) throws Exception {
        final String source = decompile(original);
        assertTrue(source, source.contains("class Member"));
        assertTrue(source, source.contains("Fixture.this"));
        assertTrue(source, source.contains(".new Member("));
        assertFalse(source, source.contains("access$999"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> old = a.loadClass("Fixture"), result = b.loadClass("Fixture");
            assertEquals("14:1", outcome(old, false));
            assertEquals("14:1", outcome(result, false));
            assertEquals("java.lang.NullPointerException:0", outcome(old, true));
            assertEquals("java.lang.NullPointerException:0", outcome(result, true));
            assertEquals(13, result.getMethod("own").invoke(result.getConstructor(int.class).newInstance(5)));
        }
    }

    private static String outcome(final Class<?> type, final boolean nullOuter) throws Exception {
        type.getField("effects").setInt(null, 0);
        String value;
        try {
            value = String.valueOf(type.getMethod("run", type).invoke(null,
                nullOuter ? null : type.getConstructor(int.class).newInstance(5)));
        }
        catch (InvocationTargetException e) { value = e.getCause().getClass().getName(); }
        return value + ":" + type.getField("effects").get(null);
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
            fail("Accepted unsupported enclosing instance bytecode");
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
