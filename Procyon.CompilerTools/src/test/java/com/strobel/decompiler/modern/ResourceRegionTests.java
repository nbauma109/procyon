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

public class ResourceRegionTests {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @org.junit.Before
    public void requireCanonicalJavacGeneration() {
        // Native javac 8 uses a different, primary-exception-local layout.
        final String version = System.getProperty("java.specification.version");
        org.junit.Assume.assumeTrue("canonical javac resource lowering requires JDK 11+",
            Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version) >= 11);
    }

    private static final String FIXTURE =
        "public class Fixture { public static int effects; " +
        "public static class Resource implements AutoCloseable { " +
        "boolean fail; public Resource(boolean fail) { this.fail=fail; effects+=100; } " +
        "public void close() { effects+=10; if(fail) throw new IllegalStateException(\"close\"); } " +
        "int use(int n) { effects++; return 100/n; } } " +
        "public static int declared(int n, boolean fail) { effects=0; " +
        "try(Resource r=new Resource(fail)) { return r.use(n); } } " +
        "public static int existing(Resource resource, int n) { effects=0; " +
        "try(Resource r=resource) { effects+=n; return 100/n; } } " +
        "public static int normal(Resource resource, int n) { effects=0; " +
        "try(Resource r=resource) { effects+=n; } return effects; } }";

    @Test
    public void preservesCloseOrderNullResourcesAndSuppression() throws Exception {
        final File original = compile(FIXTURE);
        final String source = decompile(original);
        assertTrue(source, source.contains("try (Fixture.Resource "));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            final Class<?> lr = a.loadClass("Fixture$Resource"), rr = b.loadClass("Fixture$Resource");
            for (final boolean fail : new boolean[]{false, true}) {
                for (final int n : new int[]{0, 1, -3}) {
                    assertEquals(outcome(left, "declared", new Class<?>[]{int.class, boolean.class}, n, fail),
                                 outcome(right, "declared", new Class<?>[]{int.class, boolean.class}, n, fail));
                    assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    final Object l = lr.getConstructor(boolean.class).newInstance(fail);
                    final Object r = rr.getConstructor(boolean.class).newInstance(fail);
                    for (final String method : new String[]{"existing", "normal"}) {
                        assertEquals(outcome(left, method, new Class<?>[]{lr, int.class}, l, n),
                                     outcome(right, method, new Class<?>[]{rr, int.class}, r, n));
                        assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                        assertEquals(outcome(left, method, new Class<?>[]{lr, int.class}, null, n),
                                     outcome(right, method, new Class<?>[]{rr, int.class}, null, n));
                        assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    }
                }
            }
        }
    }

    private static final String MULTIPLE =
        "public class Fixture { public static long effects; " +
        "public static class Resource implements AutoCloseable { " +
        "int id, mode; public Resource(int id, int mode) { this.id=id; this.mode=mode; " +
        "effects=effects*10+id+3; if(mode==2) { String message=\"init \"+id; throw new IllegalArgumentException(message); } } " +
        "public void close() { effects=effects*10+id; if(mode==1) { String message=\"close \"+id; throw new IllegalStateException(message); } } } " +
        "public static int allocated(int n, int a, int b) { effects=0; " +
        "try(Resource x=new Resource(1,a); Resource y=new Resource(2,b)) { return 100/n; } } " +
        "public static int three(Resource a, Resource b, Resource c, int n) { effects=0; " +
        "try(Resource x=a; Resource y=b; Resource z=c) { return 100/n; } } " +
        "public static long normal(Resource a, Resource b, int n) { effects=0; " +
        "try(Resource x=a; Resource y=b) { effects+=n; } return effects; } " +
        "public static long nested(Resource a, Resource b, int n) { effects=0; " +
        "try(Resource x=a) { effects++; try(Resource y=b) { effects+=n; } effects+=2; } return effects; } " +
        "public static long sequential(Resource a, Resource b, int n) { effects=0; " +
        "try(Resource x=a) { effects++; } try(Resource y=b) { effects+=n; } return effects; } }";

    @Test
    public void nestedAndSequentialResourcesRetainInitializationCloseAndSuppressionOrder() throws Exception {
        final File original = compile(MULTIPLE);
        final String source = decompile(original);
        assertEquals(source, 12, source.split("try \\(Fixture.Resource ", -1).length);
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            final Class<?> lr = a.loadClass("Fixture$Resource"), rr = b.loadClass("Fixture$Resource");
            for (final int n : new int[]{0, 1, -3})
                for (int first = 0; first <= 2; first++)
                    for (int second = 0; second <= 2; second++) {
                        assertEquals(outcome(left, "allocated", new Class<?>[]{int.class, int.class, int.class}, n, first, second),
                            outcome(right, "allocated", new Class<?>[]{int.class, int.class, int.class}, n, first, second));
                        assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    }
            for (int mask = 0; mask < 27; mask++) {
                final Object[] ls = new Object[3], rs = new Object[3];
                int modes = mask;
                for (int i = 0; i < 3; i++, modes /= 3) {
                    final int mode = modes % 3;
                    if (mode == 2) continue; // null resource
                    ls[i] = lr.getConstructor(int.class, int.class).newInstance(i+1, mode);
                    rs[i] = rr.getConstructor(int.class, int.class).newInstance(i+1, mode);
                }
                for (int n : new int[]{0, 3}) {
                    assertEquals(outcome(left, "three", new Class<?>[]{lr, lr, lr, int.class}, ls[0], ls[1], ls[2], n),
                        outcome(right, "three", new Class<?>[]{rr, rr, rr, int.class}, rs[0], rs[1], rs[2], n));
                    assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    for (final String method : new String[]{"normal", "nested", "sequential"}) {
                        assertEquals(outcome(left, method, new Class<?>[]{lr, lr, int.class}, ls[0], ls[1], n),
                            outcome(right, method, new Class<?>[]{rr, rr, int.class}, rs[0], rs[1], n));
                        assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    }
                }
            }
        }
    }

    private static final String MIXED =
        "public class Fixture { public static long effects; " +
        "public static class Resource implements AutoCloseable { " +
        "int id, mode; public Resource(int id, int mode) { this.id=id; this.mode=mode; " +
        "effects=effects*10+id+3; if(mode==2) throw new IllegalArgumentException(\"init\"); } " +
        "public void close() { effects=effects*10+id; if(mode==1) throw new IllegalStateException(\"close\"); } } " +
        "static void cleanup() { effects=effects*10+9; if(effects==459) throw new ArithmeticException(\"finally\"); } " +
        "public static int mixed(int n, int a, int b) { " +
        "try(Resource x=new Resource(1,a); Resource y=new Resource(2,b)) { return 100/n; } " +
        "catch(IllegalStateException e) { effects=effects*10+7; return e.getMessage().length(); } " +
        "finally { cleanup(); } } " +
        "public static int nullable() { try(Resource r=null) { return r==null ? 1 : 2; } } }";

    @Test
    public void enclosesResourceInitializationBodyAndCloseInCatchAndFinally() throws Exception {
        final File original = compile(MIXED);
        final String source = decompile(original);
        assertTrue(source, source.contains("try (Fixture.Resource "));
        assertTrue(source, source.contains("catch ("));
        assertTrue(source, source.contains("finally"));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            for (final int n : new int[]{0, 1, -3})
                for (int first = 0; first <= 2; first++)
                    for (int second = 0; second <= 2; second++) {
                        left.getField("effects").setLong(null, 0);
                        right.getField("effects").setLong(null, 0);
                        final Class<?>[] params = {int.class, int.class, int.class};
                        assertEquals(outcome(left, "mixed", params, n, first, second),
                            outcome(right, "mixed", params, n, first, second));
                        assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                    }
            assertEquals(outcome(left, "nullable", new Class<?>[0]), outcome(right, "nullable", new Class<?>[0]));
        }
    }

    @Test
    public void rejectsDifferentFinallyCopyAroundResources() throws Exception {
        final File original = compile(MIXED);
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(original, "Fixture")).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("mixed")).findFirst().get();
        final TryCatchBlockNode last = method.tryCatchBlocks.get(method.tryCatchBlocks.size() - 1);
        assertNull(last.type);
        boolean changed = false;
        for (AbstractInsnNode instruction = last.handler; instruction != null; instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode && "cleanup".equals(((MethodInsnNode) instruction).name)) {
                ((MethodInsnNode) instruction).name = "differentCleanup";
                changed = true;
                break;
            }
        }
        assertTrue(changed);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> bytes(original, name));
            fail("A different finally copy must not be erased");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    private static final String SPLIT =
        "public class Fixture { public static long effects; " +
        "public static class Resource implements AutoCloseable { " +
        "int id; boolean fail; public Resource(int id, boolean fail) { this.id=id; this.fail=fail; " +
        "effects=effects*10+id+3; } public void close() { effects=effects*10+id; " +
        "if(fail) throw new IllegalStateException(\"close\"); } } " +
        "public static int run(int limit, int skip, int fail, boolean outerFail) { int total=0; " +
        "for(int i=0;i<limit;i++) { try(Resource outer=new Resource(1,outerFail)) { " +
        "try(Resource inner=new Resource(2,i==fail)) { if(i==skip) continue; total+=10; } " +
        "catch(IllegalStateException e) { total+=1000; break; } total+=outer.id; } } return total; } }";

    @Test
    public void splitResourceExitsCloseBothResourcesExactlyOnce() throws Exception {
        final File original = compile(SPLIT);
        final String source = decompile(original);
        assertTrue(source, source.contains("try (Fixture.Resource "));
        final File rebuilt = compile(source);
        try (URLClassLoader a = loader(original); URLClassLoader b = loader(rebuilt)) {
            final Class<?> left = a.loadClass("Fixture"), right = b.loadClass("Fixture");
            final Class<?>[] params = {int.class, int.class, int.class, boolean.class};
            for (int limit = 0; limit <= 5; limit++)
                for (int skip = -1; skip <= limit; skip++)
                    for (int fail = -1; fail <= limit; fail++)
                        for (final boolean outerFail : new boolean[]{false, true}) {
                            left.getField("effects").setLong(null, 0);
                            right.getField("effects").setLong(null, 0);
                            assertEquals(outcome(left, "run", params, limit, skip, fail, outerFail),
                                outcome(right, "run", params, limit, skip, fail, outerFail));
                            assertEquals(left.getField("effects").get(null), right.getField("effects").get(null));
                        }
        }
    }

    @Test
    public void refusesToEraseAnUnmatchedEarlyClose() throws Exception {
        final File original = compile(SPLIT);
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(original, "Fixture")).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("run")).findFirst().get();
        boolean changed = false;
        for (AbstractInsnNode insn = method.tryCatchBlocks.get(0).end; insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode && "close".equals(((MethodInsnNode) insn).name)) {
                ((MethodInsnNode) insn).name = "differentClose";
                changed = true;
                break;
            }
        }
        assertTrue(changed);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> bytes(original, name));
            fail("An unmatched early cleanup must not be erased");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    @Test
    public void rejectsMissingOuterProtectionOfInnerRethrow() throws Exception {
        final File original = compile(MULTIPLE);
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(original, "Fixture")).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("allocated")).findFirst().get();
        final java.util.List<TryCatchBlockNode> entries = method.tryCatchBlocks;
        assertEquals(5, entries.size());
        assertSame(entries.get(2).handler, entries.get(3).handler);
        // Without this split range the exception from the inner resource's
        // close suppression handler does not close the outer resource.
        entries.remove(3);
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> bytes(original, name));
            fail("Missing outer protection must not be hidden by nested resource declarations");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    @Test
    public void rejectsReversedSuppressionOperands() throws Exception {
        final File original = compile(FIXTURE);
        final ClassNode node = new ClassNode();
        new ClassReader(bytes(original, "Fixture")).accept(node, 0);
        final MethodNode method = node.methods.stream().filter(m -> m.name.equals("declared")).findFirst().get();
        boolean changed = false;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode) || !"addSuppressed".equals(((MethodInsnNode) instruction).name)) continue;
            final VarInsnNode second = (VarInsnNode) instruction.getPrevious();
            final VarInsnNode first = (VarInsnNode) second.getPrevious();
            assertEquals(ALOAD, first.getOpcode());
            assertEquals(ALOAD, second.getOpcode());
            final int slot = first.var;
            first.var = second.var;
            second.var = slot;
            changed = true;
            break;
        }
        assertTrue(changed);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        try {
            ModernDecompiler.decompile(writer.toByteArray(), name -> bytes(original, name));
            fail("Reversed addSuppressed operands must not be reconstructed as a resource");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    @Test
    public void doesNotAssumeEveryCloseMethodIsAutoCloseable() throws Exception {
        final File original = compile(FIXTURE);
        final ClassNode resource = new ClassNode();
        new ClassReader(bytes(original, "Fixture$Resource")).accept(resource, 0);
        resource.interfaces.clear();
        final ClassWriter writer = new ClassWriter(0);
        resource.accept(writer);
        try {
            ModernDecompiler.decompile(bytes(original, "Fixture"),
                name -> "Fixture$Resource".equals(name) ? writer.toByteArray() : bytes(original, name));
            fail("A close method alone does not establish a Java resource contract");
        }
        catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("exception handlers"));
        }
    }

    private static String outcome(final Class<?> type, final String method, final Class<?>[] parameters,
                                  final Object... args) throws Exception {
        try {
            return "return:" + type.getMethod(method, parameters).invoke(null, args);
        }
        catch (InvocationTargetException e) {
            return describe(e.getCause());
        }
    }

    private static String describe(final Throwable error) {
        final StringBuilder result = new StringBuilder(error.getClass().getName()).append(':').append(error.getMessage());
        for (final Throwable suppressed : error.getSuppressed()) result.append(" suppressed[").append(describe(suppressed)).append(']');
        return result.toString();
    }

    private static byte[] bytes(final File dir, final String name) throws java.io.IOException {
        final File path = new File(dir, name + ".class");
        return path.isFile() ? Files.readAllBytes(path.toPath()) : null;
    }

    private static String decompile(final File dir) throws Exception {
        return ModernDecompiler.decompile(bytes(dir, "Fixture"), name -> bytes(dir, name)).source;
    }

    private File compile(final String source) throws Exception {
        final File dir = folder.newFolder();
        final File java = new File(dir, "Fixture.java");
        Files.write(java.toPath(), source.getBytes(StandardCharsets.UTF_8));
        assertEquals(source, 0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", dir.getPath(), java.getPath()));
        return dir;
    }

    private static URLClassLoader loader(final File dir) throws Exception {
        return new URLClassLoader(new URL[]{dir.toURI().toURL()}, null);
    }
}
