#!/usr/bin/env python3
"""Decompile / recompile / unit-test round trip over open source Java projects.

Follows the methodology of Harrand et al., "The Strengths and Behavioral Quirks
of Java Bytecode Decompilers" (https://arxiv.org/abs/1908.06895):

  1. build a project and run its tests on the original classes (baseline);
  2. decompile every top-level class with Procyon;
  3. recompile each decompiled source on its own against the original classes;
  4. swap the recompiled classes into the build and run the tests again;
  5. bisect new test failures down to the responsible class files.

Only the Python standard library is used.
"""

import argparse
import concurrent.futures
import glob
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DECOMPILE_FAILURE_MARKER = "This method could not be decompiled"

# Build plugins that check the sources or the packaging; none of them affects the
# behaviour of the tests, and several of them reject old releases or swapped classes.
MAVEN_SKIPS = [
    "-Danimal.sniffer.skip=true",
    "-Dcheckstyle.skip=true",
    "-Dcyclonedx.skip=true",
    "-Denforcer.skip=true",
    "-Djacoco.skip=true",
    "-Djapicmp.skip=true",
    "-Dmaven.javadoc.skip=true",
    "-Dpmd.skip=true",
    "-Drat.skip=true",
    "-Dspotbugs.skip=true",
    "-Dspotless.check.skip=true",
    "-Dspdx.skip=true",
]


class PipelineError(Exception):
    pass


def run(command, cwd=None, log=None, timeout=None, env=None):
    """Runs a command, returning (exit code, combined output). A timeout yields code -1.

    The command gets its own process group so that a timeout also stops the processes
    it forked, such as the test JVM started by Maven.
    """
    process = subprocess.Popen(command, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                               start_new_session=True, env=env)
    try:
        output = process.communicate(timeout=timeout)[0]
        code = process.returncode
    except subprocess.TimeoutExpired:
        kill_group(process)
        output = process.communicate()[0] + b"\n*** timed out ***\n"
        code = -1
    except BaseException:
        kill_group(process)
        raise
    output = output.decode("utf-8", "replace")
    if log:
        with open(log, "w", encoding="utf-8") as stream:
            stream.write(" ".join(command) + "\n" + output)
    return code, output


def failure_lines(output, limit=40):
    """The lines of a Maven log which tell why it failed, for the log of a CI job."""
    lines = output.splitlines()
    errors = [line for line in lines if line.startswith("[ERROR]")]
    return "\n".join(errors[:limit] if errors else lines[-limit:])


def jdk_home(version):
    """The JDK of the given version, as named by the environment of GitHub's setup-java action."""
    for name in ("JAVA_HOME_%s_X64" % version, "JAVA_HOME_%s" % version):
        if os.environ.get(name):
            return os.environ[name]
    raise PipelineError("set JAVA_HOME_%s to a JDK %s" % (version, version))


def read_json(path):
    """Returns the parsed content of a JSON file, or None if it is missing or invalid."""
    try:
        with open(path, encoding="utf-8") as stream:
            return json.load(stream)
    except (OSError, ValueError):
        return None


def kill_group(process):
    if hasattr(os, "killpg"):
        try:
            os.killpg(process.pid, signal.SIGKILL)
            return
        except ProcessLookupError:
            return
    process.kill()


# --------------------------------------------------------------------------- class files

def list_classes(classes_dir):
    """Returns the relative paths (with '/' separators) of all class files."""
    result = []
    for directory, _, files in os.walk(classes_dir):
        for name in files:
            if name.endswith(".class"):
                relative = os.path.relpath(os.path.join(directory, name), classes_dir)
                result.append(relative.replace(os.sep, "/"))
    return sorted(result)


def group_units(class_files):
    """Groups class files by compilation unit: {'a/B': ['a/B.class', 'a/B$C.class']}.

    A name containing '$' belongs to the longest existing prefix that ends before a '$',
    so a top-level class whose own name contains '$' keeps its identity.
    """
    names = {path[:-len(".class")] for path in class_files
             if not path.startswith("META-INF/")}  # multi-release variants stay as built
    units = {}
    for name in sorted(names):
        slash = name.rfind("/")
        owner = name
        position = name.find("$", slash + 2)
        while position >= 0:
            if name[:position] in names:
                owner = name[:position]
                break
            position = name.find("$", position + 1)
        units.setdefault(owner, []).append(name + ".class")
    for special in ("module-info", "package-info"):
        for unit in [u for u in units if u.rsplit("/", 1)[-1] == special]:
            del units[unit]
    return units


