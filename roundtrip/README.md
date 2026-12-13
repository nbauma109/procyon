# Decompiler round-trip pipeline

Exercises the Procyon decompiler on open source projects, following Harrand et al.,
[*The Strengths and Behavioral Quirks of Java Bytecode Decompilers*](https://arxiv.org/abs/1908.06895).

For each project of [`projects.json`](projects.json), the pipeline:

1. clones the release tag, builds it with Maven or Gradle and runs its tests (the baseline);
2. decompiles every top-level class of `target/classes` with Procyon;
3. recompiles all the decompiled sources together, against the dependencies only,
   targeting the newest class file version of the originals;
4. replaces the original classes with the recompiled ones, builds the tests again
   against them and runs the whole suite.

**Nothing is tolerated.** No class is left out and no original class stands in for a
decompiled one. Every test which passes on the original classes has to pass: while a
project does not compile, its suite counts as entirely failing. A test which fails or is
skipped on the original classes is skipped here too.

A test which fails only on a pull request is run again, up to twice, and counts as flaky,
not as failing, if it then passes. A test which is flaky too often is skipped by hand,
with a pull request upstream to fix it.

## Running

Requirements: Python 3.8+, Git, Maven and a JDK 8 (`JAVA_HOME`), plus the JDKs which projects name. The pipeline builds and
runs third-party code, and needs network access to GitHub and Maven Central.

```sh
./gradlew :Procyon.Decompiler:jar
python3 roundtrip/roundtrip.py                      # all projects
python3 roundtrip/roundtrip.py commons-codec jsoup  # some of them
```

The test runs following the baseline time out after three times its duration plus two
minutes (at most `--test-timeout`), as a decompiler bug can make a test loop forever.

Useful options: `--skip-tests` (stop after recompilation),
`--jar` (decompile with another Procyon build), `--decompiler-option` (pass an option on to
the decompiler, e.g. `--decompiler-option=--merge-variables`; repeatable); see `--help`.

The `Without errors` column of a report counts the units for which `javac` reports no error.
It writes no class at all while any unit has one, so no test runs before they all compile.

Results are written to `build/roundtrip/`: `report.md` for the run, and for each project
`report.json` (with the complete `javac` output of every failure), `decompiled/` sources
and `logs/`.

## Continuous integration

The `Decompiler round trip` workflow runs on every push to `master`, and on every pull request
into it as part of the `Pull request` workflow. It
builds the decompiler once, then runs two jobs per project of `projects.json`, in parallel:
one with the default settings and one with `--merge-variables`,
`--simplify-member-references`, `--stretch-lines` and `--compiler-target 1.7`. Each job publishes its report in the job summary and as an artifact.
**The target is no error at all.** Errors are counted one by one: each `javac` error, each
method which could not be decompiled, and each test which does not pass. Nothing is
tolerated or hidden, but a pull request is judged by what it changes, as with Codecov and
SonarCloud: the `differential report` job compares the errors of each class and each
test with those of its base branch, posts the comparison as a comment on the pull request,
and fails if the pull request adds any, also to a class which already fails. A job of a project itself only fails when its pipeline cannot complete
(clone, build or baseline tests).

- Whatever a pull request shows and its base branch did not is new, also when a fix only
  let it come to light, such as errors behind an unresolved symbol. A suite which runs for
  the first time adds nothing: its tests did not pass before either.
- A suite which did not run on the base branch is as bad as it can be, so no test counts as
  new against it.
- `javac` is told to keep checking types and control flow after errors, so that as many
  as possible are reported at once. It still reports nothing that follows from an
  unresolved symbol.
- A missing result, on either side, fails the report.

The last step of each job lists its issues, and `python3 roundtrip/roundtrip.py --check
[projects]` does the same locally after a run.

## Adding a project

Add an entry to `projects.json` with `repo`, `ref` (a tag or branch), and optionally
`module` (sub-directory of a multi-module build), `maven_args`, `java` and `ecj`. The project must
build with Maven and run its tests with Surefire.

`ref` may also be a full commit hash, for a project without releases. `java` is the version of
the JDK which builds, tests and recompiles a project needing more than Java 8, read from
`JAVA_HOME_<version>`; the decompiler itself still runs on `JAVA_HOME`. The workflow installs
17 and 21.

A project built with Gradle sets `"build": "gradle"`; its own wrapper builds and tests it,
`module` naming the Gradle project. Its tests run under `xvfb-run` when there is one, which
a Swing library needs. Every project has to run its test suite: a published jar alone is
not enough.

`ecj` is a version of the Eclipse compiler (`org.eclipse.jdt:ecj`): the classes of `src/main/java`
are compiled again with it after the Maven build, and the baseline runs on those.

Several entries exist to give the decompiler bytecode which a current `javac` does not produce by
default: a release targeting Java 1.3 (`commons-lang2`), classes
without debug information (`-nodebug`) and classes compiled by ECJ (`-ecj`).

## Testing the pipeline itself

```sh
python3 -m unittest discover -s roundtrip
```

### Bytecode emitter replay

The CompilerTools unit suite also regenerates eligible methods from the Java 8
runtime archive and a small set of standard-library classes with Procyon's
Reflection emitter. It reparses the generated class bytes, compares method
descriptors and normalized instructions (including symbolic branch targets),
and loads the classes with JVM verification enabled. Selected trusted
standard-library methods are also compared on deterministic input values.

The current replay subset supports static methods with primitive signatures,
numeric constants, local variables, arithmetic and branches. Unsupported
signatures, operands and exception handlers are counted by reason; a verification
failure or mismatch in an eligible method fails the test.

To scan additional archives without running their methods or test suites:

```sh
PROCYON_REPLAY_JARS=/absolute/path/to/library.jar ./gradlew :Procyon.CompilerTools:test --tests '*BytecodeReplayTests'
```

On CI, the job aggregating the coverage replays methods of the round-trip projects this way.

Multiple archives can be separated by the platform path separator. Generated
class bytes are kept in memory. Only the fixed standard-library subset is
invoked for behavioral comparisons; the methods of additional archives are never
invoked, but their classes are loadable: the archives are on the class path of the
tests, which resolve the receivers of instance methods through it, so they must be
loadable by the JVM running the tests.
