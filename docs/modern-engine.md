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
  -> modern.BlockBuilder -> modern.StackFrames -> modern.ILReader / ILFunction / StackType
  -> modern.DominanceTree / ControlFlowStructurer
  -> modern.JavaSourceEmitter
```

ASM supplies JVM class-file decoding and operand-stack dataflow; it is not a decompiler. It replaces
Cecil-derived parsing on this path. The historical ITypeLoader/Buffer interface
can still supply raw bytes to API callers; the default reader does not use it.
The legacy metadata code remains for legacy mode and diagnostic APIs.

Implemented: simple top-level classes extending Object, ordinary fields
and constructors that delegate directly to Object, primitive
integer/long/float/double arithmetic and conversions, mutable typed local
slots, ordinary field accesses, descriptor-based static/virtual/interface
calls, string literals, typed operand-stack transfers across blocks,
if/else joins, short-circuit conditions, and natural loops with a conditional
normal exit (including nesting for simple loops). Complex acyclic loop bodies
can use labeled block exits and labeled loop breaks/continues; empty jump
trampolines are collapsed before lowering. It supports canonical
NEW/DUP/INVOKESPECIAL object allocation and ECJ's DUP_X1/SWAP constructor
permutations,
static final fields backed by ConstantValue, Java 9+ StringConcatFactory recipes
(in addition to ordinary Java 8 StringBuilder calls), and integer switches with
shared labels, linear case bodies and adjacent fall-through. It supports
primitive and reference arrays, including
multidimensional allocation, loads/stores, arraylength and JVM category-one/
category-two stack permutations. Narrow integer/boolean conversions,
reference casts and comparisons, and JVM floating-point comparison rules
are implemented. The importer snapshots pending stack values before
writes or side-effecting statements to preserve evaluation order.

StackFrames uses ASM's Analyzer with JVM-specific descriptor preservation.
Each incoming stack slot is represented by a typed private temporary;
copies are parallelized by snapshots on the predecessor. Reference joins
retain equal descriptors or widen to Object (null merges into the other
reference type); no speculative narrowing cast is emitted on either edge.
Local slots use separate Java carriers for each JVM verification category;
narrow parameter values are widened to an int carrier, and reference values
are stored in Object carriers and viewed using their frame descriptor on ALOAD.
This lets compilers reuse slots for unrelated types, including arrays, without
casting on untaken paths. This is not yet a full verifier, a variable lifetime
reconstructor, or a hierarchy-aware reference merger.

This is not yet a full Java type system: generic resolution, hierarchy
analysis, general uninitialized-reference tracking, nontrivial super/this
constructor delegation, static initialization, exception regions, nested or
conditional switch cases outside the supported acyclic loop lowering,
hierarchy-sensitive stack merges, arbitrary nonlocal jumps, irreducible loops
and complex loop bodies containing additional cycles or distinct continuations
and many other instructions remain unsupported. Unsupported class structures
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
| FlowAnalysis/Dominance.cs | modern.DominanceTree, assembler.flowanalysis.ModernDominance (adapter) | Shared RPO algorithm now drives forward dominance and postdominance in the independent graph |
| IL/StackType.cs | modern.StackType | Adapted; excludes CLR native integers, managed pointers, value types; no ordinal-based merge |
| Metadata/MetadataFile.cs | modern.MetadataFile | Corresponding JVM boundary using ASM instead of System.Reflection.Metadata; not a line-by-line port |
| IL/ILReader.cs | modern.ILReader | JVM-specific importer with mutable locals, calls/fields and typed stack transfers; category-specific local carriers and frame-driven reference loads; richer reference merges and lifetime reconstruction pending |
| IL/Instructions and ILFunction | modern.ILFunction | Typed expressions, assignments, declarations, blocks, branches, loops and switches; not the full upstream instruction model |
| IL/BlockBuilder.cs, BlockContainer, ControlFlow transforms | modern.BlockBuilder, modern.ControlFlowStructurer | JVM-specific block construction, dominance-based natural loops, short-circuit conditions and postdominator joins and labeled lowering of acyclic loop bodies; general control flow and exception regions pending |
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
passing. The matrix now has a separate modern known-failure file and result path
(`compiler-matrix/modern-results.tsv`). In the focused CI job, only
`BasicControlFlow`, `StackAndArrays`, `StringConcatenation` and `IntSwitches` are enabled (javac and ECJ
targeting 8, 17, 21, with and without debug info). Add fixtures to `matrix/modern-enabled.txt` after each feature lands; use
`-PcompilerMatrixIncludeUnpromoted=true` with a filter to develop against an
unsupported fixture. `IntSwitches` exercises labeled loop exits, switch
fall-through, and slot reuse across compilers. The complex-loop lowering may
emit labeled blocks rather than idiomatic source; source quality remains a
separate acceptance criterion. To survey the whole matrix locally, omit the filter and keep `-PcompilerMatrixIncludeUnpromoted=true`
(the run is expected to fail until every case is supported). Do not
mark unsupported cases as passing or use the classic known failures to
mask modern failures. The real-world runner can target modern explicitly;
its historical comparison baseline is still classic.

Before release, require equivalent or improved correctness across the full
compiler matrix, real-world suites and relevant metadata/Java language tests,
plus a review of unsupported CLI options and diagnostic compatibility.