def class_major_version(path):
    with open(path, "rb") as stream:
        header = stream.read(8)
    if len(header) < 8 or header[:4] != b"\xca\xfe\xba\xbe":
        raise PipelineError("not a class file: " + path)
    return int.from_bytes(header[6:8], "big")


def release_for(major):
    """javac -source/-target value matching a class file major version."""
    version = major - 44
    return "1.%d" % version if version <= 8 else str(version)


def overlay(original_dir, mixed_dir, units, compiled_dirs):
    """Writes into mixed_dir a copy of original_dir with the given units replaced."""
    if os.path.exists(mixed_dir):
        shutil.rmtree(mixed_dir)
    shutil.copytree(original_dir, mixed_dir)
    for unit, source_dir in compiled_dirs.items():
        for relative in units[unit]:
            os.remove(os.path.join(mixed_dir, relative))
        shutil.copytree(source_dir, mixed_dir, dirs_exist_ok=True)


# --------------------------------------------------------------------------- javac errors

JAVAC_ERROR = re.compile(r"^(?P<file>.+?\.java):(?P<line>\d+): error: (?P<message>.*)$", re.MULTILINE)


def classify_javac_output(output):
    """Returns (first error line, category). Names and numbers are abstracted in the category."""
    match = JAVAC_ERROR.search(output)
    if not match:
        text = output.strip().splitlines()
        first = text[0] if text else "no output"
        return first, "other"
    message = match.group("message").strip()
    category = re.sub(r"\d+", "N", message)
    category = re.sub(r"(incompatible types|reference to .* is ambiguous|cannot be applied).*", r"\1", category)
    category = re.sub(r"(variable|class|method|constructor|symbol) [\w$.<>\[\](), ]+? (is already|has private|might)",
                      r"\1 X \2", category)
    return "%s:%s: %s" % (os.path.basename(match.group("file")), match.group("line"), message), category


# --------------------------------------------------------------------------- test reports

def parse_surefire_reports(directory):
    """Returns {'pkg.Class#method': 'passed' | 'failed' | 'skipped'} from surefire XML files."""
    results = {}
    for path in sorted(glob.glob(os.path.join(directory, "TEST-*.xml"))):
        try:
            tree = ElementTree.parse(path)
        except ElementTree.ParseError:
            continue
        for case in tree.getroot().iter("testcase"):
            key = "%s#%s" % (case.get("classname", ""), case.get("name", ""))
            if case.find("failure") is not None or case.find("error") is not None:
                status = "failed"
            elif case.find("skipped") is not None:
                status = "skipped"
            else:
                status = "passed"
            # Parameterized tests can repeat a name; one failure is enough to fail it.
            if results.get(key) != "failed":
                results[key] = status
    return results


def regressions(baseline, current):
    """Tests which passed on the original classes but did not pass (or did not run) now."""
    return sorted(test for test, status in baseline.items()
                  if status == "passed" and current.get(test) != "passed")


def test_filter(tests):
    """Surefire -Dtest value selecting the classes of the given tests."""
    classes = set()
    for test in tests:
        name = test.split("#", 1)[0].split("$", 1)[0]
        if name:
            classes.add(name)
    return ",".join(sorted(classes))


def adapted_timeout(baseline_seconds, limit):
    """Timeout of the test runs which follow a baseline of the given duration."""
    return min(limit, int(3 * baseline_seconds) + 120)


# --------------------------------------------------------------------------- bisection

