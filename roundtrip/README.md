# Decompiler round-trip pipeline

Exercises the Procyon decompiler on open source projects, following Harrand et al.,
[*The Strengths and Behavioral Quirks of Java Bytecode Decompilers*](https://arxiv.org/abs/1908.06895).

For each project of [`projects.json`](projects.json), the pipeline:

1. clones the release tag, builds it with Maven and runs its tests (the baseline);
2. decompiles every top-level class of `target/classes` with Procyon;
3. recompiles each decompiled source on its own against the original classes,
   targeting the class file version of the original;
4. replaces the original classes with the recompiled ones and runs the tests again;
5. bisects the tests which no longer pass down to the responsible compilation units.

A compilation unit which does not recompile (or which has a method that could not be
decompiled) is a *syntactic* failure. A test which passed on the original classes and
no longer does is a *semantic* failure: the code compiles but behaves differently.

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

Useful options: `--skip-tests` (stop after recompilation), `--no-bisect`, `--jobs`,
`--jar` (decompile with another Procyon build), `--decompiler-option` (pass an option on to
the decompiler, e.g. `--decompiler-option=--merge-variables`; repeatable); see `--help`.

Results are written to `build/roundtrip/`: `report.md` for the run, and for each project
`report.json` (with the complete `javac` output of every failure), `decompiled/` sources
and `logs/`.

## Continuous integration

The `Decompiler round trip` workflow runs on every push to `master`, and on every pull request
into it as part of the `Pull request` workflow. It
builds the decompiler once, then runs two jobs per project of `projects.json`, in parallel
and without bisection: one with the default settings and one with `--merge-variables`,
`--simplify-member-references`, `--stretch-lines` and `--compiler-target 1.7`. Each job publishes its report in the job summary and as an artifact.
A job fails when its pipeline cannot complete (clone, build or baseline tests), and
when its project has a failure which is not known: a compilation unit which does not
recompile or has a method which could not be decompiled, or more regressions in a test
class than before.

## Known failures

`known-failures/<project>.json` lists, for the `default` and the `options` job, the
`units` which fail and the number of `tests` regressions of each test class. They are
bugs still to fix, not accepted behaviour: the lists are meant to shrink until they are
gone. Do not add to them to make a change pass. A job reports the entries which no
longer fail, to be removed; a job which fails prints its current state on a
`KNOWN-FAILURES` line.

After a run, `python3 roundtrip/roundtrip.py --check [projects]` does the same check
locally (repeat the `--decompiler-option`s of the run, if any).

## Adding a project

Add an entry to `projects.json` with `repo`, `ref` (a tag or branch), and optionally
`module` (sub-directory of a multi-module build), `maven_args`, `java` and `ecj`. The project must
build with Maven and run its tests with Surefire.

`ref` may also be a full commit hash, for a project without releases. `java` is the version of
the JDK which builds, tests and recompiles a project needing more than Java 8, read from
`JAVA_HOME_<version>`; the decompiler itself still runs on `JAVA_HOME`. The workflow installs
17 and 21.

For a project which cannot be built this way, such as a Gradle one, `artifact` (Maven
coordinates) replaces `repo` and `ref`: the published jar is decompiled and recompiled, and no
tests are run.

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
