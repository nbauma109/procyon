#!/usr/bin/env python3
"""Decompile / recompile / unit-test round trip over open source Java projects.

Follows the methodology of Harrand et al., "The Strengths and Behavioral Quirks
of Java Bytecode Decompilers" (https://arxiv.org/abs/1908.06895):

  1. build a project and run its tests on the original classes (baseline);
  2. decompile every top-level class with Procyon;
  3. recompile all the decompiled sources together, against the dependencies only;
  4. build the tests against the recompiled classes and run the whole suite.

Nothing is left out and no original class is ever used in place of a decompiled one:
every class has to recompile and every test has to pass.

Only the Python standard library is used.
"""

import argparse
import collections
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


# Added to the Gradle build of a project: a failing test must not fail the build, whose results
# are what counts, and the classpath to recompile against has to be written out.
GRADLE_INIT_SCRIPT = """
allprojects {
    tasks.withType(Test).configureEach { ignoreFailures = true }
    afterEvaluate { project ->
        if (project.plugins.hasPlugin('java')) {
            project.tasks.register('roundTripClasspath') {
                def output = project.findProperty('roundtrip.classpath')
                def classpath = project.sourceSets.main.compileClasspath
                doLast { new File(output).text = classpath.asPath }
            }
        }
    }
}
"""


def options_for(names, decompiler_options):
    """The decompiler options without a --compiler-target for which the classes could not be compiled.

    A package or a class named enum, as in commons-lang 2, cannot be written for Java 5 or later.
    """
    options = list(decompiler_options)
    if "--compiler-target" in options and any("enum" in re.split(r"[/.$]", name) for name in names):
        at = options.index("--compiler-target")
        if float(release_named(options[at + 1])) >= 1.5:
            del options[at:at + 2]
    return options


def release_of_output(major, decompiler_options):
    """The release to recompile for: that of the classes, or a later one which the decompiler was told to write for."""
    release = release_for(major)
    if "--compiler-target" not in decompiler_options:
        return release
    target = decompiler_options[decompiler_options.index("--compiler-target") + 1]
    return max(release, release_named(target), key=float)


def release_named(target):
    """The release of a --compiler-target, which the decompiler also takes as 7 for 1.7, or as 1.9 for 9."""
    major, _, minor = target.partition(".")
    version = int(minor or 0) if major == "1" else int(major)
    return release_for(version + 44)


def source_path(units, decompiled):
    """Where javac may look for sources: nowhere, except that the sources of a module have to be on the source path."""
    return decompiled if any(unit.rsplit("/", 1)[-1] == "module-info" for unit in units) else ""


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


def assemble(original_dir, compiled_dir, target_dir):
    """Writes into target_dir the recompiled classes and the resources, but no original class."""
    shutil.rmtree(target_dir, ignore_errors=True)
    shutil.copytree(original_dir, target_dir, ignore=shutil.ignore_patterns("*.class"))
    shutil.copytree(compiled_dir, target_dir, dirs_exist_ok=True)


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


def failure_samples(directory, tests, lines=8):
    """Returns {'pkg.Class': the start of one failure} for the classes of the given tests which failed."""
    wanted = set(tests)
    samples = {}
    for path in sorted(glob.glob(os.path.join(directory, "TEST-*.xml"))):
        try:
            tree = ElementTree.parse(path)
        except ElementTree.ParseError:
            continue
        for case in tree.getroot().iter("testcase"):
            name = case.get("classname", "")
            failure = case.find("failure") if case.find("failure") is not None else case.find("error")
            if failure is None or name in samples or "%s#%s" % (name, case.get("name", "")) not in wanted:
                continue
            text = (failure.text or failure.get("message") or failure.get("type") or "").strip()
            samples[name] = text.splitlines()[:lines]
    return samples


def not_passing(baseline, current):
    """The tests which pass on the original classes and do not on the decompiled code: failed, skipped or not run.

    A test which fails or is skipped on the original classes is skipped here too.
    """
    return sorted(test for test, status in baseline.items()
                  if status == "passed" and current.get(test) != "passed")


