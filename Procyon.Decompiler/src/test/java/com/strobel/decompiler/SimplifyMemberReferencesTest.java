package com.strobel.decompiler;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The --simplify-member-references option.
 */
public class SimplifyMemberReferencesTest extends RoundTripSupport {
    private static final String STATICS =
        "public class Sample {\n" +
        "    static int count;\n" +
        "    static final int LIMIT;\n" +
        "    static {\n" +
        "        Sample.count = 2;\n" +
        "        LIMIT = Sample.count + 1;\n" +
        "    }\n" +
        "    static int total() { return 1; }\n" +
        "    static String join(String a) { return a; }\n" +
        "    static class Base {\n" +
        "        static String kind() { return \"base\"; }\n" +
        "    }\n" +
        "    static class Derived extends Base {\n" +
        "        String describe() { return Derived.kind() + Base.kind() + Sample.total(); }\n" +
        "    }\n" +
        "    static class Hiding {\n" +
        "        static int total() { return 20; }\n" +
        "        int both() { return total() + Sample.total() + Hiding.total(); }\n" +
        "    }\n" +
        "    static class Plain {\n" +
        "        int use() { return Sample.total() + Sample.join(\"ab\").length() + Plain.own(); }\n" +
        "        static int own() { return 3; }\n" +
        "    }\n" +
        "    interface Named {\n" +
        "        static String label() { return \"n\"; }\n" +
        "        default String full() { return Named.label() + Sample.total(); }\n" +
        "    }\n" +
        "    static class Impl implements Named {\n" +
        "        String both() { return Named.label() + full(); }\n" +
        "    }\n" +
        "    static int local() {\n" +
        "        class Loc {\n" +
        "            int go() { return Sample.total() + Sample.count; }\n" +
        "        }\n" +
        "        return new Loc().go();\n" +
        "    }\n" +
        "    static int shadow(int count) {\n" +
        "        Sample.count = count + Sample.count;\n" +
        "        return Sample.count + count;\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return new Derived().describe() + new Hiding().both() + new Plain().use() + new Impl().both()\n" +
        "            + local() + shadow(5) + LIMIT + Sample.<String>pick(\"z\") + Math.max(1, 2) + Integer.toString(4);\n" +
        "    }\n" +
        "    static <T> T pick(T t) { return t; }\n" +
        "}\n";

    @Test
    public void simplifiesOnlyTheReferencesWhichKeepTheirMeaning() throws Exception {
        assertRoundTrips("-g:none", "--simplify-member-references");

        final String code = assertRoundTrips("-g", "--simplify-member-references");

        assertTrue(code, code.contains("other.value"));
        assertTrue(code, code.contains("count + Sample.count"));
        assertTrue(code, code.contains("Sample.this.value + count + Sample.name()") ||
                         code.contains("Sample.this.value + count + name()"));
        assertTrue(code, code.contains("return name() + Sample.name();"));
    }

    @Test
    public void simplifiesStaticReferencesFromNestedTypes() throws Exception {
        assertRoundTripsOf(STATICS, "-g:none", "--simplify-member-references");

        final String code = assertRoundTripsOf(STATICS, "-g", "--simplify-member-references");

        assertTrue(code, code.contains("total() + Sample.total()"));
    }

    private static final String SHADOWING =
        "import java.lang.annotation.Retention;\n" +
        "import java.lang.annotation.RetentionPolicy;\n" +
        "public class Sample {\n" +
        "    static int count = 2;\n" +
        "    static int failure = 4;\n" +
        "    enum Mode { FAST }\n" +
        "    @Retention(RetentionPolicy.RUNTIME) @interface Tag { Mode value(); }\n" +
        "    @Tag(Mode.FAST) static class Tagged { }\n" +
        "    static int each(int[] values) {\n" +
        "        int sum = 0;\n" +
        "        for (int count : values) { sum += count + Sample.count; }\n" +
        "        return sum;\n" +
        "    }\n" +
        "    static int caught(Object o) {\n" +
        "        try { return o.hashCode() * 0; }\n" +
        "        catch (NullPointerException failure) { return Sample.failure + failure.getStackTrace().length * 0; }\n" +
        "    }\n" +
        "    public static String run() {\n" +
        "        return \"\" + each(new int[] { 1, 3 }) + caught(null) + Tagged.class.getAnnotation(Tag.class).value();\n" +
        "    }\n" +
        "}\n";

    private static final String INCOMPLETE =
        "public class Sample {\n" +
        "    static int total() { return 1; }\n" +
        "    static class Child extends Missing {\n" +
        "        static int go() { return Sample.total() + Missing.value; }\n" +
        "    }\n" +
        "    static class Impl implements Absent {\n" +
        "        static int go() { return Sample.total(); }\n" +
        "    }\n" +
        "}\n" +
        "class Missing { static int value = 3; }\n" +
        "interface Absent { }\n";

