/*
 * DecompilerDriver.java
 *
 * Copyright (c) 2013-2022 Mike Strobel and other contributors
 *
 * This source code is based on Mono.Cecil from Jb Evain, Copyright (c) Jb Evain;
 * and ILSpy/ICSharpCode from SharpDevelop, Copyright (c) AlphaSierraPapa.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

import com.beust.jcommander.JCommander;
import com.strobel.Procyon;
import com.strobel.annotations.NotNull;
import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.CompositeTypeLoader;
import com.strobel.assembler.metadata.DeobfuscationUtilities;
import com.strobel.assembler.metadata.IMetadataResolver;
import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.JarTypeLoader;
import com.strobel.assembler.metadata.MetadataParser;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.ExceptionUtilities;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.languages.BytecodeLanguage;
import com.strobel.decompiler.languages.BytecodeOutputOptions;
import com.strobel.decompiler.languages.Languages;
import com.strobel.decompiler.languages.java.JavaLanguage;
import com.strobel.decompiler.languages.TypeDecompilationResults;
import com.strobel.decompiler.languages.java.JavaFormattingOptions;
import com.strobel.io.PathHelper;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public class DecompilerDriver {
    public static void main(final String... args) {
        final int status = run(args);
        if (status != 0) System.exit(status);
    }

    // Kept package-private so CLI regressions can exercise the real command
    // without terminating the test worker when an input is unsupported.
    static int run(final String... args) {
        final CommandLineOptions options = new CommandLineOptions();
        final JCommander jCommander;
        final List<String> typeNames;

        try {
            jCommander = new JCommander(options);
            jCommander.setAllowAbbreviatedOptions(false);
            jCommander.parse(args);
            typeNames = options.getInputs();
        }
        catch (final Throwable t) {
            System.err.println(ExceptionUtilities.getMessage(t));
            return -1;
        }

        configureLogging(options);

        final String jarFile = options.getJarFile();
        final boolean decompileJar = !StringUtilities.isNullOrWhitespace(jarFile);

        if (options.getPrintVersion()) {
            JCommander.newBuilder().build().getConsole().println(Procyon.version());
            if (options.getPrintUsage()) {
                jCommander.usage();
            }
            return 0;
        }

        if (options.getPrintUsage() ||
            typeNames.isEmpty() && !decompileJar) {

            jCommander.usage();
            return 0;
        }

        final DecompilerSettings settings = new DecompilerSettings();

        settings.setEngine(options.getLegacyEngine() ? DecompilerEngine.LEGACY : DecompilerEngine.MODERN);
        settings.setFlattenSwitchBlocks(options.getFlattenSwitchBlocks());
        settings.setForceExplicitImports(!options.getCollapseImports());
        settings.setForceExplicitTypeArguments(options.getForceExplicitTypeArguments());
        settings.setRetainRedundantCasts(options.getRetainRedundantCasts());
        settings.setShowSyntheticMembers(options.getShowSyntheticMembers());
        settings.setExcludeNestedTypes(options.getExcludeNestedTypes());
        settings.setOutputDirectory(options.getOutputDirectory());
        settings.setIncludeLineNumbersInBytecode(options.getIncludeLineNumbers());
        settings.setRetainPointlessSwitches(options.getRetainPointlessSwitches());
        settings.setUnicodeOutputEnabled(options.isUnicodeOutputEnabled());
        settings.setMergeVariables(options.getMergeVariables());
        settings.setShowDebugLineNumbers(options.getShowDebugLineNumbers());
        settings.setStretchLines(options.getStretchLines());
        settings.setSimplifyMemberReferences(options.getSimplifyMemberReferences());
        settings.setForceFullyQualifiedReferences(options.getForceFullyQualifiedReferences());
        settings.setDisableForEachTransforms(options.getDisableForEachTransforms());
        settings.setForcedCompilerTarget(options.getCompilerTargetOverride());
        settings.setTextBlockLineMinimum(options.getTextBlockLineMinimum());

        if (!options.getSuppressBanner()) {
            settings.setOutputFileHeaderText("\nDecompiled by Procyon v" + Procyon.version() + "\n");
        }

        if (options.isRawBytecode()) {
            settings.setLanguage(Languages.bytecode());
            settings.setBytecodeOutputOptions(createBytecodeFormattingOptions(options));
        }
        else if (options.isBytecodeAst()) {
            settings.setLanguage(
                options.isUnoptimized() ? Languages.bytecodeAstUnoptimized()
                                        : Languages.bytecodeAst()
            );
        }

        if (settings.getEngine() == DecompilerEngine.MODERN && !options.isRawBytecode() && !options.isBytecodeAst()) {
            return ModernDecompilerDriver.run(decompileJar ? java.util.Collections.singletonList(jarFile) : typeNames, options) ? 0 : 1;
        }

        // Raw bytecode and the legacy AST diagnostic modes retain their existing reader.
        settings.setTypeLoader(new InputTypeLoader());
        final DecompilationOptions decompilationOptions = new DecompilationOptions();

        decompilationOptions.setSettings(settings);
        decompilationOptions.setFullDecompilation(true);

        if (settings.getJavaFormattingOptions() == null) {
            settings.setJavaFormattingOptions(JavaFormattingOptions.createDefault());
        }

        if (decompileJar) {
            try {
                decompileJar(jarFile, options, decompilationOptions);
            }
            catch (final Throwable t) {
                System.err.println(ExceptionUtilities.getMessage(t));
                return -1;
            }
        }
        else {
            final MetadataSystem metadataSystem = new NoRetryMetadataSystem(settings.getTypeLoader());

            metadataSystem.setEagerMethodLoadingEnabled(options.isEagerMethodLoadingEnabled());

            for (final String typeName : typeNames) {
                try {
                    if (typeName.endsWith(".jar")) {
                        decompileJar(typeName, options, decompilationOptions);
                    }
                    else {
                        decompileType(metadataSystem, typeName, options, decompilationOptions, true);
                    }
                }
                catch (final Throwable t) {
                    t.printStackTrace();
                }
            }
        }
        return 0;
    }

    private static BytecodeOutputOptions createBytecodeFormattingOptions(final CommandLineOptions options) {
        if (options.isVerbose()) {
            return BytecodeOutputOptions.createVerbose();
        }

        final BytecodeOutputOptions bytecodeOptions = BytecodeOutputOptions.createDefault();

        bytecodeOptions.showTypeAttributes = options.getShowTypeAttributes();
        bytecodeOptions.showConstantPool = options.getShowConstantPool();
        bytecodeOptions.showLineNumbers = options.getIncludeLineNumbers();
        bytecodeOptions.showLocalVariableTables = options.getShowLocalVariableDetails();
        bytecodeOptions.showMethodsStack = options.getShowLocalVariableDetails();

        return bytecodeOptions;
    }

    private static void configureLogging(final CommandLineOptions options) {
        final Logger globalLogger = Logger.getGlobal();
        final Logger rootLogger = Logger.getAnonymousLogger().getParent();

        for (final Handler handler : globalLogger.getHandlers()) {
            globalLogger.removeHandler(handler);
        }

        for (final Handler handler : rootLogger.getHandlers()) {
            rootLogger.removeHandler(handler);
        }

        final Level verboseLevel;

        switch (options.getLogLevel()) {
            case 0:
                verboseLevel = Level.SEVERE;
                break;
            case 1:
                verboseLevel = Level.FINE;
                break;
            case 2:
                verboseLevel = Level.FINER;
                break;
            case 3:
            default:
                verboseLevel = Level.FINEST;
                break;
        }

        globalLogger.setLevel(verboseLevel);
        rootLogger.setLevel(verboseLevel);

        final ConsoleHandler handler = new ConsoleHandler();

        handler.setLevel(verboseLevel);
        handler.setFormatter(new BriefLogFormatter());

        globalLogger.addHandler(handler);
        rootLogger.addHandler(handler);
    }

    private static void decompileJar(
        final String jarFilePath,
        final CommandLineOptions options,
        final DecompilationOptions decompilationOptions) throws IOException {

        final File jarFile = new File(jarFilePath);

        if (!jarFile.exists()) {
            throw new FileNotFoundException("File not found: " + jarFilePath);
        }

        final DecompilerSettings settings = decompilationOptions.getSettings();
        final JarFile jar = new JarFile(jarFile);
        final Enumeration<JarEntry> entries = jar.entries();

        final boolean oldShowSyntheticMembers = settings.getShowSyntheticMembers();
        final ITypeLoader oldTypeLoader = settings.getTypeLoader();

        settings.setShowSyntheticMembers(false);
        settings.setTypeLoader(new CompositeTypeLoader(new JarTypeLoader(jar), oldTypeLoader));

        try {
            MetadataSystem metadataSystem = new NoRetryMetadataSystem(settings.getTypeLoader());

            metadataSystem.setEagerMethodLoadingEnabled(options.isEagerMethodLoadingEnabled());

            int classesDecompiled = 0;

            while (entries.hasMoreElements()) {
                final JarEntry entry = entries.nextElement();
                final String name = entry.getName();

                final String internalName = StringUtilities.removeRight(name, ".class");

                if (!name.endsWith(".class") || !matchesClassFilter(options, internalName)) {
                    continue;
                }

                try {
                    decompileType(metadataSystem, internalName, options, decompilationOptions, false);

                    if (++classesDecompiled % 100 == 0) {
                        metadataSystem = new NoRetryMetadataSystem(settings.getTypeLoader());
                    }
                }
                catch (final Throwable t) {
                    t.printStackTrace();
                }
            }
        }
        finally {
            settings.setShowSyntheticMembers(oldShowSyntheticMembers);
            settings.setTypeLoader(oldTypeLoader);
        }
    }

    private static boolean matchesClassFilter(final CommandLineOptions options, final String internalName) {
        final Pattern filter = options.getClassFilter();
        return filter == null || filter.matcher(internalName.replace('/', '.')).matches();
    }

    private static void decompileType(
        final MetadataSystem metadataSystem,
        final String typeName,
        final CommandLineOptions commandLineOptions,
        final DecompilationOptions options,
        final boolean includeNested) throws IOException {

        final TypeReference type;
        final DecompilerSettings settings = options.getSettings();

        if (typeName.length() == 1) {
            //
            // Hack to get around classes whose descriptors clash with primitive types.
            //

            final MetadataParser parser = new MetadataParser(IMetadataResolver.EMPTY);
            final TypeReference reference = parser.parseTypeDescriptor(typeName);

            type = metadataSystem.resolve(reference);
        }
        else {
            type = metadataSystem.lookupType(typeName);
        }

        final TypeDefinition resolvedType;

        if (type == null || (resolvedType = type.resolve()) == null) {
            System.err.printf("!!! ERROR: Failed to load class %s.%n", typeName);
            return;
        }

        if (!matchesClassFilter(commandLineOptions, resolvedType.getInternalName())) {
            return;
        }

        DeobfuscationUtilities.processType(resolvedType);

        // javac marks package-info classes synthetic, but they have a source file of their own.
        final boolean isPackageInfo = "package-info".equals(resolvedType.getSimpleName());

        if (!includeNested && !isPackageInfo &&
            (resolvedType.isNested() || resolvedType.isAnonymous() || resolvedType.isSynthetic())) {

            return;
        }

        final boolean writeToFile = !StringUtilities.isNullOrWhitespace(settings.getOutputDirectory());
        final EnumSet<LineNumberOption> lineNumberOptions = lineNumberOptions(commandLineOptions, settings);

        // Line numbers are applied to the whole source, which has to be buffered when writing to the console.
        final boolean bufferForConsole = !writeToFile && !lineNumberOptions.isEmpty();

        final Writer writer = createWriter(resolvedType, settings, commandLineOptions.getOutputFiles());
        final Writer sink = bufferForConsole ? new StringWriter() : writer;
        final PlainTextOutput output;

        if (writeToFile || bufferForConsole) {
            output = new PlainTextOutput(sink);
        }
        else {
            output = new AnsiTextOutput(
                sink,
                commandLineOptions.getUseLightColorScheme() ? AnsiTextOutput.ColorScheme.LIGHT
                                                            : AnsiTextOutput.ColorScheme.DARK
            );
        }

        output.setUnicodeOutputEnabled(settings.isUnicodeOutputEnabled());

        if (settings.getLanguage() instanceof BytecodeLanguage) {
            output.setIndentToken("  ");
        }

        if (writeToFile) {
            System.out.printf("Decompiling %s...%n", typeName);
        }

        // Stretched code is reformatted before being written, as this may take several attempts.
        final boolean stretch = lineNumberOptions.contains(LineNumberOption.STRETCHED);
        final TypeDecompilationResults results;

        if (stretch) {
            sink.write(decompileStretched(resolvedType, options, lineNumberOptions));
            results = null;
        }
        else {
            results = settings.getLanguage().decompileType(resolvedType, output, options);
        }

        sink.flush();

        if (writeToFile) {
            writer.close();
        }

        if (lineNumberOptions.isEmpty() || stretch && writeToFile) {
            return;
        }

        if (writeToFile) {
            final File outputFile = ((FileOutputWriter) writer).getFile();
            final LineNumberFormatter lineFormatter = new LineNumberFormatter(
                outputFile,
                results.getLineNumberPositions(),
                lineNumberOptions
            );

            final String reformattedFile = lineFormatter.reformatFile();
            final Charset charset = settings.isUnicodeOutputEnabled() ? StandardCharsets.UTF_8
                                                                      : Charset.defaultCharset();
            Files.write(outputFile.toPath(), reformattedFile.getBytes(charset));
        }
        else {
            writer.write(stretch ? sink.toString()
                                 : addLineNumbers(sink.toString(), results, lineNumberOptions));
            writer.flush();
        }
    }

    private static String addLineNumbers(
        final String code,
        final TypeDecompilationResults results,
        final EnumSet<LineNumberOption> lineNumberOptions) throws IOException {

        return new InMemoryLineNumberFormatter(code, results.getLineNumberPositions(), lineNumberOptions).reformatFile();
    }

    /**
     * Decompiles a type with its lines at their original numbers.  If the code does not fit that
     * way, it is decompiled again with the options which make it shorter.  Merged variables are
     * then chosen method by method, but imports can only be collapsed for the whole file.
     */
    private static String decompileStretched(
        final TypeDefinition type,
        final DecompilationOptions options,
        final EnumSet<LineNumberOption> lineNumberOptions) throws IOException {

        final DecompilerSettings settings = options.getSettings();
        final boolean mergeVariables = settings.getMergeVariables();
        final boolean forceExplicitImports = settings.getForceExplicitImports();
        final Predicate<MethodDefinition> filter = settings.getMergeVariablesFilter();

        // A filter of the caller's own is left to decide.
        final MethodMerging methods = mergeVariables || filter != null ? null : new MethodMerging();

        try {
            if (methods != null) {
                settings.setMergeVariablesFilter(methods);
            }

            return shortestLayout(type, options, lineNumberOptions, methods).code;
        }
        finally {
            settings.setMergeVariables(mergeVariables);
            settings.setForceExplicitImports(forceExplicitImports);
            settings.setMergeVariablesFilter(filter);
        }
    }

    /**
     * Stretches a type, then again with shortening options for as long as one of them may help.
     * Changes the settings, which the caller restores.
     */
    private static StretchedSource shortestLayout(
        final TypeDefinition type,
        final DecompilationOptions options,
        final EnumSet<LineNumberOption> lineNumberOptions,
        final MethodMerging methods) throws IOException {

        final DecompilerSettings settings = options.getSettings();
        final boolean mergeVariables = settings.getMergeVariables();
        final boolean forceExplicitImports = settings.getForceExplicitImports();
        final StretchedSource first = stretch(type, options, lineNumberOptions);

        if (first.overflow == 0) {
            return first;
        }

        // Imports of whole packages may make a name ambiguous.
        final boolean collapseImports =
            forceExplicitImports && CollapsibleImports.areUnambiguous(first.code, type);

        if (mergeVariables && !collapseImports) {
            return first;
        }

        settings.setMergeVariables(true);
        settings.setForceExplicitImports(forceExplicitImports && !collapseImports);

        final StretchedSource merged = stretch(type, options, lineNumberOptions);
        final StretchedSource whole = merged.cost < first.cost ? merged : first;

        if (methods == null || !methods.choose(first.formatter, merged.formatter, collapseImports)) {
            return whole;
        }

        settings.setMergeVariables(false);

        final StretchedSource mixed = stretch(type, options, lineNumberOptions);

        // At the same price as merging everywhere, merging only where it helps is preferred.
        return mixed.cost < whole.cost || mixed.cost == whole.cost && whole == merged ? mixed : whole;
    }

    private static StretchedSource stretch(
        final TypeDefinition type,
        final DecompilationOptions options,
        final EnumSet<LineNumberOption> lineNumberOptions) throws IOException {

        final DecompilerSettings settings = options.getSettings();
        final StringWriter buffer = new StringWriter();
        final PlainTextOutput output = new PlainTextOutput(buffer);

        output.setUnicodeOutputEnabled(settings.isUnicodeOutputEnabled());

        final TypeDecompilationResults results = settings.getLanguage().decompileType(type, output, options);
        final AbstractLineNumberFormatter formatter = new InMemoryLineNumberFormatter(
            buffer.toString(),
            results.getLineNumberPositions(),
            lineNumberOptions
        );
        formatter.setPreferences(settings.getJavaFormattingOptions());

        final String code = formatter.reformatFile();

        return new StretchedSource(code, formatter);
    }

    private static final class StretchedSource {
        final String code;
        final AbstractLineNumberFormatter formatter;
        final int overflow;
        final long cost;

        StretchedSource(final String code, final AbstractLineNumberFormatter formatter) {
            this.code = code;
            this.formatter = formatter;
            this.overflow = formatter.getOverflow();
            this.cost = formatter.getCost();
        }
    }

    private static EnumSet<LineNumberOption> lineNumberOptions(
        final CommandLineOptions options,
        final DecompilerSettings settings) {

        final EnumSet<LineNumberOption> result = EnumSet.noneOf(LineNumberOption.class);

        // The bytecode languages have no use for reformatting.
        if (!(settings.getLanguage() instanceof JavaLanguage)) {
            return result;
        }

        if (options.getIncludeLineNumbers()) {
            result.add(LineNumberOption.LEADING_COMMENTS);
        }

        if (options.getStretchLines()) {
            result.add(LineNumberOption.STRETCHED);
        }

        return result;
    }

    private static Writer createWriter(
        final TypeDefinition type,
        final DecompilerSettings settings,
        final Map<String, OutputFile> outputFiles) throws IOException {

        final String outputDirectory = settings.getOutputDirectory();

        if (StringUtilities.isNullOrWhitespace(outputDirectory)) {
            return new OutputStreamWriter(
                System.out,
                settings.isUnicodeOutputEnabled() ? StandardCharsets.UTF_8
                                                  : Charset.defaultCharset()
            );
        }

        final String extension = settings.getLanguage().getFileExtension();
        final String packageName = type.getPackageName();
        final String directory = StringUtilities.isNullOrWhitespace(packageName)
                                 ? outputDirectory
                                 : PathHelper.combine(outputDirectory, packageName.replace('.', PathHelper.DirectorySeparator));

        String outputPath = PathHelper.combine(directory, type.getName() + extension);
        File outputFile = new File(outputPath);

        //
        // Where file names ignore case, classes such as "aa" and "Aa" name the same file.  Write the later one under
        // another name rather than over the former.
        //
        for (int i = 2; holdsAnotherType(outputFile, type, outputFiles); i++) {
            outputPath = PathHelper.combine(directory, type.getName() + '_' + i + extension);
            outputFile = new File(outputPath);

            if (!holdsAnotherType(outputFile, type, outputFiles)) {
                final String writtenPath = outputPath;

                // Logged as severe, being the least level which is shown unless verbosity is asked for.
                Logger.getLogger(DecompilerDriver.class.getName()).severe(
                    () -> String.format(
                        "File names ignore case here, so %s is written to %s.",
                        type.getInternalName(),
                        writtenPath
                    )
                );
            }
        }

        outputFiles.put(outputPath.toLowerCase(Locale.ROOT), new OutputFile(outputFile, type.getInternalName()));

        final File parentFile = outputFile.getParentFile();

        if (parentFile != null && !parentFile.exists() && !parentFile.mkdirs()) {
            throw new IllegalStateException(
                String.format(
                    "Could not create output directory for file \"%s\".",
                    outputPath
                )
            );
        }

        if (!outputFile.exists() && !outputFile.createNewFile()) {
            throw new IllegalStateException(
                String.format(
                    "Could not create output file \"%s\".",
                    outputPath
                )
            );
        }

        return new FileOutputWriter(outputFile, settings);
    }

    private static boolean holdsAnotherType(
        final File file,
        final TypeDefinition type,
        final Map<String, OutputFile> outputFiles) throws IOException {

        final OutputFile written = outputFiles.get(file.getPath().toLowerCase(Locale.ROOT));

        return written != null &&
               !written.internalName.equals(type.getInternalName()) &&
               file.exists() &&
               Files.isSameFile(file.toPath(), written.file.toPath());
    }
}