def adapted_timeout(baseline_seconds, limit):
    """Timeout of the test runs which follow a baseline of the given duration."""
    return min(limit, int(3 * baseline_seconds) + 120)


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
        self.gradle = config.get("build") == "gradle"
        build = os.path.join(self.module, "build" if self.gradle else "target")
        self.classes = os.path.join(build, *(("classes", "java", "main") if self.gradle else ("classes",)))
        self.test_classes = os.path.join(build, *(("classes", "java", "test") if self.gradle else ("test-classes",)))
        self.reports = os.path.join(build, *(("test-results", "test") if self.gradle else ("surefire-reports",)))
        self.original = os.path.join(self.work, "original-classes")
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

    def run_gradle(self, tasks, log, timeout=None):
        """Runs tasks of the module with the Gradle wrapper of the project.

        Under a virtual display when there is one: the tests of a Swing library need it, and
        would fail on the original classes too without it, which would leave them out.
        """
        script = os.path.join(self.work, "roundtrip.gradle")
        with open(script, "w", encoding="utf-8") as stream:
            stream.write(GRADLE_INIT_SCRIPT)
        display = ["xvfb-run", "-a"] if shutil.which("xvfb-run") else []
        command = display + ["sh", "gradlew", "--no-daemon", "--console=plain", "--init-script", script] + tasks
        return run(command, cwd=self.source, log=self.log(log), timeout=timeout, env=self.environment)

    def task(self, name):
        module = self.config.get("module", "")
        return ":%s:%s" % (module.replace("/", ":"), name) if module else ":" + name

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
        if self.gradle:
            code, output = self.run_gradle([self.task("clean"), self.task("testClasses"),
                                            self.task("roundTripClasspath"),
                                            "-Proundtrip.classpath=" + classpath_file], "build")
        else:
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

    def install_classes(self, directory):
        shutil.rmtree(self.classes)
        shutil.copytree(directory, self.classes)

    def test(self, log, only=None):
        """Runs the tests against whatever is in the classes directory, without compiling it again.

        Returns (completed, results). Test failures do not count against completion,
        but a timeout or a broken build does: its results are then partial.
        """
        if os.path.exists(self.reports):
            shutil.rmtree(self.reports)
        if self.gradle:
            tasks = [self.task("test"), "--rerun"] + (["--tests", only] if only else []) + ["-x", self.task("compileJava")]
            code, _ = self.run_gradle(tasks, log, timeout=self.timeout)
            return code == 0, parse_surefire_reports(self.reports)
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
        if self.options.engine == "legacy":
            command.append("-leg")
        command.extend(options_for(list_classes(self.original), self.options.decompiler_options))
        command.extend(["-jar", archive, "-o", output])
        code, _ = run(command, log=self.log("decompile"), timeout=self.options.decompile_timeout)
        if code != 0:
            self.step("decompiler exited with code %d, see %s" % (code, self.log("decompile")))
        return output

    def recompile(self, units, decompiled):
        """Compiles all the decompiled sources together, without the original classes.

        Returns (succeeded, {unit: failure}).
        """
        self.step("recompiling")
        destination = os.path.join(self.work, "recompiled")
        shutil.rmtree(destination, ignore_errors=True)
        os.makedirs(destination)
        failures = {}
        sources = {}
        for unit in units:
            source = os.path.join(decompiled, unit + ".java")
            if os.path.isfile(source):
                sources[os.path.normpath(source)] = unit
            else:
                failures[unit] = {"status": "decompile-error", "message": "no source produced"}
        for relative in list_classes(self.original):
            if relative.startswith("META-INF/"):
                failures[relative] = {"status": "decompile-error", "message": "multi-release class not recompiled"}
        majors = [class_major_version(os.path.join(self.original, unit + ".class"))
                  for unit in units if unit.rsplit("/", 1)[-1] != "module-info"]
        release = release_of_output(max(majors), options_for(units, self.options.decompiler_options))
        arguments = os.path.join(self.work, "sources.txt")
        with open(arguments, "w", encoding="utf-8") as stream:
            stream.write("".join('"%s"\n' % source.replace("\\", "/") for source in sorted(sources)))
        command = [self.javac, "-nowarn", "-g", "-proc:none", "-implicit:none", "-encoding", "UTF-8",
                   "-Xmaxerrs", "100000", "-Xpkginfo:always",
                   # Report all errors: by default javac skips the flow checks once types are wrong.
                   "-XDshouldStopPolicy=FLOW", "-XDshould-stop.at=FLOW", "-source", release, "-target", release,
                   "-sourcepath", source_path(units, decompiled), "-d", destination]
        if self.dependencies:
            command += ["-cp", os.pathsep.join(self.dependencies)]
        code, output = run(command + ["@" + arguments], log=self.log("recompile"), timeout=900)
        if code != 0:
            for match in JAVAC_ERROR.finditer(output):
                unit = sources.get(os.path.normpath(match.group("file")))
                if not unit:
                    continue
                if unit not in failures:
                    message, category = classify_javac_output(match.group(0))
                    failures[unit] = {"status": "compile-error", "message": message, "category": category, "errors": 0}
                failures[unit]["errors"] += 1
            if not any(failure["status"] == "compile-error" for failure in failures.values()):
                message, category = classify_javac_output(output)
                failures["(javac)"] = {"status": "compile-error", "message": message, "category": category}
        else:
            for unit in sources.values():
                if not os.path.isfile(os.path.join(destination, unit + ".class")):
                    # For instance the empty file left behind when the decompiler crashes.
                    failures[unit] = {"status": "decompile-error", "message": "the source does not declare the class"}
        return code == 0, failures

    def incomplete_units(self, units, decompiled):
        """The units with methods which the decompiler gave up on, and how many."""
        found = {}
        for unit in sorted(units):
            source = os.path.join(decompiled, unit + ".java")
            if os.path.isfile(source):
                with open(source, encoding="utf-8", errors="replace") as stream:
                    markers = stream.read().count(DECOMPILE_FAILURE_MARKER)
                    if markers:
                        found[unit] = markers
        return found

    def run(self):
        os.makedirs(self.logs, exist_ok=True)
        self.use_configured_jdk()
        self.checkout()
        self.build()
        units = group_units(list_classes(self.original))

        baseline = {} if self.options.skip_tests else self.baseline()

        decompiled = self.decompile(units)
        succeeded, failures = self.recompile(units, decompiled)
        incomplete = self.incomplete_units(units, decompiled)
        report = {
            "project": self.name,
            "ref": self.config["ref"],
            "units": len(units),
            # The units with no error of their own, although javac writes no class while any unit has one.  An
            # error which it gives for no unit says nothing of any of them.
            "recompiled": 0 if "(javac)" in failures else sum(1 for unit in units if unit not in failures),
            "incomplete": sorted(incomplete),
            "markers": incomplete,
            "failures": dict(sorted(failures.items())),
        }
        self.step("%d/%d units compile without errors" % (report["recompiled"], len(units)))

        if baseline:
            report["tests"] = {
                "ran": succeeded,
                # A suite which did not run is as bad as a run can be, so that the first one adds nothing.
                "completed": succeeded,
                # Those which pass on the original classes; until they run, none of them passes.
                "total": sum(1 for status in baseline.values() if status == "passed"),
                "flaky": [],
                "not_passing": not_passing(baseline, {}),
                "samples": {},
            }
            if succeeded:
                self.verify(baseline, report)
            self.step("%d tests not passing" % len(report["tests"]["not_passing"]))
        return report

    def verify(self, baseline, report):
        assemble(self.original, os.path.join(self.work, "recompiled"), self.classes)
        # The tests are compiled again too: they must not keep anything taken from the original classes.
        shutil.rmtree(self.test_classes, ignore_errors=True)
        self.step("running the tests on the recompiled classes")
        completed, current = self.test("test-recompiled")
        broken = not_passing(baseline, current)
        flaky = set()
        base = read_json(self.options.base) if self.options.base else None
        if base and base.get("tests"):
            # Before blaming the change for them: a test which passes when run again is flaky.
            suspects = set(broken) - set(base["tests"]["not_passing"])
            for attempt in (1, 2):
                if not suspects:
                    break
                self.step("running the tests again, %d fail which did not on the base branch" % len(suspects))
                again_completed, again = self.test("test-recompiled-again-%d" % attempt)
                still = suspects & set(not_passing(baseline, again))
                flaky |= suspects - still
                suspects = still
                completed = completed or again_completed
            broken = sorted(set(broken) - flaky)
        report["tests"].update(completed=completed, not_passing=broken, flaky=sorted(flaky),
                               samples=failure_samples(self.reports, broken))