    private static final String UNREACHABLE =
        "public class Sample {\n" +
        "    static int shared = 1;\n" +
        "    static class Counted { static int count = 7; }\n" +
        "    static class Hider extends Counted {\n" +
        "        int count = 100;\n" +
        "        static int read() { return Counted.count; }\n" +
        "    }\n" +
        "    static class Secret {\n" +
        "        private static int value = 42;\n" +
        "    }\n" +
        "    static class Heir extends Secret {\n" +
        "        static int read() { return Secret.value + Sample.shared; }\n" +
        "    }\n" +
        "    static int yield() { return 5; }\n" +
        "    static class Caller { static int call() { return Sample.yield(); } }\n" +
        "    public static String run() {\n" +
        "        return \"\" + Hider.read() + Heir.read() + Caller.call() + new Hider().count;\n" +
        "    }\n" +
        "}\n";

    @Test
    public void keepsQualifiersWithoutWhichTheMemberIsOutOfReach() throws Exception {
        assertRoundTripsOf(UNREACHABLE, "-g:none", "--simplify-member-references");

        final String code = assertRoundTripsOf(UNREACHABLE, "-g", "--simplify-member-references");

        assertTrue(code, code.contains("Counted.count"));
        assertTrue(code, code.contains("Secret.value + shared"));
        assertTrue(code, code.contains("Sample.yield()"));
    }

    private static final String SPECIALIZED =
        "public class Sample {\n" +
        "    static class Generic<T> {\n" +
        "        String pick(T t) { return \"instance\"; }\n" +
        "        static String pick(CharSequence s) { return \"static\"; }\n" +
        "    }\n" +
        "    static class Special extends Generic<String> {\n" +
        "        static String call() { return Generic.pick(\"x\"); }\n" +
        "    }\n" +
        "    public static String run() { return Special.call(); }\n" +
        "}\n";

    @Test
    public void keepsQualifiersOfCallsWhichInheritedInstanceOverloadsCouldTakeOver() throws Exception {
        final String code = assertRoundTripsOf(SPECIALIZED, "-g", "--simplify-member-references");

        assertTrue(code, code.contains("Generic.pick(\"x\")"));
    }

    @Test
    public void keepsQualifiersHiddenByLoopAndCatchVariables() throws Exception {
        final String code = assertRoundTripsOf(SHADOWING, "-g", "--simplify-member-references");

        assertTrue(code, code.contains("Sample.count"));
        assertTrue(code, code.contains("Sample.failure"));
    }

    @Test
    public void keepsQualifiersWhenAHierarchyCannotBeInspected() throws Exception {
        final File classes = compile("incomplete", "-g", INCOMPLETE);

        Files.delete(new File(classes, "Missing.class").toPath());
        Files.delete(new File(classes, "Absent.class").toPath());

        final File sources = folder.newFolder("incomplete-sources");

        decompile("--simplify-member-references", "-o", sources.getAbsolutePath(),
                  new File(classes, "Sample.class").getAbsolutePath());

        final String code = new String(Files.readAllBytes(new File(sources, "Sample.java").toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("Sample.total() + Missing.value"));
        assertTrue(code, code.contains("return Sample.total();"));
    }

    @Test
    public void keepsQualifiersOfPackagePrivateMembersLostOnTheWayDownTheHierarchy() throws Exception {
        final File sources = folder.newFolder("packages-java");
        final File classes = folder.newFolder("packages");
        final File a = write(sources, "p/A.java",
            "package p; public class A { static int value = 1; static int read() { return 2; } }");
        final File b = write(sources, "q/B.java", "package q; public class B extends p.A { }");
        final File c = write(sources, "p/C.java",
            "package p; public class C extends q.B { public static int both() { return A.value + A.read(); } }");

        javac(classes, a, b, c);

        final File decompiled = folder.newFolder("packages-sources");

        // Only as a whole archive are all the classes of the hierarchy found.
        decompile("--simplify-member-references", "-jar", jar(classes, "p/A.class", "q/B.class", "p/C.class").getAbsolutePath(),
                  "-o", decompiled.getAbsolutePath());

        final File result = new File(decompiled, "p/C.java");
        final String code = new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8);

        assertTrue(code, code.contains("A.value + A.read()"));
        javac(folder.newFolder("packages-recompiled"), a, b, result);
    }

    private File jar(final File root, final String... entries) throws IOException {
        final File archive = folder.newFile("packages.jar");

        try (final JarOutputStream jar = new JarOutputStream(Files.newOutputStream(archive.toPath()))) {
            for (final String entry : entries) {
                jar.putNextEntry(new JarEntry(entry));
                Files.copy(new File(root, entry).toPath(), jar);
                jar.closeEntry();
            }
        }

        return archive;
    }

    private static File write(final File root, final String path, final String code) throws IOException {
        final File file = new File(root, path);

        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), code.getBytes(StandardCharsets.UTF_8));

        return file;
    }

    private static void javac(final File output, final File... sources) {
        final List<String> arguments = new ArrayList<>(Arrays.asList("-nowarn", "-d", output.getPath()));

        for (final File source : sources) {
            arguments.add(source.getPath());
        }

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(new String[0])));
    }
}
