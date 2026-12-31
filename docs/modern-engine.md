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

Implemented: non-generic classes and interfaces, including named static
member classes (recursively reconstructed from InnerClasses and companion class
bytes), abstract and default methods, extends/implements clauses, declared
throws, ordinary fields and constructors that delegate directly to a no-argument
superclass constructor. A sole empty constructor is omitted only when the class
would receive the same default constructor; visibility and throws declarations
are otherwise retained. Member names use class-file metadata rather than
splitting binary names on dollar signs. File, custom-loader/classpath and JAR
entry paths can supply companion bytes; missing members fail explicitly.
Direct requests for static member classes return declaration fragments, not
standalone compilation units. Whole-JAR output places selected members inside
their enclosing declaration rather than writing duplicate source files.
Other implemented features include primitive
integer/long/float/double arithmetic and conversions, mutable typed local
slots, ordinary field accesses, descriptor-based static/virtual/interface
calls, string and reference/array class literals, typed operand-stack transfers across blocks,
standard LambdaMetafactory call sites (lambdas and constructor/static/virtual/
interface method references), including descriptor-directed reference casts,
boxing/unboxing and primitive widening. Captures are snapshotted at creation
and bound receivers are checked for null at creation, not invocation. Only
synthetic helpers actually referenced by accepted LambdaMetafactory sites are
retained and renamed to avoid javac-generated name collisions. Exact ECJ
static super-reference shims are converted into private instance helpers;
direct superclass dispatch and private instance dispatch are supported.
Concrete parameterized method signature types (including wildcards), and
varargs declarations are emitted from metadata; not yet type-variable or
generic class reconstruction. The engine may emit raw functional interface
casts and retained implementation helpers rather than pretty method references,
but the generated code is executable and recompiled by the matrix.
Other supported features include
if/else joins, short-circuit conditions, and natural loops with a conditional
normal exit (including nesting for simple loops). Complex acyclic loop bodies
can use labeled block exits and labeled loop breaks/continues; empty jump
trampolines are collapsed before lowering. The same forward-region lowering
now supports acyclic methods with conditional switch cases, including ECJ
string hash switches with collisions and default jumps. Simple static
initializers with a single trailing return are lowered to Java static blocks.
A single contiguous typed exception-table range with one catch can be
structured without moving unprotected instructions into the try; the handler
entry receives the actual caught value through its typed stack slot. Normal
continuations, separate return paths and explicit throws are supported. It supports canonical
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

This is not yet a full Java type system: general generic resolution and type-variable signatures, hierarchy
analysis, non-static member/local/anonymous classes and captured instances,
records, enums, sealed types, annotation reconstruction, altMetafactory
(intersection/serializable lambdas), private Java 8 interface lambda helpers, general
uninitialized-reference tracking, nontrivial super/this
constructor delegation, general static initialization (including blank final
fields), multiple/overlapping/nested exception regions, finally, handler
re-entry, hierarchy-aware throw typing, nested or conditional switch cases outside the
supported acyclic region lowering, source-level string switch reconstruction,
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
| IL/BlockBuilder.cs, BlockContainer, ControlFlow transforms | modern.BlockBuilder, modern.ControlFlowStructurer, modern.ExceptionRegionStructurer | JVM-specific block construction, dominance-based natural loops, short-circuit conditions and postdominator joins, labeled lowering of acyclic regions and a contiguous typed catch; general control flow and exception regions pending |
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

## Progressive testing: one regression suite, two engines

The historical Java-source API and CLI tests share the same fixtures, assertions
and tasks. Their test-only selector is `-PtestEngine=LEGACY|MODERN` (legacy by
default). This does not change application dispatch. Unsupported modern inputs
are real test failures, not skips or silent classic fallbacks. The CLI tests
invoke the same command implementation with a returned status instead of
exiting the JUnit worker. Tests of classic AST/metadata internals remain tests
of those APIs, and raw bytecode/bytecode-AST listing modes still use the
classic diagnostic pipeline: their passes do not establish modern Java
decompilation parity.

Run the same historical test tasks under either engine:

```sh
./gradlew test -PtestEngine=LEGACY
./gradlew test -PtestEngine=MODERN
./gradlew :Procyon.CompilerTools:test -PtestEngine=MODERN --tests '*GeneratedClassRoundTripTests'
./gradlew :Procyon.CompilerTools:modernSyntaxTest -PtestEngine=MODERN -PmodernJavaExecutable=/path/to/jdk21/bin/java
./gradlew :Procyon.CompilerTools:compilerMatrixTest -PtestEngine=MODERN -PcompilerMatrixJava=/path/to/jdk25/bin/java
python3 roundtrip/roundtrip.py --engine modern --jar /path/to/procyon-decompiler.jar <project>
```

The full modern runs are expected to fail until parity. In particular, the
compiler matrix now defaults to all fixtures for either engine; use
`-PcompilerMatrixIncludeUnpromoted=false` only for the promoted CI slice.
The previous `-PcompilerMatrixEngine=MODERN` option still works and overrides
the common selector for that task. Its known-failure file and result TSV
remain independent of classic; never copy legacy known failures to modern.
The modern-only implementation/dispatch tests are supplemental:
`./gradlew :Procyon.CompilerTools:modernEngineTest :Procyon.Decompiler:modernEngineTest`.

On the migration branch, heavy classic CI jobs remain disabled unless
`PROCYON_RUN_LEGACY_CI=true`. The modern CI job runs supplemental tests,
selected **unchanged historical tests** using the normal test task (including
the two-consecutive-loops ECJ regression, the stripped initializer regression,
both ECJ switch default regressions from #227, four existing
concatenation cases, two existing nested-class constructor visibility/default
constructor regressions, the wiki CLI JAR regression and thirteen
`GenericRecompilationTest` cases on JDK 21), and the promoted compiler-matrix slice:
`BasicControlFlow`, `StackAndArrays`, `StringConcatenation`, `IntSwitches`,
`StringSwitches`, and `MethodReferences`
on javac and ECJ targeting 8, 17 and 21 with both debug modes.
Promote an existing regression by adding its method filter to the same CI job
or its fixture name to `matrix/modern-enabled.txt`, not by copying or
weakening assertions. In particular, the original regressions for closed
issues #206, #207, #219, #220 and #221 remain mandatory for modern too.

Before release, require equivalent or improved correctness across the full
compiler matrix, real-world suites and relevant metadata/Java language tests,
plus a review of unsupported CLI options and diagnostic compatibility.
