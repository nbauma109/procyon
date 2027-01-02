/*
 * CommandLineOptions.java
 *
 * Copyright (c) 2013 Mike Strobel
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

import com.beust.jcommander.IParameterValidator;
import com.beust.jcommander.IStringConverter;
import com.beust.jcommander.Parameter;
import com.beust.jcommander.ParameterException;
import com.strobel.assembler.metadata.CompilerTarget;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class CommandLineOptions {
    // JCommander binds positional arguments reflectively and may replace this list.
    @SuppressWarnings("java:S9438")
    @Parameter(description = "<type names or class/jar files>")
    private List<String> _inputs = new ArrayList<>();

    @Parameter(
        names = { "-?", "--help" },
        help = true,
        description = "Display this usage information and exit.")
    private boolean _printUsage;

    @Parameter(
        names = { "-leg", "--legacy" },
        description = "Use the classic Java decompiler instead of the experimental modern engine.")
    private boolean _legacyEngine;

    @Parameter(
        names = { "-mv", "--merge-variables" },
        description = "Merge primitive variables sharing a local slot when debug information is missing.  This " +
                      "leads to fewer declarations, but at the expense of inlining and useful naming.")
    private boolean _mergeVariables;

    @Parameter(
        names = { "-ci", "--collapse-imports" },
        description = "Collapse multiple imports from the same package into a single wildcard import.")
    private boolean _collapseImports;

    @Parameter(
        names = { "-eta", "--explicit-type-arguments" },
        description = "Always print type arguments to generic methods.")
    private boolean _forceExplicitTypeArguments;

    @Parameter(
        names = { "-ec", "--retain-explicit-casts" },
        description = "Do not remove redundant explicit casts.")
    private boolean _retainRedundantCasts;

    @Parameter(
        names = { "-fsb", "--flatten-switch-blocks" },
        description = "Drop the braces statements around switch sections when possible.")
    private boolean _flattenSwitchBlocks;

    @Parameter(
        names = { "-ss", "--show-synthetic" },
        description = "Show synthetic (compiler-generated) members.")
    private boolean _showSyntheticMembers;

    @Parameter(
        names = { "-b", "--bytecode-ast" },
        description = "Output Bytecode AST instead of Java.")
    private boolean _bytecodeAst;

    @Parameter(
        names = { "-r", "--raw-bytecode" },
        description = "Output Raw Bytecode instead of Java (to control the level of detail, see: -cp, -lv, -ta, -v).")
    private boolean _rawBytecode;

    @Parameter(
        names = { "-cp", "--constant-pool" },
        description = "Includes the constant pool when displaying raw bytecode (unnecessary with -v).")
    private boolean _showConstantPool;

    @Parameter(
        names = { "-lv", "--local-variables" },
        description = "Includes the local variable tables when displaying raw bytecode (unnecessary with -v).")
    private boolean _showLocalVariableDetails;

    @Parameter(
        names = { "-ta", "--type-attributes" },
        description = "Includes type attributes when displaying raw bytecode (unnecessary with -v).")
    private boolean _showTypeAttributes;

    @Parameter(
        names = { "-v", "--verbose" },
        description = "Includes more detailed output depending on the output language (currently only supported for raw bytecode).")
    private boolean _verbose;

    @Parameter(
        names = { "-u", "--unoptimized" },
        description = "Show unoptimized code (only in combination with -b).")
    private boolean _unoptimized;

    @Parameter(
        names = { "-ent", "--exclude-nested" },
        description = "Exclude nested types when decompiling their enclosing types.")
    private boolean _excludeNestedTypes;

    @Parameter(
        names = { "-o", "--output-directory" },
        description = "Write decompiled results to specified directory instead of the console.")
    private String _outputDirectory;

    @Parameter(
        names = { "-jar", "--jar-file" },
        description = "[DEPRECATED] Decompile all classes in the specified jar file (disables -ent and -s).")
    private String _jarFile;

    @Parameter(
        names = { "-f", "--filter" },
        converter = ClassFilterConverter.class,
        description = "Only decompile classes whose fully qualified binary name matches this Java regular expression (dots between packages, no .class suffix).")
    private Pattern _classFilter;

    public final Pattern getClassFilter() {
        return _classFilter;
    }

    public static final class ClassFilterConverter implements IStringConverter<Pattern> {
        @Override
        public Pattern convert(final String value) {
            try {
                return Pattern.compile(value);
            }
            catch (final PatternSyntaxException e) {
                throw new ParameterException("Invalid class filter regular expression: " + e.getMessage());
            }
        }
    }

    @Parameter(
	       names = { "-ln", "--with-line-numbers" },
        description = "Include line numbers in Java and raw bytecode output.")
    private boolean _includeLineNumbers;

    @Parameter(
        names = { "-sl", "--stretch-lines" },
        description = "Stretch Java lines to match original line numbers, on a best effort basis. When short of room, variables are merged in the methods where that helps, imports collapsed, and @Override annotations and optional braces dropped.")
    private boolean _stretchLines;
    
    @Parameter(
        names = { "-dl", "--debug-line-numbers" },
        description = "For debugging, show Java line numbers as inline comments (implies -ln; requires -o).")
    private boolean _showDebugLineNumbers;

    @Parameter(
        names = { "-ps", "--retain-pointless-switches" },
        description = "Do not lift the contents of switches having only a default label.")
    private boolean _retainPointlessSwitches;

    @Parameter(
        names = { "-ll", "--log-level" },
        description = "Set the level of log verbosity (0-3).  Level 0 disables logging.",
        arity = 1)
    private int _logLevel;

    @Parameter(
        names = { "-lc", "--light" },
        description = "Use a color scheme designed for consoles with light background colors.")
    private boolean _useLightColorScheme;

    @Parameter(
        names = { "--unicode" },
        description = "Enable Unicode output (printable non-ASCII characters will not be escaped).")
    private boolean _isUnicodeOutputEnabled;

    @Parameter(
        names = { "-eml", "--eager-method-loading" },
        description = "Enable eager loading of method bodies (may speed up decompilation of larger archives).")
    private boolean _isEagerMethodLoadingEnabled;

    @Parameter(
        names = { "-sm", "--simplify-member-references" },
        description = "Omit the types qualifying static field and method references where the simple name is equivalent.")
    private boolean _simplifyMemberReferences;

    @Parameter(
        names = { "--text-block-line-min" },
        description = "Specify the minimum number of line breaks before string literals are rendered as text blocks.  Default is 3; set to 0 to disable text blocks.")
    private int _textBlockLineMinimum = 3;

    @Parameter(
        names = { "--compiler-target" },
        validateWith = CompilerTargetValidator.class,
        description = "Decompile for the given language version, e.g., 1.7, 8 or 17, instead of the version of each " +
                      "class file.  Newer constructs are expanded where possible; records and enums are kept.")
    private String _compilerTargetOverride;

    @Parameter(
        names = { "-fq", "--force-qualified-references" },
        description = "Force fully qualified type and member references in Java output.")
    private boolean _forceFullyQualifiedReferences;

    @Parameter(
        names = { "--disable-foreach" },
        description = "Disable 'for each' loop transforms.")
    private boolean _disableForEachTransforms;

    @Parameter(
        names = { "--version" },
        description = "Display the decompiler version and exit.")
    private boolean _printVersion;

    @Parameter(
        names = { "--suppress-banner" },
        description = "Do not display the 'Decompiled by Procyon' banner in output.",
        hidden = true)
    private boolean _suppressBanner;

    public final List<String> getInputs() {
        return _inputs;
    }

    public final boolean isBytecodeAst() {
        return _bytecodeAst;
    }

    public final boolean isRawBytecode() {
        return _rawBytecode;
    }

    public final boolean isVerbose() {
        return _verbose;
    }

    public final boolean getShowConstantPool() {
        return _showConstantPool;
    }

    public final boolean getShowLocalVariableDetails() {
        return _showLocalVariableDetails;
    }

    public final boolean getShowTypeAttributes() {
        return _showTypeAttributes;
    }

    public final boolean getFlattenSwitchBlocks() {
        return _flattenSwitchBlocks;
    }

    public final boolean getExcludeNestedTypes() {
        return _excludeNestedTypes;
    }

    public final void setExcludeNestedTypes(final boolean excludeNestedTypes) {
        _excludeNestedTypes = excludeNestedTypes;
    }

    public final void setFlattenSwitchBlocks(final boolean flattenSwitchBlocks) {
        _flattenSwitchBlocks = flattenSwitchBlocks;
    }

    public final boolean getCollapseImports() {
        return _collapseImports;
    }

    public final void setCollapseImports(final boolean collapseImports) {
        _collapseImports = collapseImports;
    }

    public final boolean getForceExplicitTypeArguments() {
        return _forceExplicitTypeArguments;
    }

    public final void setForceExplicitTypeArguments(final boolean forceExplicitTypeArguments) {
        _forceExplicitTypeArguments = forceExplicitTypeArguments;
    }

    public boolean getRetainRedundantCasts() {
        return _retainRedundantCasts;
    }

    public void setRetainRedundantCasts(final boolean retainRedundantCasts) {
        _retainRedundantCasts = retainRedundantCasts;
    }

    public final void setRawBytecode(final boolean rawBytecode) {
        _rawBytecode = rawBytecode;
    }

    public final void setBytecodeAst(final boolean bytecodeAst) {
        _bytecodeAst = bytecodeAst;
    }

    public final boolean isUnoptimized() {
        return _unoptimized;
    }

    public final void setUnoptimized(final boolean unoptimized) {
        _unoptimized = unoptimized;
    }

    public final boolean getShowSyntheticMembers() {
        return _showSyntheticMembers;
    }

    public final void setShowSyntheticMembers(final boolean showSyntheticMembers) {
        _showSyntheticMembers = showSyntheticMembers;
    }

    public final boolean getPrintUsage() {
        return _printUsage;
    }

    public final void setPrintUsage(final boolean printUsage) {
        _printUsage = printUsage;
    }

    public final String getOutputDirectory() {
        return _outputDirectory;
    }

    public final void setOutputDirectory(final String outputDirectory) {
        _outputDirectory = outputDirectory;
    }

    public final String getJarFile() {
        return _jarFile;
    }

    public final void setJarFile(final String jarFile) {
        _jarFile = jarFile;
    }

    public final boolean getIncludeLineNumbers() {
        return _includeLineNumbers;
    }

    public final void setIncludeLineNumbers(final boolean includeLineNumbers) {
        _includeLineNumbers = includeLineNumbers;
    }

    public final boolean getStretchLines() {
        return _stretchLines;
    }

    public final void setStretchLines(final boolean stretchLines) {
        _stretchLines = stretchLines;
    }

    public final boolean getShowDebugLineNumbers() {
        return _showDebugLineNumbers;
    }

    public final void setShowDebugLineNumbers(final boolean showDebugLineNumbers) {
        _showDebugLineNumbers = showDebugLineNumbers;
    }

    public final boolean getRetainPointlessSwitches() {
        return _retainPointlessSwitches;
    }

    public final void setRetainPointlessSwitches(final boolean retainPointlessSwitches) {
        _retainPointlessSwitches = retainPointlessSwitches;
    }

    public final int getLogLevel() {
        return _logLevel;
    }

    public final void setLogLevel(final int logLevel) {
        _logLevel = logLevel;
    }

    public final boolean getUseLightColorScheme() {
        return _useLightColorScheme;
    }

    public final void setUseLightColorScheme(final boolean useLightColorScheme) {
        _useLightColorScheme = useLightColorScheme;
    }

    public final boolean isUnicodeOutputEnabled() {
        return _isUnicodeOutputEnabled;
    }

    public final void setUnicodeOutputEnabled(final boolean unicodeOutputEnabled) {
        _isUnicodeOutputEnabled = unicodeOutputEnabled;
    }

    public final boolean getLegacyEngine() {
        return _legacyEngine;
    }

    public final boolean getMergeVariables() {
        return _mergeVariables;
    }

    public final void setMergeVariables(final boolean mergeVariables) {
        _mergeVariables = mergeVariables;
    }

    public final boolean isEagerMethodLoadingEnabled() {
        return _isEagerMethodLoadingEnabled;
    }

    public final void setEagerMethodLoadingEnabled(final boolean isEagerMethodLoadingEnabled) {
        _isEagerMethodLoadingEnabled = isEagerMethodLoadingEnabled;
    }

    public final boolean getSimplifyMemberReferences() {
        return _simplifyMemberReferences;
    }

    public final void setSimplifyMemberReferences(final boolean simplifyMemberReferences) {
        _simplifyMemberReferences = simplifyMemberReferences;
    }

    public boolean getForceFullyQualifiedReferences() {
        return _forceFullyQualifiedReferences;
    }

    public void setForceFullyQualifiedReferences(final boolean forceFullyQualifiedReferences) {
        _forceFullyQualifiedReferences = forceFullyQualifiedReferences;
    }

    public final boolean getDisableForEachTransforms() {
        return _disableForEachTransforms;
    }

    public final void setDisableForEachTransforms(final boolean disableForEachTransforms) {
        _disableForEachTransforms = disableForEachTransforms;
    }

    public final boolean getPrintVersion() {
        return _printVersion;
    }

    public final void setPrintVersion(final boolean printVersion) {
        _printVersion = printVersion;
    }

    public final boolean getSuppressBanner() {
        return _suppressBanner;
    }

    public final void setSuppressBanner(final boolean suppressBanner) {
        _suppressBanner = suppressBanner;
    }

    public final int getTextBlockLineMinimum() {
        return _textBlockLineMinimum;
    }

    public final void setTextBlockLineMinimum(final int textBlockLineMinimum) {
        _textBlockLineMinimum = textBlockLineMinimum;
    }

    public final CompilerTarget getCompilerTargetOverride() {
        if (_compilerTargetOverride != null) {
            return CompilerTarget.lookup(_compilerTargetOverride);
        }
        return null;
    }

    public final void setCompilerTargetOverride(final String compilerTargetOverride) {
        _compilerTargetOverride = compilerTargetOverride;
    }

    public final void setCompilerTargetOverride(final CompilerTarget compilerTargetOverride) {
        _compilerTargetOverride = compilerTargetOverride != null ? compilerTargetOverride.name : null;
    }

    /** The files written so far by the run which these options configure, by their paths in lower case. */
    private final Map<String, OutputFile> _outputFiles = new HashMap<>();

    Map<String, OutputFile> getOutputFiles() {
        return _outputFiles;
    }

    public static final class CompilerTargetValidator implements IParameterValidator {
        @Override
        public void validate(final String name, final String value) {
            if (CompilerTarget.lookup(value) == null) {
                throw new ParameterException(
                    String.format(
                        "Unknown value \"%s\" for %s; expected a Java version from %s to %s.",
                        value,
                        name,
                        CompilerTarget.MIN().name,
                        CompilerTarget.MAX().name
                    )
                );
            }
        }
    }
}
