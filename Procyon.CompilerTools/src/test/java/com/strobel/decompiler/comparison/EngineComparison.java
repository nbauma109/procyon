/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.comparison;

import com.strobel.assembler.metadata.ClasspathTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.JarTypeLoader;
import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodNode;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/**
 * Decompiles every top-level class of some archives with both engines,
 * recompiles each result against all the archives and compares the members which
 * come back with the original ones. Where the engines disagree, the one which
 * does worse has a defect to look at; no expected text is involved.
 *
 * <p>Usage: {@code EngineComparison <output directory> <jar>...}</p>
 */
public final class EngineComparison {
    /** From best to worst. */
    enum Outcome {
        SAME_MEMBERS, MEMBERS_DIFFER, DOES_NOT_COMPILE, REFUSED, CRASHED
    }

    static final class Result {
        final Outcome outcome;
        final String detail, source;

        Result(final Outcome outcome, final String detail, final String source) {
            this.outcome = outcome;
            this.detail = detail;
            this.source = source;
        }
    }

    private static final long TIMEOUT_SECONDS = 60;

    private final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    private final Path output;
    /** Every archive, so that each can refer to the classes of the others. */
    private final List<File> archives = new ArrayList<>();
    private ExecutorService decompilers = newExecutor();

    private EngineComparison(final Path output) {
        this.output = output;
    }

