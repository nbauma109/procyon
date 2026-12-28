package com.strobel.decompiler;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/** How the anonymous classes which replace lambdas for a compiler target without them are typed. */
public class LegacyLambdaTypingTest extends RoundTripSupport {
    /** What receives a functional object states its type arguments, and a raw one is made up for by a cast. */
    @Test
    public void typesFunctionalObjectsAsWhatReceivesThem() throws Exception {
        assertRoundTripsOf(
            "import java.security.SecureRandom;\n"
            + "import java.util.*;\n"
            + "import java.util.concurrent.locks.*;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.*;\n"
            + "\n"
            + "public class Sample {\n"
            + "    private static final Supplier<Random> STRONG;\n"
            + "    private Supplier<Lock> lock;\n"
            + "    static {\n"
            + "        STRONG = () -> new SecureRandom();\n"
            + "    }\n"
            + "    void setLock(final Supplier<Lock> supplier) {\n"
            + "        lock = supplier;\n"
            + "    }\n"
            + "    static Set<String> sorted(final List<String> values) {\n"
            + "        return values.stream().map(v -> v.trim()).collect(Collectors.toCollection(LinkedHashSet::new));\n"
            + "    }\n"
            + "    static String joined(final List<?> values) {\n"
            + "        final String result = values.stream().map(Object::toString).collect(Collectors.joining(\" \"));\n"
            + "        return result;\n"
            + "    }\n"
            + "    public static String run() {\n"
            + "        final Sample sample = new Sample();\n"
            + "        final ReentrantLock reentrant = new ReentrantLock();\n"
            + "        sample.setLock(() -> reentrant);\n"
            + "        return \"\" + (STRONG.get() != null) + (sample.lock.get() == reentrant)\n"
            + "            + sorted(Arrays.asList(\" b\", \"a \", \"b\")) + joined(Arrays.asList(1, 2));\n"
            + "    }\n"
            + "}\n",
            "-g",
            "--compiler-target", "1.7");
    }

    /** An instance method which the decompiler does not find is still invoked on the first parameter. */
    @Test
    public void invokesAnUnfoundInstanceMethodOnItsReceiver() throws Exception {
        final File compiled = compile(
            "compiled",
            "-g",
            "public class Sample {\n"
            + "    public static Object run() {\n"
            + "        final java.util.function.Function<Lib, String> name = Lib::name;\n"
            + "        return name.apply(new Lib());\n"
            + "    }\n"
            + "}\n"
            + "class Lib {\n"
            + "    String name() { return \"lib\"; }\n"
            + "}\n"
        );
        final File alone = new File(folder.newFolder("alone"), "Sample.class");

        Files.copy(new File(compiled, "Sample.class").toPath(), alone.toPath());

        final String code = decompile("--compiler-target", "1.7", alone.getAbsolutePath());

        assertTrue(code, code.contains(".name();"));
    }
}
