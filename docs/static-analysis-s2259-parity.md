# S2259 parity: SonarCloud vs the static analyzer Gradle plugin

Scope: unchanged master `785f7491`, production sources. SonarCloud's last master analysis and the
plugin's `sonar-parity` baseline run (adapter `eb967386`, profile `sonar-way`) are for that same
revision. Neither engine reports S2259 in `src/test`. Regenerate the comparison with
`.github/scripts/sonar_rule_parity.py` (also run by the `sonar-parity` job, shown in its step summary).

## Result

| | Count |
| --- | ---: |
| SonarCloud `javabugs:S2259` | 43 |
| Plugin `java:S2259` | 38 |
| Same file and line | 3 |
| Plugin only | 35 |
| SonarCloud only | 40 |

## Root cause: two different engines under one rule number

- SonarCloud has no active `java:S2259`. It reports `javabugs:S2259` ("A NULL object should not be
  accessed", profile "Sonar way comprehensive"), the closed-source interprocedural dataflow bug
  engine. Message: "Fix this access that will throw a NullPointerException when executed".
- The plugin pins SonarJava 8.6.0.37351 and runs the legacy symbolic-execution `java:S2259`. Messages
  are "X is nullable here" and "will be thrown when invoking method". It is intraprocedural and reports
  a possibly null value, e.g. an argument passed to a null-tolerant helper and then dereferenced.
- The adapter cannot load the closed-source engine, so exact parity is not reachable. Its
  `compare-sonar-inventories.py` already treats `javabugs:S2259` as an alias of `java:S2259`.

## Classification

- Matched (3): `assembler/ir/OpCode.java:569`, `reflection/Helper.java:236`,
  `reflection/emit/OpCode.java:294`. Both flag an element access on a lookup result that can be null;
  only the messages differ.
- Plugin only (35, all "nullable here" or "will be thrown when invoking"), concentrated in
  `MetadataHelper` (9), `AstOptimizer` (5), `RedundantCastUtility` (3), `Frame` (3),
  `ControlFlowGraphBuilder` (3). Example: `MetadataHelper.java:440`, where `source` is checked with
  `VerifyArgument.notNull` and passed to the null-tolerant `isSameType(target, source)` before
  `source.isPrimitive()`. The symbolic engine infers nullability from the helper and has no model of
  the `VerifyArgument` guards. Most are probably false positives; this was confirmed only for the
  `VerifyArgument` pattern, not for every finding.
- SonarCloud only (40): receivers coming from an abstract or overridable method that some override
  implements as `return null`. Confirmed examples: `ConstructorInfo.java:38-101` (`getRawConstructor()`,
  `ConstructorBuilder` returns null) and `Type.java:568-585, 1256, 1260` (`getErasedClass()`, `NullType`
  and `BottomType` return null). Other files (`ExpressionStringBuilder`, `DebugViewWriter`,
  `LambdaCompiler`) were not individually inspected. The standalone engine does not follow virtual
  dispatch across classes.
- Location or message mismatches: none at the same line; messages always differ by engine.
- Ruled out: nullability annotations (none in the codebase), library stubs, test scope (no findings in
  tests) and rule parameters (S2259 has none).

## What would close the gap

1. Compare by rule number, not key or message (done by the script and job summary).
2. SonarCloud only: needs the closed engine, or an interprocedural "override returns null, caller
   dereferences" check in the adapter, not in Procyon.
3. Plugin only: model `VerifyArgument.notNull` as a non-null guard in the adapter. Until then treat
   plugin S2259 findings as advisory (`failOnViolation` stays false).
4. Real fix in Procyon for either group: make the contract explicit (throw or return a sentinel instead
   of `return null`, or guard at the dereference).

## General parity (all rules, same revision)

`sonar_rule_parity.py --all` prints a per-rule table (plugin, SonarCloud, same file and line); the
job summary shows it. On 785f7491: 2518 plugin findings, 4733 SonarCloud findings, 2149 on the same
line. Most rules match exactly (e.g. S3776, S1186, S131, S1172, S135, S2160). The differences have
four configuration-level causes, not engine bugs:

1. **Rule parameters.** `gradle/static-analysis.gradle` overrides the naming formats of S100, S101,
   S115, S116, S117, S119 and S3008 to fit Procyon's conventions, whereas the SonarCloud profile uses
   the defaults. This accounts for almost all of the gap: S116 (1552), S115 (821 vs 6), S100 and S101
   appear on SonarCloud only. Closing it means either setting the same formats in the SonarCloud
   quality profile or running the parity comparison without the overrides.
2. **Profile content.** Rules the plugin's `sonar-way` activates but the SonarCloud Java profile
   ("Sonar way comprehensive", 671 rules) does not: S1104 (147), S1149 (40), S9412 (19), S1874, S3008.
   Rules active only on SonarCloud and newer than the pinned SonarJava 8.6.0 (the last LGPL release; later releases have different terms, so the pin is a licensing decision, not an oversight): S9439 (48), S9435,
   S9362, S9434, S7158, S6539 (beta locally).
3. **Rule replacement.** SonarCloud's newer analyzer reports S3599 where the pinned SonarJava reports
   the deprecated S1171, on identical lines (CompilationUnit and InvokeDynamicRewriter initializers).
   Other plugin-only rules with no SonarCloud counterpart (S1854, S1068, S5164, S1206, S3077, S3011,
   S2095) were not investigated and may be further replacements or version differences.
4. **Engine.** S2259 (above); small S125 and S1452 differences (classifier versions) are not analysed.

Next steps: do not bump SonarJava (licensing). Align the quality-profile parameters, then close the
version gap with supplemental checks in the adapter, as it already does for S3398, S9438 and S8786.
Rules replaced upstream (S1171 by S3599) can be mapped by rule alias in the comparison instead of
re-implemented. Re-run this table; remaining rows should be only those marked `*`.

## Embedded JDT cleanups

The adapter (`3c008351`) runs selected JDT cleanups without an Eclipse installation.
`gradle/eclipse-cleanups.xml` enables `cleanup.array_with_curly`, which the comparison script counts
as `S9439`. The adapter reports that on `d7658621` it matched all 48 SonarCloud findings on the same
line, plus 30 zero-length creations (`new T[0]`) that `S9439` does not report.

## SonarCloud analysis mode

The figures above come from SonarCloud's Automatic Analysis. In that mode the Java analyzer runs only
rules from its own "Sonar way" list, whatever the quality profile activates, so rules such as `S1104`
and `S1149` never raise issues. The Coverage workflow now runs the scanner on compiled classes instead
(`sonar-project.properties`) once the `SONAR_TOKEN` secret exists and Automatic Analysis is turned off
in the project settings. Counts are expected to change with that switch, so take a new baseline.