    public static void main(final String[] arguments) throws Exception {
        if (arguments.length < 2)
            throw new IllegalArgumentException("Usage: EngineComparison <output directory> <jar>...");

        final Path output = new File(arguments[0]).toPath();
        Files.createDirectories(output);

        final EngineComparison comparison = new EngineComparison(output);
        final StringBuilder rows = new StringBuilder("archive\tclass\tlegacy\tmodern\tlegacy detail\tmodern detail\n");
        final StringBuilder summary = new StringBuilder("# Legacy and second engine comparison\n");

        for (int i = 1; i < arguments.length; i++)
            comparison.archives.add(new File(arguments[i]));

        for (final File archive : comparison.archives)
            comparison.compare(archive, rows, summary);

        comparison.decompilers.shutdownNow();
        Files.write(output.resolve("comparison.tsv"), rows.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(output.resolve("comparison.md"), summary.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println(summary);
    }

    private void compare(final File archive, final StringBuilder rows, final StringBuilder summary) throws Exception {
        final Map<String, int[]> pairs = new TreeMap<>();
        final Map<String, List<String>> causes = new LinkedHashMap<>();
        int count = 0;

        try (JarFile jar = new JarFile(archive)) {
            final TreeSet<String> names = new TreeSet<>();

            for (final Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                final String entry = entries.nextElement().getName();

                if (entry.endsWith(".class") && !entry.startsWith("META-INF/") &&
                    !entry.endsWith("module-info.class") && !entry.endsWith("package-info.class"))
                    names.add(entry.substring(0, entry.length() - ".class".length()));
            }

            for (final String name : names) {
                final ClassNode original = read(jar, name);

                if (isNested(original))
                    continue;

                ++count;

                final Result legacy = roundTrip(archive, name, original, true);
                final Result modern = roundTrip(archive, name, original, false);

                rows.append(archive.getName()).append('\t').append(name).append('\t')
                    .append(legacy.outcome).append('\t').append(modern.outcome).append('\t')
                    .append(oneLine(legacy.detail)).append('\t').append(oneLine(modern.detail)).append('\n');

                pairs.computeIfAbsent(legacy.outcome + " | " + modern.outcome, k -> new int[1])[0]++;

                if (legacy.outcome != modern.outcome) {
                    final boolean legacyWorse = legacy.outcome.compareTo(modern.outcome) > 0;
                    final Result worse = legacyWorse ? legacy : modern;

                    causes.computeIfAbsent((legacyWorse ? "legacy" : "second engine") + ": " + worse.outcome,
                                           k -> new ArrayList<>())
                          .add('`' + name + "`: " + oneLine(worse.detail));
                    keep(archive, name, "legacy", legacy);
                    keep(archive, name, "modern", modern);
                }
            }
        }

        summary.append("\n## ").append(archive.getName()).append(" (").append(count)
               .append(" top-level classes)\n\n| legacy | second engine | classes |\n|---|---|---|\n");
        pairs.forEach((pair, total) -> summary.append("| ").append(pair).append(" | ").append(total[0]).append(" |\n"));

        causes.forEach((cause, classes) -> {
            summary.append("\n### Worse with ").append(cause).append(" (").append(classes.size()).append(")\n\n");
            classes.stream().limit(15).forEach(line -> summary.append("- ").append(line).append('\n'));
        });
    }

    private void keep(final File archive, final String name, final String engine, final Result result) throws IOException {
        if (result.source == null)
            return;

        final Path file = output.resolve("sources").resolve(archive.getName()).resolve(engine).resolve(name + ".java");
        Files.createDirectories(file.getParent());
        Files.write(file, result.source.getBytes(StandardCharsets.UTF_8));
    }

    private Result roundTrip(final File archive, final String name, final ClassNode original,
                             final boolean legacy) throws Exception {
        final Future<String> task = decompilers.submit(() -> decompile(archive, name, legacy));
        final String source;

        try {
            source = task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        catch (final TimeoutException e) {
            task.cancel(true);
            decompilers.shutdownNow();
            decompilers = newExecutor();
            return new Result(Outcome.CRASHED, "timed out", null);
        }
        catch (final ExecutionException e) {
            final Throwable cause = e.getCause();
            final boolean refused = cause instanceof UnsupportedOperationException &&
                                    String.valueOf(cause.getMessage()).startsWith("Modern engine:");
            return new Result(refused ? Outcome.REFUSED : Outcome.CRASHED,
                              refused ? cause.getMessage() : cause.toString(), null);
        }

        // Both engines can report a failure inside otherwise normal output.
        if (source.startsWith("!!! ERROR"))
            return new Result(Outcome.CRASHED, source, source);

        return recompile(archive, name, original, source);
    }

    private String decompile(final File archive, final String name, final boolean legacy) throws IOException {
        final DecompilerSettings settings = legacy ? DecompilerSettings.legacyDefaults()
                                                   : DecompilerSettings.javaDefaults();

        final List<JarFile> jars = new ArrayList<>();

        try {
            final List<ITypeLoader> loaders = new ArrayList<>();

            // The archive of the class comes first.
            jars.add(new JarFile(archive));

            for (final File other : archives)
                if (!other.equals(archive))
                    jars.add(new JarFile(other));

            for (final JarFile jar : jars)
                loaders.add(new JarTypeLoader(jar));

            loaders.add(new ClasspathTypeLoader());
            settings.setTypeLoader(new CompositeTypeLoader(loaders.toArray(new ITypeLoader[0])));

            final PlainTextOutput text = new PlainTextOutput();
            Decompiler.decompile(name, text, settings);
            return text.toString();
        }
        finally {
            for (final JarFile jar : jars)
                jar.close();
        }
    }

    private Result recompile(final File archive, final String name, final ClassNode original,
                             final String source) throws IOException {
        final Path work = Files.createTempDirectory("comparison");

        try {
            final Path file = work.resolve("src").resolve(name + ".java");
            final Path classes = Files.createDirectories(work.resolve("classes"));
            final DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

            Files.createDirectories(file.getParent());
            Files.write(file, source.getBytes(StandardCharsets.UTF_8));

            try (StandardJavaFileManager files =
                     compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {

                final boolean compiled = compiler.getTask(
                    null, files, diagnostics,
                    Arrays.asList("-proc:none", "-nowarn", "-g", "-d", classes.toString(),
                                  "-classpath", archives.stream().map(File::getPath)
                                                          .collect(Collectors.joining(File.pathSeparator))),
                    null, files.getJavaFileObjects(file.toFile())).call();

                if (!compiled) {
                    final String first = diagnostics.getDiagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                        .map(d -> "line " + d.getLineNumber() + ": " + d.getMessage(Locale.ROOT))
                        .findFirst().orElse("no diagnostic");
                    return new Result(Outcome.DOES_NOT_COMPILE, first, source);
                }
            }

            final Path rebuilt = classes.resolve(name + ".class");

            if (!Files.isRegularFile(rebuilt))
                return new Result(Outcome.MEMBERS_DIFFER, "the class is missing", source);

            final Set<String> before = members(original);
            final Set<String> after = members(node(Files.readAllBytes(rebuilt)));

            if (before.equals(after))
                return new Result(Outcome.SAME_MEMBERS, "", source);

            final Set<String> lost = new TreeSet<>(before);
            final Set<String> added = new TreeSet<>(after);
            lost.removeAll(after);
            added.removeAll(before);
            return new Result(Outcome.MEMBERS_DIFFER, "lost " + lost + ", added " + added, source);
        }
        finally {
            delete(work.toFile());
        }
    }

    /** What other code can see of a class. Compiler-generated members are left out. */
    static Set<String> members(final ClassNode type) {
        final Set<String> members = new TreeSet<>();
        final int mask = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC |
                         Opcodes.ACC_FINAL | Opcodes.ACC_ABSTRACT;

        members.add("class " + (type.access & mask) + ' ' + type.superName + ' ' + new TreeSet<>(type.interfaces) +
                    ' ' + type.signature);

        for (final FieldNode field : type.fields)
            if ((field.access & Opcodes.ACC_SYNTHETIC) == 0)
                members.add("field " + (field.access & (mask | Opcodes.ACC_VOLATILE | Opcodes.ACC_TRANSIENT)) + ' ' +
                            field.name + ' ' + field.desc + ' ' + field.signature + ' ' + field.value);

        for (final MethodNode method : type.methods)
            if ((method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) == 0 && !"<clinit>".equals(method.name))
                members.add("method " + (method.access & mask) + ' ' + method.name + method.desc + ' ' +
                            method.signature + " throws " +
                            (method.exceptions == null ? Collections.emptyList() : new TreeSet<>(method.exceptions)));

        return members;
    }

    private static boolean isNested(final ClassNode type) {
        if (type.outerClass != null)
            return true;

        for (final InnerClassNode inner : type.innerClasses)
            if (type.name.equals(inner.name))
                return true;

        return false;
    }

    private static ClassNode read(final JarFile jar, final String name) throws IOException {
        try (InputStream input = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
            final ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_CODE);
            return node;
        }
    }

    private static ClassNode node(final byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE);
        return node;
    }

    private static ExecutorService newExecutor() {
        final ThreadFactory daemons = task -> {
            final Thread thread = new Thread(null, task, "decompiler", 16L << 20);
            thread.setDaemon(true);
            return thread;
        };
        return Executors.newSingleThreadExecutor(daemons);
    }

    private static String oneLine(final String text) {
        final String line = text.replaceAll("\\s+", " ").trim();
        return line.length() > 220 ? line.substring(0, 220) + "..." : line;
    }

    private static void delete(final File file) {
        final File[] children = file.listFiles();

        if (children != null)
            for (final File child : children)
                delete(child);

        if (!file.delete())
            file.deleteOnExit();
    }
}