# --------------------------------------------------------------------------- reporting

def render_markdown(reports):
    lines = ["# Procyon round-trip report", "",
             "| Project | Units | Without errors | Incomplete | Tests | Not passing |",
             "|---|---|---|---|---|---|"]
    for report in reports:
        if "error" in report:
            lines.append("| %s | pipeline error | | | | |" % report["project"])
            continue
        tests = report.get("tests")
        lines.append("| %s | %d | %d | %d | %s | %s |" % (
            report["project"], report["units"], report["recompiled"], len(report["incomplete"]),
            tests["total"] if tests else "not run", len(tests["not_passing"]) if tests else "-"))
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
        for test in tests.get("not_passing", [])[:50]:
            lines.append("- not passing: `%s`" % test)
    return "\n".join(lines) + "\n"


# --------------------------------------------------------------------------- differential report

def errors_of(report):
    """Returns {issue: number of errors}: compile errors and methods given up on by class, and tests."""
    found = collections.Counter()
    for unit, failure in report["failures"].items():
        found["class " + unit] += failure.get("errors", 1)
    for unit in report["incomplete"]:
        found["class " + unit] += report.get("markers", {}).get(unit, 1)
    return found


def test_errors(report):
    found = collections.Counter("test " + test for test in report["tests"]["not_passing"])
    if not report["tests"].get("completed", True):
        found["the tests did not complete"] = 1
    return found