def find_culprits(candidates, fails, limit=20):
    """Delta debugging: returns units which, when swapped in, make the tests fail.

    fails(units) tells whether the failure reproduces with exactly those units replaced.
    Culprits are removed one at a time until the failure disappears.
    """
    remaining = list(candidates)
    culprits = []
    while remaining and len(culprits) < limit and fails(remaining):
        suspects = list(remaining)
        while len(suspects) > 1:
            half = suspects[:len(suspects) // 2]
            other = suspects[len(suspects) // 2:]
            if fails(half):
                suspects = half
            elif fails(other):
                suspects = other
            else:
                break  # the failure needs units from both halves
        culprits.append(suspects[0] if len(suspects) == 1 else " + ".join(suspects))
        remaining = [unit for unit in remaining if unit not in suspects]
    return culprits


# --------------------------------------------------------------------------- project pipeline

class Project:
    def __init__(self, name, config, options):
        self.name = name
        self.config = config
        self.options = options
        self.work = os.path.join(options.work_dir, name)
        self.source = os.path.join(self.work, "src")
        self.module = os.path.join(self.source, config.get("module", ""))
        self.logs = os.path.join(self.work, "logs")
        self.classes = os.path.join(self.module, "target", "classes")
        self.original = os.path.join(self.work, "original-classes")
        self.reports = os.path.join(self.module, "target", "surefire-reports")
        self.timeout = options.test_timeout
        self.javac = options.javac
        self.build_java = options.java  # runs ECJ: the JDK of the project, unlike the decompiler's
        self.environment = None  # of Maven, when the project needs another JDK

    def use_configured_jdk(self):
        """Builds, tests and recompiles with the project's JDK; the decompiler keeps its own."""
        if "java" in self.config:
            home = jdk_home(self.config["java"])
            self.javac = os.path.join(home, "bin", "javac")
            self.build_java = os.path.join(home, "bin", "java")
            self.environment = dict(os.environ, JAVA_HOME=home)

    def log(self, name):
        return os.path.join(self.logs, name + ".log")

    def step(self, message):
        print("[%s] %s" % (self.name, message), flush=True)

    def maven(self, goals, log, timeout=None, cwd=None):
        command = [self.options.maven, "-B", "-ntp"] + MAVEN_SKIPS + self.config.get("maven_args", []) + goals
        return run(command, cwd=cwd or self.module, log=self.log(log), timeout=timeout, env=self.environment)

    def checkout(self):
        """Clones the configured revision, unless it is what a previous run already cloned."""
        wanted = {"repo": self.config["repo"], "ref": self.config["ref"]}
        marker = os.path.join(self.work, "checkout.json")
        if os.path.isdir(self.source):
            if read_json(marker) == wanted:
                return
            self.step("discarding the checkout of another revision")
            shutil.rmtree(self.source)
        if os.path.exists(marker):
            os.remove(marker)
        self.step("cloning %s at %s" % (wanted["repo"], wanted["ref"]))
        if re.fullmatch("[0-9a-f]{40}", wanted["ref"]):
            # A commit of a project without releases; clone only accepts the name of a branch or tag.
            commands = [["git", "init", "--quiet", self.source],
                        ["git", "-C", self.source, "fetch", "--quiet", "--depth", "1", wanted["repo"], wanted["ref"]],
                        ["git", "-C", self.source, "checkout", "--quiet", "FETCH_HEAD"]]
        else:
            commands = [["git", "clone", "--quiet", "--depth", "1", "--branch", wanted["ref"],
                         wanted["repo"], self.source]]
        for command in commands:
            code, output = run(command, log=self.log("clone"))
            if code != 0:
                shutil.rmtree(self.source, ignore_errors=True)
                raise PipelineError("clone failed:\n" + output)
        with open(marker, "w", encoding="utf-8") as stream:
            json.dump(wanted, stream)

    def build(self):
        self.step("building the original project")
        classpath_file = os.path.join(self.work, "classpath.txt")
        code, output = self.maven(["clean", "test-compile", "dependency:build-classpath",
                              "-Dmdep.outputFile=" + classpath_file], "build")
        if code != 0 or not os.path.isdir(self.classes):
            raise PipelineError("build failed, see %s\n%s" % (self.log("build"), failure_lines(output)))
        with open(classpath_file, encoding="utf-8") as stream:
            self.dependencies = [entry for entry in stream.read().strip().split(os.pathsep) if entry]
        if "ecj" in self.config:
            self.compile_with_ecj(self.config["ecj"])
        if os.path.exists(self.original):
            shutil.rmtree(self.original)
        shutil.copytree(self.classes, self.original)

    def compile_with_ecj(self, version):
        """Replaces the classes built by javac with those of the Eclipse compiler, whose bytecode differs.

        Resources and the compiled tests are left as Maven built them.
        """
        self.step("compiling the project with ECJ " + version)
        units = group_units(list_classes(self.classes))
        if not units:
            raise PipelineError("no classes to compile again, see " + self.log("build"))
        release = release_for(max(class_major_version(os.path.join(self.classes, unit + ".class")) for unit in units))
        tools = os.path.join(self.work, "ecj")
        code, _ = self.maven(["dependency:copy", "-Dartifact=org.eclipse.jdt:ecj:" + version,
                              "-DoutputDirectory=" + tools], "ecj-download")
        if code != 0:
            raise PipelineError("could not get ECJ, see " + self.log("ecj-download"))
        for relative in list_classes(self.classes):
            os.remove(os.path.join(self.classes, relative))
        command = [self.build_java, "-jar", os.path.join(tools, "ecj-%s.jar" % version),
                   "-source", release, "-target", release, "-g", "-nowarn", "-proc:none", "-encoding", "UTF-8"]
        if self.dependencies:
            command += ["-classpath", os.pathsep.join(self.dependencies)]
        command += ["-d", self.classes, os.path.join(self.module, "src", "main", "java")]
        code, _ = run(command, log=self.log("ecj"), timeout=600)
        if code != 0:
            raise PipelineError("ECJ failed, see " + self.log("ecj"))
        if not list_classes(self.classes):
            raise PipelineError("ECJ compiled no classes, see " + self.log("ecj"))

    def fetch(self, artifact):
        """Takes the classes of a published jar, for a project which this pipeline cannot build."""
        self.step("fetching " + artifact)
        # Not in the directory of a source checkout, which a project of that name once was: its pom would apply.
        directory = os.path.join(self.work, "fetch")
        downloads = os.path.join(directory, "jars")
        shutil.rmtree(directory, ignore_errors=True)
        os.makedirs(downloads)
        code, output = self.maven(["dependency:copy", "-Dartifact=" + artifact,
                                   "-DoutputDirectory=" + downloads], "fetch", timeout=600, cwd=directory)
        jars = glob.glob(os.path.join(downloads, "*.jar"))
        if code != 0 or not jars:
            raise PipelineError("could not get %s, see %s\n%s" % (artifact, self.log("fetch"), failure_lines(output)))
        shutil.rmtree(self.original, ignore_errors=True)
        with zipfile.ZipFile(jars[0]) as jar:
            jar.extractall(self.original)
        self.dependencies = self.artifact_dependencies(artifact, directory)

    def artifact_dependencies(self, artifact, directory):
        """The jars an artifact needs, which recompiling its sources has to find."""
        group, name, version = artifact.split(":")[:3]
        with open(os.path.join(directory, "pom.xml"), "w", encoding="utf-8") as stream:
            stream.write(
                '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
                "<groupId>roundtrip</groupId><artifactId>fetch</artifactId><version>1</version>"
                "<dependencies><dependency><groupId>%s</groupId><artifactId>%s</artifactId>"
                "<version>%s</version></dependency></dependencies></project>" % (group, name, version))
        classpath_file = os.path.join(directory, "classpath.txt")
        code, output = self.maven(["dependency:build-classpath", "-Dmdep.outputFile=" + classpath_file],
                                  "fetch-classpath", timeout=600, cwd=directory)
        if code != 0:
            raise PipelineError("could not get the dependencies of %s, see %s\n%s"
                                % (artifact, self.log("fetch-classpath"), failure_lines(output)))
        with open(classpath_file, encoding="utf-8") as stream:
            entries = [entry for entry in stream.read().strip().split(os.pathsep) if entry]
        # The artifact itself is what gets decompiled, not something it is compiled against.
        own = os.sep + os.path.join(*(group.split(".") + [name, version, name + "-" + version + ".jar"]))
        return [entry for entry in entries if not os.path.normpath(entry).endswith(own)]

    def install_classes(self, directory):
        shutil.rmtree(self.classes)
        shutil.copytree(directory, self.classes)

    def test(self, log, only=None):
        """Runs the tests against whatever is in target/classes, without rebuilding it.

        Returns (completed, results). Test failures do not count against completion,
        but a timeout or a broken build does: its results are then partial.
        """
        if os.path.exists(self.reports):
            shutil.rmtree(self.reports)
        goals = ["test", "-Dmaven.main.skip=true", "-Dmaven.test.failure.ignore=true"]
        if only:
            goals += ["-Dtest=" + only, "-DfailIfZeroTests=false", "-Dsurefire.failIfNoSpecifiedTests=false"]
        code, _ = self.maven(goals, log, timeout=self.timeout)
        return code == 0, parse_surefire_reports(self.reports)

    def baseline(self):
        self.step("running the baseline tests")
        started = time.monotonic()
        completed, results = self.test("test-baseline")
        # A decompiler bug can make tests loop forever: do not wait much longer than they normally take.
        self.timeout = adapted_timeout(time.monotonic() - started, self.options.test_timeout)
        if not completed or not results:
            raise PipelineError("the baseline tests did not complete, see " + self.log("test-baseline"))
        return results

    def decompile(self, units):
        self.step("decompiling %d compilation units" % len(units))
        output = os.path.join(self.work, "decompiled")
        if os.path.exists(output):
            shutil.rmtree(output)
        archive = os.path.join(self.work, "original-classes.jar")
        with zipfile.ZipFile(archive, "w") as jar:
            for relative in list_classes(self.original):
                jar.write(os.path.join(self.original, relative), relative)
        classpath = os.pathsep.join([self.options.jar] + self.dependencies)
        command = [self.options.java]
        if self.options.coverage_agent:
            command.append("-javaagent:%s=destfile=%s,append=true,includes=com.strobel.*" %
                           (self.options.coverage_agent, self.options.coverage_data))
        command.extend(["-cp", classpath, "com.strobel.decompiler.DecompilerDriver"])
        command.extend(self.options.decompiler_options)
        command.extend(["-jar", archive, "-o", output])
        code, _ = run(command, log=self.log("decompile"), timeout=self.options.decompile_timeout)
        if code != 0:
            self.step("decompiler exited with code %d, see %s" % (code, self.log("decompile")))
        return output

    def recompile_unit(self, unit, decompiled):
        """Returns a result dictionary describing one compilation unit."""
        source = os.path.join(decompiled, unit + ".java")
        if not os.path.isfile(source):
            return {"status": "decompile-error", "message": "no source produced"}
        with open(source, encoding="utf-8", errors="replace") as stream:
            incomplete = DECOMPILE_FAILURE_MARKER in stream.read()
        destination = os.path.join(self.work, "recompiled", unit.replace("/", "."))
        os.makedirs(destination, exist_ok=True)
        release = release_for(class_major_version(os.path.join(self.original, unit + ".class")))
        command = [self.javac, "-nowarn", "-g", "-proc:none", "-implicit:none", "-encoding", "UTF-8",
                   "-source", release, "-target", release, "-sourcepath", "",
                   "-cp", os.pathsep.join([self.original] + self.dependencies), "-d", destination, source]
        code, output = run(command, timeout=300)
        if code != 0:
            message, category = classify_javac_output(output)
            result = {"status": "compile-error", "message": message, "category": category, "output": output}
        elif not os.path.isfile(os.path.join(destination, unit + ".class")):
            # For instance the empty file left behind when the decompiler crashes.
            result = {"status": "decompile-error", "message": "the source does not declare the class"}
        else:
            result = {"status": "recompiled", "directory": destination}
        if incomplete:
            result["incomplete"] = True
        return result

    def recompile(self, units, decompiled):
        self.step("recompiling")
        shutil.rmtree(os.path.join(self.work, "recompiled"), ignore_errors=True)
        with concurrent.futures.ThreadPoolExecutor(self.options.jobs) as pool:
            futures = {unit: pool.submit(self.recompile_unit, unit, decompiled) for unit in units}
            return {unit: future.result() for unit, future in futures.items()}

    def run(self):
        os.makedirs(self.logs, exist_ok=True)
        self.use_configured_jdk()
        artifact = self.config.get("artifact")
        if artifact:
            self.fetch(artifact)
        else:
            self.checkout()
            self.build()
        units = group_units(list_classes(self.original))

        baseline = {} if artifact or self.options.skip_tests else self.baseline()

        results = self.recompile(units, self.decompile(units))
        compiled = {unit: result["directory"] for unit, result in results.items()
                    if result["status"] == "recompiled" and not result.get("incomplete")}
        report = {
            "project": self.name,
            "ref": artifact or self.config["ref"],
            "units": len(units),
            "recompiled": len(compiled),
            "incomplete": sorted(unit for unit, result in results.items() if result.get("incomplete")),
            "failures": {unit: {key: value for key, value in result.items() if key != "directory"}
                         for unit, result in sorted(results.items()) if result["status"] != "recompiled"},
        }
        self.step("%d/%d units recompiled" % (len(compiled), len(units)))

        if baseline:
            self.verify(units, compiled, baseline, report)
        return report

    def verify(self, units, compiled, baseline, report):
        mixed = os.path.join(self.work, "mixed-classes")

        def tests_with(selected, log, only=None):
            overlay(self.original, mixed, units, {unit: compiled[unit] for unit in selected})
            self.install_classes(mixed)
            return self.test(log, only)

        try:
            self.step("running the tests on the recompiled classes")
            completed, current = tests_with(sorted(compiled), "test-recompiled")
            broken = regressions(baseline, current)
            report["tests"] = {
                "completed": completed,
                "baseline_passed": sum(1 for status in baseline.values() if status == "passed"),
                "regressions": broken,
            }
            self.step("%d test regressions" % len(broken))
            if broken and self.options.bisect:
                self.step("bisecting")
                only = test_filter(broken)

                def fails(selected):
                    outcome = tests_with(selected, "test-bisect", only)[1]
                    return any(outcome.get(test) != "passed" for test in broken)

                report["tests"]["culprits"] = find_culprits(sorted(compiled), fails)
        finally:
            self.install_classes(self.original)


# --------------------------------------------------------------------------- reporting

def render_markdown(reports):
    lines = ["# Procyon round-trip report", "",
             "| Project | Units | Recompiled | Incomplete | Baseline passing | Regressions |",
             "|---|---|---|---|---|---|"]
    for report in reports:
        if "error" in report:
            lines.append("| %s | pipeline error | | | | |" % report["project"])
            continue
        tests = report.get("tests")
        lines.append("| %s | %d | %d | %d | %s | %s |" % (
            report["project"], report["units"], report["recompiled"], len(report["incomplete"]),
            tests["baseline_passed"] if tests else "-", len(tests["regressions"]) if tests else "-"))
    for report in reports:
        lines += ["", "## " + report["project"], ""]
        if "error" in report:
            lines += ["```", report["error"], "```"]
            continue
        for unit, failure in report["failures"].items():
            lines.append("- `%s` %s: %s" % (unit, failure["status"], failure["message"]))
        for unit in report["incomplete"]:
            lines.append("- `%s` has methods which could not be decompiled" % unit)
        tests = report.get("tests", {})
        if tests and not tests.get("completed", True):
            lines.append("- the tests of the recompiled classes did not complete")
        for culprit in tests.get("culprits", []):
            lines.append("- behaviour change in `%s`" % culprit)
        for test in tests.get("regressions", [])[:50]:
            lines.append("- regression: `%s`" % test)
    return "\n".join(lines) + "\n"


# --------------------------------------------------------------------------- gate

def failures_of(report):
    """What a report says is broken: the units, and the number of regressions of each test class."""
    tests = {}
    for test in report.get("tests", {}).get("regressions", []):
        name = test.split("#", 1)[0]
        tests[name] = tests.get(name, 0) + 1
    return {"units": sorted(set(report["failures"]) | set(report["incomplete"])), "tests": tests}


def new_failures(current, known):
    """One line for each failure of current which the known failures do not allow."""
    known_units = set(known.get("units", []))
    known_tests = known.get("tests", {})
    lines = ["unit %s" % unit for unit in current["units"] if unit not in known_units]
    lines += ["%s: %d test regressions, %d known" % (name, count, known_tests.get(name, 0))
              for name, count in sorted(current["tests"].items()) if count > known_tests.get(name, 0)]
    return lines


def fixed_failures(current, known):
    """One line for each known failure which current no longer has, or has less often."""
    units = set(current["units"])
    lines = ["unit %s" % unit for unit in known.get("units", []) if unit not in units]
    lines += ["%s: %d test regressions, %d known" % (name, current["tests"].get(name, 0), count)
              for name, count in sorted(known.get("tests", {}).items()) if current["tests"].get(name, 0) < count]
    return lines


def check(name, options):
    """Returns 0 if the last run of a project broke nothing beyond its known failures, 1 otherwise."""
    variant = "options" if options.decompiler_options else "default"
    with open(os.path.join(options.work_dir, name, "report.json"), encoding="utf-8") as stream:
        report = json.load(stream)
    if "error" in report:
        print("[%s] pipeline error: %s" % (name, report["error"]))
        return 1
    known = {}
    path = os.path.join(options.known_failures, name + ".json")
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as stream:
            known = json.load(stream).get(variant, {})
    current = failures_of(report)
    for line in fixed_failures(current, known):
        print("[%s] no longer failing, remove from %s.json: %s" % (name, name, line))
    broken = new_failures(current, known)
    if not broken:
        print("[%s] no new failure" % name)
        return 0
    for line in broken:
        print("[%s] new failure: %s" % (name, line))
    # One line, so that the known failures can be rebuilt from the log of the job.
    print("KNOWN-FAILURES %s %s %s" % (name, variant, json.dumps(current, sort_keys=True, separators=(",", ":"))))
    return 1


def find_decompiler_jar():
    jars = [jar for jar in glob.glob(os.path.join(ROOT, "build", "Procyon.Decompiler", "libs", "procyon-decompiler-*.jar"))
            if not jar.endswith(("-sources.jar", "-javadoc.jar"))]
    return max(jars, key=os.path.getmtime) if jars else None


def java_tool(name):
    home = os.environ.get("JAVA_HOME")
    return os.path.join(home, "bin", name) if home else name


def parse_arguments(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("projects", nargs="*", help="project names (default: all)")
    parser.add_argument("--config", default=os.path.join(HERE, "projects.json"))
    parser.add_argument("--work-dir", default=os.path.join(ROOT, "build", "roundtrip"))
    parser.add_argument("--jar", default=find_decompiler_jar(), help="Procyon decompiler jar")
    parser.add_argument("--java", default=java_tool("java"))
    parser.add_argument("--decompiler-option", dest="decompiler_options", action="append", default=[],
                        help="option passed on to the decompiler, e.g. --decompiler-option=--stretch-lines (repeatable)")
    parser.add_argument("--coverage-agent", help="path to the JaCoCo runtime agent")
    parser.add_argument("--coverage-data", help="JaCoCo execution data output file")
    parser.add_argument("--javac", default=java_tool("javac"))
    parser.add_argument("--maven", default="mvn")
    parser.add_argument("--jobs", type=int, default=os.cpu_count() or 2)
    parser.add_argument("--test-timeout", type=int, default=1200, help="upper bound in seconds; shortened after a quick baseline")
    parser.add_argument("--decompile-timeout", type=int, default=1200, help="seconds")
    parser.add_argument("--skip-tests", action="store_true", help="stop after recompilation")
    parser.add_argument("--no-bisect", dest="bisect", action="store_false")
    parser.add_argument("--check", action="store_true",
                        help="do not run: fail if the reports of the last run show a failure which is not known")
    parser.add_argument("--known-failures", default=os.path.join(HERE, "known-failures"))
    options = parser.parse_args(argv)
    if bool(options.coverage_agent) != bool(options.coverage_data):
        parser.error("--coverage-agent and --coverage-data must be specified together")
    if options.coverage_agent:
        options.coverage_agent = os.path.abspath(options.coverage_agent)
        options.coverage_data = os.path.abspath(options.coverage_data)
        if not os.path.isfile(options.coverage_agent):
            parser.error("coverage agent not found: " + options.coverage_agent)
        os.makedirs(os.path.dirname(options.coverage_data), exist_ok=True)
    return options


def main(argv=None):
    options = parse_arguments(argv)
    with open(options.config, encoding="utf-8") as stream:
        configs = json.load(stream)
    names = options.projects or sorted(configs)
    unknown = [name for name in names if name not in configs]
    if unknown:
        sys.exit("unknown project(s): " + ", ".join(unknown))
    options.work_dir = os.path.abspath(options.work_dir)
    if options.check:
        return max([check(name, options) for name in names])
    if not options.jar or not os.path.isfile(options.jar):
        sys.exit("decompiler jar not found; run ./gradlew :Procyon.Decompiler:jar or pass --jar")
    options.jar = os.path.abspath(options.jar)

    reports = []
    for name in names:
        try:
            report = Project(name, configs[name], options).run()
        except (PipelineError, OSError) as error:
            report = {"project": name, "error": str(error)}
            print("[%s] %s" % (name, error), flush=True)
        reports.append(report)
        os.makedirs(os.path.join(options.work_dir, name), exist_ok=True)
        with open(os.path.join(options.work_dir, name, "report.json"), "w", encoding="utf-8") as stream:
            json.dump(report, stream, indent=2)
        with open(os.path.join(options.work_dir, "report.md"), "w", encoding="utf-8") as stream:
            stream.write(render_markdown(reports))
    return 1 if any("error" in report for report in reports) else 0


if __name__ == "__main__":
    sys.exit(main())
