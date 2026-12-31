# Modern engine migration (draft)

The goal is a Java/JVM adaptation of modern ICSharpCode.Decompiler, with the
classic Procyon engine retained and new components selected by default as
they are validated. This is **an incremental migration, not a complete new
engine yet**. The first slice changes dominance analysis only.

## Selecting an engine

The default is `DecompilerEngine.MODERN`. The modern path currently shares
the class-file reader, type model, bytecode AST, optimizer and Java output
pipeline with the classic engine. Use `--legacy-engine` (alias `--legacy`)
to select the classic path. Library callers can select it per request:

```java
final DecompilerSettings settings = DecompilerSettings.javaDefaults();
settings.setEngine(DecompilerEngine.LEGACY);
```

The raw bytecode disassembler is unaffected; its metadata layer is shared.
The engine selection is propagated to bytecode AST construction, subroutine
and finally processing, loop/condition reconstruction and bytecode-AST output.

## Upstream baseline and correspondence

Upstream: [icsharpcode/ILSpy](https://github.com/icsharpcode/ILSpy),
commit [450002b1bfea38399c278dfdef2739b0a38895f9](https://github.com/icsharpcode/ILSpy/commit/450002b1bfea38399c278dfdef2739b0a38895f9),
the master revision inspected on 2026-12-31.

| Upstream | Procyon | Status |
| --- | --- | --- |
| [FlowAnalysis/Dominance.cs](https://github.com/icsharpcode/ILSpy/blob/450002b1bfea38399c278dfdef2739b0a38895f9/ICSharpCode.Decompiler/FlowAnalysis/Dominance.cs), ComputeDominance/FindCommonDominator | `assembler.flowanalysis.ModernDominance` | Adapted; iterative DFS, local work state, JVM edges, stable child ordering |
| FlowAnalysis/Dominance.cs, MarkNodesWithReachableExits | — | Not ported; requires modern structural transforms |
| IL/ILReader.cs, BlockBuilder.cs, ILFunction and instruction types | — | Planned |
| FlowAnalysis dataflow and IL/ControlFlow transformations | — | Planned |
| TypeSystem and Metadata | — | Planned: JVM-specific semantic type model and class-file adapter |
| CSharp reconstruction | — | Planned: reuse Java-specific reconstruction where appropriate |

ILSpy's modern engine no longer uses Mono.Cecil. Procyon does not currently
depend on the .NET Mono.Cecil binary; its existing Java metadata implementation
has Cecil ancestry. The intended migration replaces those derived abstractions
where appropriate in the modern path, not their copyright notices or the
legacy engine. No CLR metadata reader is introduced.

Subsequent ports should record their upstream commit, source path, adapted
symbols, intentional JVM-specific differences, licenses and tests. Preserve
existing copyright notices.

## Validation

Use the usual test task plus the existing compiler matrix. The matrix can
be run against either engine using the same fixtures and known-failure manifest:

```sh
./gradlew :Procyon.CompilerTools:compilerMatrixTest -PcompilerMatrixJava=/path/to/jdk25/bin/java -PcompilerMatrixEngine=MODERN
./gradlew :Procyon.CompilerTools:compilerMatrixTest -PcompilerMatrixJava=/path/to/jdk25/bin/java -PcompilerMatrixEngine=LEGACY
```

Run separately and retain each results.tsv before the next run. CI still
runs the default pipeline; a dedicated two-engine CI matrix and separate
known failures will be needed as their behavior diverges.

Before marking the full modern engine ready, migrate the JVM reader/typed IR,
dataflow, structural transforms, semantic resolution and source lowering,
then require semantic round trips and no regressions against the compiler
matrix and existing real-world round-trip suites. Do not equate the current
first slice with the completed replacement.