def diff_issues(base, report):
    """Compares the errors of a run with those of the base branch, both given as reports.

    Returns (new, fixed) Counters of errors. Whatever the run has and the base run did not
    have is new, also when a fix only let it come to light.
    """
    before, after = errors_of(base), errors_of(report)
    if report.get("tests"):
        after += test_errors(report)
    if base.get("tests"):
        before += test_errors(base)
    else:
        # A suite which the base branch did not run is measured, not broken.
        after = errors_of(report)
    new, fixed = after - before, before - after
    if base.get("tests") and not base["tests"].get("ran", True):
        # A suite which did not run is as bad as it can be: no test can be new against it. The two
        # lists can still differ, by a test which is flaky on the original classes.
        for issue in test_errors(report) if report.get("tests") else []:
            del new[issue]
    return new, fixed


def issue_counts(report):
    """(errors of the classes, tests not passing or None if the tests did not run)"""
    tests = report.get("tests")
    return sum(errors_of(report).values()), sum(test_errors(report).values()) if tests else None


def load_reports(directory):
    """Returns {'project (variant)': report} from directories named <prefix>-<project>-<variant>."""
    reports = {}
    for path in glob.glob(os.path.join(directory, "*", "report.json")):
        match = re.match(r"roundtrip-issues-(.+)-(default|options)$", os.path.basename(os.path.dirname(path)))
        report = read_json(path)
        if match and report and "error" not in report:
            reports["%s (%s)" % match.groups()] = report
    return reports


def differential_report(current, base, expected, known_projects, base_commit, limit=40):
    """Returns (passed, markdown). base is None while the base branch has no comparable results yet."""
    rows, details = [], []
    totals = {"new": 0, "fixed": 0, "base": 0, "head": 0}
    passed = True
    unknown = False

    def count(value, report):
        if value is None:
            return "not measured"
        return str(value) if report["tests"].get("ran", True) else "%d (not run)" % value

    for key in expected:
        report = current.get(key)
        before = base.get(key) if base else None
        if report is None:
            passed = False
            rows.append("| :x: | %s | no result | | | |" % key)
            continue
        units, tests = issue_counts(report)
        totals["head"] += units + (tests or 0)
        if before is None:
            # Without a base result nothing shows that the change added nothing, unless the project is new.
            missing = base is not None and key.rsplit(" (", 1)[0] in known_projects
            passed = passed and not missing
            unknown = True
            rows.append("| %s | %s | %d | %s | %s | |" % (
                ":x:" if missing else ":warning:", key, units, count(tests, report),
                "no base result" if missing else "no baseline"))
            continue
        new, fixed = diff_issues(before, report)
        # The harness did not run the suite on the base branch: there is nothing to compare its tests with.
        first = report.get("tests") is not None and before.get("tests") is None
        unknown = unknown or first
        before_units, before_tests = issue_counts(before)
        totals["base"] += before_units + (before_tests or 0)
        added = sum(new.values())
        totals["new"] += added
        totals["fixed"] += sum(fixed.values())
        passed = passed and not new
        mark = (":x:" if new else ":warning:" if first else
                ":white_check_mark:" if fixed else ":heavy_minus_sign:")
        rows.append("| %s | %s | %d → %d | %s → %s | %d | %d |" % (
            mark, key, before_units, units, count(before_tests, before), count(tests, report), added,
            sum(fixed.values())))
        flaky = (report.get("tests") or {}).get("flaky", [])
        if flaky:
            details += ["", "<details><summary>%s: %d flaky, passed when run again</summary>" % (key, len(flaky)), ""]
            details += ["- `%s`" % test for test in flaky[:limit]]
            details += ["", "</details>"]
        if new:
            details += ["", "<details><summary>%s: %d new</summary>" % (key, added), ""]
            details += ["- `%s`: %d" % (item, number) for item, number in sorted(new.items())[:limit]]
            if len(new) > limit:
                details.append("- and %d more" % (len(new) - limit))
            details += ["", "</details>"]
    overall = (":x:" if not passed else ":white_check_mark:" if totals["fixed"] else
               ":warning:" if unknown else ":heavy_minus_sign:")
    lines = ["<!-- roundtrip-differential -->", "## %s Decompiler round trip" % overall, ""]
    if base is None:
        lines.append("The base branch has no comparable results yet. **%d errors**, target 0." % totals["head"])
    else:
        lines.append("**%d new errors**, %d fixed, compared with `%s`. Errors: %d → **%d**, target 0." % (
            totals["new"], totals["fixed"], base_commit[:8], totals["base"], totals["head"]))
    lines += ["", "| | Project | Compile errors | Tests not passing | New | Fixed |",
              "|---|---|--:|--:|--:|--:|"] + rows
    lines += ["", ":x: adds errors, or cannot be compared. :white_check_mark: fixes errors and adds none. "
              ":heavy_minus_sign: unchanged. :warning: nothing to compare with yet."]
    return passed, "\n".join(lines + details) + "\n"


