# Modern engine migration (draft; not release-ready)

The goal is a Java/JVM adaptation of modern ICSharpCode.Decompiler, not a
dependency on its .NET binaries. The classic Procyon engine remains intact.
The new Java engine goes directly from independent class-file metadata to a
typed intermediate representation and Java source. It never falls back to
the classic decompiler when a class is unsupported.

## Selection

```sh
java -jar procyon-decompiler.jar Example.class         # modern (default)
java -jar procyon-decompiler.jar -leg Example.class    # legacy
java -jar procyon-decompiler.jar --legacy Example.class
```

Library entry point: `Decompiler.decompile(name, output)` defaults to
modern; pass `DecompilerSettings.legacyDefaults()` for classic. Raw bytecode
and bytecode-AST listing modes still use the existing diagnostic pipeline.
APIs accepting the classic `TypeDefinition` or returning classic AST types
are retained for compatibility, not part of the new engine. Most classic
formatting and reconstruction options are not implemented in the modern
emitter yet.

## Independent metadata and code path

```
Class bytes (file, classpath, custom loader, JAR entry)
  -> modern.MetadataFile (ASM ClassReader/ClassNode, version 9.11.1)
  -> modern.ILReader -> modern.ILFunction / StackType
  -> modern.JavaSourceEmitter
```

ASM is solely a JVM class-file decoder; it is not a decompiler. It replaces
Cecil-derived parsing on this path. The historical ITypeLoader/Buffer interface
can still supply raw bytes to API callers; the default reader does not use it.
The legacy metadata code remains for legacy mode and diagnostic APIs.

Implemented: simple top-level classes extending Object with no fields,
trivial constructors, primitive integer/long/float/double arithmetic,
reference parameter identity, simple forward integer conditional with two
value-returning successors, and void returns. Unsupported class structures
or bytecode fail explicitly; the API does not emit a partial class and the
CLI reports failure (nonzero exit code). The modern JAR reader processes
ordinary class entries; multi-release overrides and module metadata are
not supported. This is intentionally a small independent working vertical
slice, **not an equivalent replacement for the existing decompiler yet**.

## Upstream baseline and correspondence

Upstream: [icsharpcode/ILSpy](https://github.com/icsharpcode/ILSpy),
commit [450002b1bfea38399c278dfdef2739b0a38895f9](https://github.com/icsharpcode/ILSpy/commit/450002b1bfea38399c278dfdef2739b0a38895f9),
the master revision inspected on 2026-12-31.

| Upstream path under ICSharpCode.Decompiler | JVM implementation | Status |
| --- | --- | --- |
| FlowAnalysis/Dominance.cs | assembler.flowanalysis.ModernDominance | Existing adaptation; not yet connected to the independent block importer |
| IL/StackType.cs | modern.StackType | Adapted; excludes CLR native integers, managed pointers, value types; no ordinal-based merge |
| Metadata/MetadataFile.cs | modern.MetadataFile | Corresponding JVM boundary using ASM instead of System.Reflection.Metadata; not a line-by-line port |
| IL/ILReader.cs | modern.ILReader | Initial JVM-specific importer, with only straight-line and two terminal successor blocks |
| IL/Instructions and ILFunction | modern.ILFunction | Initial expression IR, not the full upstream instruction model |
| IL/BlockBuilder.cs, BlockContainer, ControlFlow transforms | — | Next: general CFG, stack joins, locals, dominance, loops, exceptions |
| TypeSystem, metadata modules, overload resolution | — | Next: semantic JVM type model, linkage, generics |
| CSharp reconstruction | modern.JavaSourceEmitter | JVM-specific initial source lowering; full Java reconstruction planned |

The old metadata classes have Mono.Cecil ancestry, not a dependency on a Mono.Cecil
.NET binary. Never delete existing copyright notices in the classic implementation.
The ASM BSD license is reproduced in the executable distribution.

### Carry upstream improvements forward

Keep the upstream commit above pinned. On each upgrade, fetch the upstream repo
and inspect the changes from the previous pin to the candidate commit:

```sh
git -C /path/to/ILSpy diff OLD_PIN NEW_PIN -- ICSharpCode.Decompiler/IL ICSharpCode.Decompiler/FlowAnalysis ICSharpCode.Decompiler/TypeSystem ICSharpCode.Decompiler/Metadata
```

Group changes by the correspondence table. Mechanical generic algorithm and
IR changes are candidates for assisted translation; CLR-specific instructions,
metadata semantics and C# reconstruction require JVM-specific adaptation.
Record the upstream SHA, path, intentional differences, retained license and
a focused regression test for each port. Do not silently advance the recorded
pin before all affected implemented components are reviewed. Keep JVM-specific
modules separate so unrelated upstream changes need not be retranslated.

## Progressive testing

The historical tests explicitly use the classic engine (including the existing
compiler matrix and real-world round trip). The migration PR's
`feature/modern-ilspy-engine` CI skips the heavy classic jobs by default, while
normal PRs still use their existing checks. Set repository variable
`PROCYON_RUN_LEGACY_CI=true` to re-enable them for the migration branch.

```sh
./gradlew :Procyon.CompilerTools:modernEngineTest :Procyon.Decompiler:modernEngineTest
./gradlew :Procyon.CompilerTools:modernEngineTest --tests '*ModernEngineTests'
./gradlew :Procyon.CompilerTools:test :Procyon.Decompiler:test
./gradlew :Procyon.CompilerTools:compilerMatrixTest -PcompilerMatrixJava=/path/to/jdk25/bin/java -PcompilerMatrixEngine=MODERN -PcompilerMatrixFilter=<fixture-filter>
python3 roundtrip/roundtrip.py --engine modern --jar /path/to/procyon-decompiler.jar <project>
```

Add or migrate fixtures to the dedicated modern tests only after their feature
works end-to-end. Use semantic round trips (compile, decompile, recompile,
compare results) and explicit failure tests until the feature is supported.
Retain existing legacy tests as an oracle, never mark unsupported fixtures as
passing. The matrix and real-world runner can target modern explicitly, but
their existing failure baselines are for classic; do not compare or overwrite
those baselines with modern results.

Before release, require equivalent or improved correctness across the full
compiler matrix, real-world suites and relevant metadata/Java language tests,
plus a review of unsupported CLI options and diagnostic compatibility.
