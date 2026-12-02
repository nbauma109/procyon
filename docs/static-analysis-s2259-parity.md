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