def write_differential_report(configs, options):
    expected = ["%s (%s)" % (name, variant) for name in sorted(configs) for variant in ("default", "options")]
    known = read_json(options.base_projects) if options.base_projects else None
    base = load_reports(options.base_reports) if options.base_reports else None
    passed, markdown = differential_report(load_reports(options.diff), base, expected,
                                           set(known or configs), options.base_commit)
    with open(options.markdown, "w", encoding="utf-8") as stream:
        stream.write(markdown)
    print(markdown)
    return 0 if passed else 1


# --------------------------------------------------------------------------- listing

def failures_of(report):
    """One entry, of one or more lines, for everything a report says the decompiler broke."""
    found = []
    for unit, failure in sorted(report["failures"].items()):
        found.append("unit %s %s, %d errors: %s" % (unit, failure.get("status"), failure.get("errors", 1),
                                                   failure.get("message")))
    for unit in report["incomplete"]:
        found.append("unit %s has methods which could not be decompiled" % unit)
    tests = report.get("tests")
    if not tests:
        found.append("the tests were not run")
        return found
    if not tests.get("ran", True):
        found.append("%d tests not passing: not run, as the classes do not compile" % len(tests["not_passing"]))
        return found
    if not tests.get("completed", True):
        found.append("the tests of the recompiled classes did not complete")
    counts = {}
    for test in tests.get("not_passing", []):
        name = test.split("#", 1)[0]
        counts[name] = counts.get(name, 0) + 1
    for name, count in sorted(counts.items()):
        sample = tests.get("samples", {}).get(name, ["(skipped or not run)"])
        found.append("\n    ".join(["%s: %d tests not passing" % (name, count)] + sample))
    return found


def check(name, options):
    """Returns 0 if the decompiler broke nothing in the last run of a project, 1 otherwise."""
    with open(os.path.join(options.work_dir, name, "report.json"), encoding="utf-8") as stream:
        report = json.load(stream)
    if "error" in report:
        print("[%s] pipeline error: %s" % (name, report["error"]))
        return 1
    found = failures_of(report)
    for failure in found:
        print("[%s] %s" % (name, failure))
    print("[%s] %d failures" % (name, len(found)))
    return 1 if found else 0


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
    parser.add_argument("--engine", choices=("legacy", "modern"), default="legacy")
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
    parser.add_argument("--check", action="store_true",
                        help="do not run: fail if the reports of the last run show any failure")
    parser.add_argument("--base", help="report.json of the same job on the base branch, to run new test failures again")
    parser.add_argument("--diff", help="directory of roundtrip-issues-<project>-<variant> reports to compare and report")
    parser.add_argument("--base-reports", help="with --diff: the same directory for the base branch")
    parser.add_argument("--base-projects", help="with --diff: projects.json of the base branch")
    parser.add_argument("--base-commit", default="", help="with --diff: the commit of the base reports")
    parser.add_argument("--markdown", default="roundtrip-diff.md", help="with --diff: where to write the report")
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
    if options.diff:
        return write_differential_report(configs, options)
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