/**
 * A file written during a run, and the type it holds.
 */
final class OutputFile {
    final File file;
    final String internalName;

    OutputFile(final File file, final String internalName) {
        this.file = file;
        this.internalName = internalName;
    }
}

final class FileOutputWriter extends OutputStreamWriter {
    private final File file;

    FileOutputWriter(final File file, final DecompilerSettings settings) throws IOException {
        super(
            new FileOutputStream(file),
            settings.isUnicodeOutputEnabled() ? StandardCharsets.UTF_8
                                              : Charset.defaultCharset()
        );
        this.file = file;
    }

    /**
     * Returns the file to which 'this' is writing.
     *
     * @return the file to which 'this' is writing
     */
    public File getFile() {
        return this.file;
    }
}

final class BriefLogFormatter extends Formatter {
    private static final DateFormat format = new SimpleDateFormat("h:mm:ss");
    private static final String lineSep = System.getProperty("line.separator");

    /**
     * A Custom format implementation that is designed for brevity.
     */
    public String format(@NotNull final LogRecord record) {
        String loggerName = record.getLoggerName();

        if (loggerName == null) {
            loggerName = "root";
        }

        return format.format(new Date(record.getMillis())) +
               " [" + record.getLevel() + "] " +
               loggerName + ": " + record.getMessage() + ' ' + lineSep;
    }
}