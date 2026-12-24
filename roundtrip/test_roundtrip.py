"""Unit tests for the round-trip pipeline: python3 -m unittest discover -s roundtrip"""

import contextlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
import zipfile
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import roundtrip  # noqa: E402


def write(path, content=b""):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as stream:
        stream.write(content)


class ReleaseOfOutputTest(unittest.TestCase):
    def test_recompiles_for_the_later_of_the_class_and_the_requested_target(self):
        self.assertEqual(roundtrip.release_for(47), roundtrip.release_of_output(47, []))
        self.assertEqual("1.7", roundtrip.release_of_output(47, ["--compiler-target", "1.7"]))
        self.assertEqual(roundtrip.release_for(61), roundtrip.release_of_output(61, ["--compiler-target", "1.7"]))
        self.assertEqual("1.8", roundtrip.release_of_output(52, ["--compiler-target", "7"]))
        self.assertEqual("9", roundtrip.release_of_output(52, ["--compiler-target", "1.9"]))


class OptionsForTest(unittest.TestCase):
    def test_drops_a_compiler_target_for_which_a_class_could_not_be_compiled(self):
        options = ["--stretch-lines", "--compiler-target", "1.7"]
        self.assertEqual(options, roundtrip.options_for(["a/enumeration/B"], options))
        self.assertEqual(["--stretch-lines"], roundtrip.options_for(["a/enum/B.class"], options))


class SourcePathTest(unittest.TestCase):
    def test_only_the_sources_of_a_module_are_put_on_the_source_path(self):
        self.assertEqual("decompiled", roundtrip.source_path(["module-info", "a/B"], "decompiled"))
        self.assertEqual("", roundtrip.source_path(["a/B"], "decompiled"))


class ClassFileTests(unittest.TestCase):
    def test_groups_nested_classes_with_their_outer_class(self):
        units = roundtrip.group_units([
            "a/B.class", "a/B$C.class", "a/B$C$1.class", "a/$Proxy.class", "a/D$E.class",
            "module-info.class", "a/package-info.class", "META-INF/versions/9/a/B.class",
        ])
        self.assertEqual(["a/$Proxy", "a/B", "a/D$E", "a/package-info", "module-info"], sorted(units))
        self.assertEqual(["a/B.class", "a/B$C.class", "a/B$C$1.class"],
                         sorted(units["a/B"], key=len))

    def test_maps_major_versions_to_javac_releases(self):
        self.assertEqual("1.5", roundtrip.release_for(49))
        self.assertEqual("1.8", roundtrip.release_for(52))
        self.assertEqual("11", roundtrip.release_for(55))

    def test_reads_major_version(self):
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "A.class")
            write(path, b"\xca\xfe\xba\xbe\x00\x00\x00\x34")
            self.assertEqual(52, roundtrip.class_major_version(path))
            write(path, b"nonsense")
            with self.assertRaises(roundtrip.PipelineError):
                roundtrip.class_major_version(path)

    def test_keeps_no_original_class(self):
        with tempfile.TemporaryDirectory() as directory:
            original = os.path.join(directory, "original")
            compiled = os.path.join(directory, "compiled")
            target = os.path.join(directory, "target")
            for name in ("a/B.class", "a/B$1.class", "a/C.class", "resource.txt"):
                write(os.path.join(original, name), b"old")
            write(os.path.join(compiled, "a/B.class"), b"new")
            for _ in range(2):
                roundtrip.assemble(original, compiled, target)
            self.assertEqual(["a/B.class"], roundtrip.list_classes(target))
            self.assertTrue(os.path.isfile(os.path.join(target, "resource.txt")))

    def test_counts_package_and_module_declarations_as_units(self):
        units = roundtrip.group_units(["module-info.class", "a/package-info.class"])
        self.assertEqual(["a/package-info", "module-info"], sorted(units))


class JavacOutputTests(unittest.TestCase):
    def test_extracts_and_abstracts_the_first_error(self):
        message, category = roundtrip.classify_javac_output(
            "/tmp/a/B.java:12: error: incompatible types: Set<Object> cannot be converted to Set<String>\n"
            "/tmp/a/B.java:13: error: illegal start of expression\n")
        self.assertEqual("B.java:12: incompatible types: Set<Object> cannot be converted to Set<String>", message)
        self.assertEqual("incompatible types", category)

    def test_hides_names_in_categories(self):
        _, category = roundtrip.classify_javac_output(
            "B.java:1: error: variable x1 is already defined in method m()\n")
        self.assertEqual("variable X is already defined in method m()", category)

    def test_handles_output_without_errors(self):
        self.assertEqual(("javac: bad flag", "other"), roundtrip.classify_javac_output("javac: bad flag\n"))
        self.assertEqual(("no output", "other"), roundtrip.classify_javac_output(""))


class TestReportTests(unittest.TestCase):
    def test_parses_surefire_reports(self):
        with tempfile.TemporaryDirectory() as directory:
            write(os.path.join(directory, "TEST-a.xml"),
                  b'<testsuite><testcase classname="a.T" name="ok"/>'
                  b'<testcase classname="a.T" name="bad"><failure/></testcase>'
                  b'<testcase classname="a.T" name="bad"/>'
                  b'<testcase classname="a.T" name="boom"><error/></testcase>'
                  b'<testcase classname="a.T" name="later"><skipped/></testcase></testsuite>')
            write(os.path.join(directory, "TEST-broken.xml"), b"<testsuite>")
            self.assertEqual({"a.T#ok": "passed", "a.T#bad": "failed", "a.T#boom": "failed",
                              "a.T#later": "skipped"}, roundtrip.parse_surefire_reports(directory))


class TimeoutTests(unittest.TestCase):
    def test_allows_a_few_times_the_baseline_duration_within_the_limit(self):
        self.assertEqual(210, roundtrip.adapted_timeout(30, 1200))
        self.assertEqual(1200, roundtrip.adapted_timeout(900, 1200))


class SuiteTests(unittest.TestCase):
    def test_counts_the_tests_which_the_decompiled_code_breaks(self):
        baseline = {"a": "passed", "b": "passed", "c": "failed", "d": "skipped", "e": "passed"}
        current = {"a": "passed", "b": "failed", "c": "failed", "d": "skipped", "f": "skipped"}
        self.assertEqual(["b", "e"], roundtrip.not_passing(baseline, current))
        self.assertEqual(["a", "b", "e"], roundtrip.not_passing(baseline, {}))


class ProcessTests(unittest.TestCase):
    def test_captures_output_and_writes_a_log(self):
        with tempfile.TemporaryDirectory() as directory:
            log = os.path.join(directory, "x.log")
            code, output = roundtrip.run([sys.executable, "-c", "print('hi')"], log=log)
            self.assertEqual((0, "hi"), (code, output.strip()))
            self.assertTrue(os.path.isfile(log))

    def test_timeout_stops_the_whole_process_group(self):
        script = ("import subprocess, sys, time; "
                  "subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(60)']); time.sleep(60)")
        code, output = roundtrip.run([sys.executable, "-c", script], timeout=2)
        self.assertEqual(-1, code)
        self.assertIn("timed out", output)


class ProjectTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = directory.name
        options = roundtrip.parse_arguments(["--work-dir", self.directory])
        self.config = {"repo": "https://example.invalid/p", "ref": "v1"}
        self.project = roundtrip.Project("p", self.config, options)
        os.makedirs(self.project.logs)

    def test_reclones_only_when_the_configured_revision_changes(self):
        clones = []

        def clone(command, **_):
            clones.append(command)
            os.makedirs(command[-1])
            return 0, ""

        with mock.patch.object(roundtrip, "run", clone):
            self.project.checkout()
            self.project.checkout()
            self.assertEqual(1, len(clones))
            write(os.path.join(self.project.source, "stale.txt"))
            self.config["ref"] = "v2"
            self.project.checkout()
        self.assertEqual(2, len(clones))
        self.assertIn("v2", clones[-1])
        self.assertFalse(os.path.exists(os.path.join(self.project.source, "stale.txt")))

    def test_forgets_the_checkout_when_cloning_fails(self):
        with mock.patch.object(roundtrip, "run", lambda *_, **__: (128, "no such tag")):
            with self.assertRaises(roundtrip.PipelineError):
                self.project.checkout()
        self.assertIsNone(roundtrip.read_json(os.path.join(self.project.work, "checkout.json")))

    def test_fetches_a_commit_given_as_the_revision(self):
        commands = []

        def git(command, **_):
            commands.append(command)
            os.makedirs(self.project.source, exist_ok=True)
            return 0, ""

        self.config["ref"] = "0123456789" * 4
        with mock.patch.object(roundtrip, "run", git):
            self.project.checkout()
        source = self.project.source
        self.assertEqual([["git", "init", "--quiet", source],
                          ["git", "-C", source, "fetch", "--quiet", "--depth", "1", self.config["repo"], self.config["ref"]],
                          ["git", "-C", source, "checkout", "--quiet", "FETCH_HEAD"]],
                         commands)

    def test_uses_the_configured_jdk_for_maven_and_javac(self):
        decompiler = self.project.options.java
        self.project.use_configured_jdk()
        self.assertIsNone(self.project.environment)
        self.config["java"] = "21"
        with mock.patch.dict(os.environ, {"JAVA_HOME_21_X64": "/jdk21"}):
            self.project.use_configured_jdk()
        self.assertEqual(os.path.join("/jdk21", "bin", "javac"), self.project.javac)
        self.assertEqual("/jdk21", self.project.environment["JAVA_HOME"])
        # ECJ runs on the JDK of the project, which a recent one may need.
        self.assertEqual(os.path.join("/jdk21", "bin", "java"), self.project.build_java)
        # The decompiler keeps running on the executable it was given.
        self.assertEqual(decompiler, self.project.options.java)
        with mock.patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(roundtrip.PipelineError):
                self.project.use_configured_jdk()

    def test_builds_and_tests_a_gradle_project_with_its_wrapper(self):
        options = roundtrip.parse_arguments(["--work-dir", self.directory])
        project = roundtrip.Project("g", {"build": "gradle", "module": "lib"}, options)
        os.makedirs(project.logs)
        commands = []

        def gradle(command, **_):
            commands.append(command)
            classpath = [a for a in command if a.startswith("-Proundtrip.classpath=")]
            if classpath:
                write(classpath[0].split("=", 1)[1], b"dependency.jar")
                write(os.path.join(project.classes, "a", "B.class"))
            return 0, ""

        with mock.patch.object(roundtrip, "run", gradle), mock.patch.object(shutil, "which", return_value="xvfb-run"):
            project.build()
            self.assertEqual((True, {}), project.test("log", "a.BTest"))
        build, test = commands
        self.assertEqual(["xvfb-run", "-a", "sh", "gradlew"], build[:4])
        self.assertIn(":lib:testClasses", build)
        self.assertEqual(["dependency.jar"], project.dependencies)
        self.assertEqual(["a/B.class"], roundtrip.list_classes(project.original))
        # The classes under test are not compiled again from the sources.
        self.assertEqual([":lib:test", "--rerun", "--tests", "a.BTest", "-x", ":lib:compileJava"], test[-6:])
        self.assertTrue(project.reports.endswith(os.path.join("lib", "build", "test-results", "test")))

    def test_says_why_the_build_failed(self):
        output = "[INFO] building\n[ERROR] no such release\n[INFO] BUILD FAILURE"
        with mock.patch.object(roundtrip, "run", lambda *_, **__: (1, output)):
            with self.assertRaises(roundtrip.PipelineError) as raised:
                self.project.build()
        self.assertIn("\n[ERROR] no such release", str(raised.exception))
        self.assertNotIn("[INFO]", str(raised.exception))
        self.assertEqual("b\nc", roundtrip.failure_lines("a\nb\nc", 2))

    def test_compiles_the_classes_again_with_ecj(self):
        original = os.path.join(self.project.classes, "a", "B.class")
        write(original, b"\xca\xfe\xba\xbe\x00\x00\x00\x31")
        write(os.path.join(self.project.classes, "a", "b.properties"))
        self.project.dependencies = ["dependency.jar"]
        commands = []

        compiled = os.path.join(self.project.classes, "a", "C.class")

        def compile_(command, **_):
            commands.append(command)
            if "-d" in command:
                write(compiled, b"\xca\xfe\xba\xbe\x00\x00\x00\x31")
            return 0, ""

        with mock.patch.object(roundtrip, "run", compile_):
            self.project.compile_with_ecj("3.16.0")
        download, ecj = commands
        self.assertIn("-Dartifact=org.eclipse.jdt:ecj:3.16.0", download)
        self.assertEqual(self.project.build_java, ecj[0])
        self.assertEqual("1.5", ecj[ecj.index("-target") + 1])
        self.assertEqual("dependency.jar", ecj[ecj.index("-classpath") + 1])
        self.assertFalse(os.path.exists(original))
        self.assertTrue(os.path.exists(os.path.join(self.project.classes, "a", "b.properties")))

    def test_reports_an_ecj_step_which_fails(self):
        self.project.dependencies = []
        with self.assertRaises(roundtrip.PipelineError):
            self.project.compile_with_ecj("3.16.0")
        # A compiler which succeeds without writing a class has not compiled the project.
        for codes in ([1], [0, 1], [0, 0]):
            write(os.path.join(self.project.classes, "A.class"), b"\xca\xfe\xba\xbe\x00\x00\x00\x34")
            with mock.patch.object(roundtrip, "run", lambda *_, **__: (codes.pop(0), "")):
                with self.assertRaises(roundtrip.PipelineError):
                    self.project.compile_with_ecj("3.16.0")

    def test_rejects_an_interrupted_or_empty_baseline(self):
        for outcome in ((False, {"a.T#x": "passed"}), (True, {})):
            with mock.patch.object(self.project, "test", lambda *_: outcome):
                with self.assertRaises(roundtrip.PipelineError):
                    self.project.baseline()
        with mock.patch.object(self.project, "test", lambda *_: (True, {"a.T#x": "failed"})):
            self.assertEqual({"a.T#x": "failed"}, self.project.baseline())

    def test_instruments_only_the_decompiler_process_when_requested(self):
        agent = os.path.join(self.directory, "jacocoagent.jar")
        data = os.path.join(self.directory, "coverage", "roundtrip.exec")
        write(agent)
        self.project.options = roundtrip.parse_arguments([
            "--work-dir", self.directory, "--jar", agent,
            "--coverage-agent", agent, "--coverage-data", data,
        ])
        self.project.dependencies = []
        write(os.path.join(self.project.original, "a/B.class"))
        with mock.patch.object(roundtrip, "run", return_value=(0, "")) as run:
            self.project.decompile({"a/B": ["a/B.class"]})
        command = run.call_args[0][0]
        self.assertEqual("-javaagent:%s=destfile=%s,append=true,includes=com.strobel.*" %
                         (agent, data), command[1])
        self.assertEqual("-cp", command[2])
        self.assertTrue(os.path.isdir(os.path.dirname(data)))

    def test_rejects_incomplete_coverage_configuration(self):
        for argument in ("--coverage-agent", "--coverage-data"):
            with self.assertRaises(SystemExit):
                roundtrip.parse_arguments([argument, "coverage"])

    def test_counts_the_units_without_errors_although_the_build_fails(self):
        for failures, expected in (({"a/B": {}}, 2), ({"(javac)": {}}, 0), ({}, 3)):
            with mock.patch.multiple(self.project, checkout=mock.DEFAULT, build=mock.DEFAULT, decompile=mock.DEFAULT,
                                     baseline=mock.Mock(return_value={}), verify=mock.DEFAULT,
                                     recompile=mock.Mock(return_value=(not failures, failures)),
                                     incomplete_units=mock.Mock(return_value={})):
                for name in ("a/B", "a/C", "a/D"):
                    write(os.path.join(self.project.original, name + ".class"))
                self.assertEqual(expected, self.project.run()["recompiled"])

    def test_runs_the_new_failures_again_before_counting_them(self):
        base = os.path.join(self.directory, "base.json")
        write(base, json.dumps(report_of(not_passing=["T#known"])).encode())
        self.project.options.base = base
        baseline = {"T#known": "passed", "T#flaky": "passed", "T#broken": "passed"}
        runs = [{"T#broken": "failed"}, {"T#flaky": "passed", "T#broken": "failed"}, {"T#broken": "failed"}]
        report = {"tests": {}}
        with mock.patch.object(self.project, "test", lambda *_: (True, runs.pop(0))), \
                mock.patch.object(roundtrip, "assemble"):
            self.project.verify(baseline, report)
        self.assertEqual(["T#broken", "T#known"], report["tests"]["not_passing"])
        self.assertEqual(["T#flaky"], report["tests"]["flaky"])
        self.assertEqual([], runs)

    def test_counts_every_passing_test_while_the_classes_do_not_compile(self):
        baseline = {"T#a": "passed", "T#b": "passed", "T#skipped": "skipped"}
        with mock.patch.multiple(self.project, checkout=mock.DEFAULT, build=mock.DEFAULT, decompile=mock.DEFAULT,
                                 baseline=mock.Mock(return_value=baseline), verify=mock.DEFAULT,
                                 recompile=mock.Mock(return_value=(False, {})),
                                 incomplete_units=mock.Mock(return_value={})) as mocks:
            write(os.path.join(self.project.original, "a/B.class"))
            tests = self.project.run()["tests"]
        mocks["verify"].assert_not_called()
        self.assertEqual((False, False, 2, ["T#a", "T#b"]),
                         (tests["ran"], tests["completed"], tests["total"], tests["not_passing"]))
        # The first run of the suite adds nothing, however it goes.
        ran = report_of(not_passing=["T#a", "T#b"])
        ran["tests"]["completed"] = False
        self.assertEqual({}, roundtrip.diff_issues(report_of(["a/B"], tests=tests), ran)[0])

    def prepare_units(self, *names):
        decompiled = os.path.join(self.directory, "decompiled")
        for name in names:
            write(os.path.join(self.project.original, name + ".class"), b"\xca\xfe\xba\xbe\x00\x00\x00\x34")
            write(os.path.join(decompiled, name + ".java"))
        self.project.dependencies = ["dependency.jar"]
        return decompiled

    def test_recompiles_all_sources_together_without_the_original_classes(self):
        decompiled = self.prepare_units("a/B", "a/C")
        commands = []

        def compile_(command, **_):
            commands.append(command)
            write(os.path.join(command[command.index("-d") + 1], "a/B.class"))
            return 0, ""

        with mock.patch.object(roundtrip, "run", compile_):
            succeeded, failures = self.project.recompile({"a/B": [], "a/C": []}, decompiled)
        self.assertTrue(succeeded)
        self.assertEqual(["a/C"], list(failures))
        self.assertEqual(1, len(commands))
        self.assertEqual("dependency.jar", commands[0][commands[0].index("-cp") + 1])
        self.assertNotIn(self.project.original, " ".join(commands[0]))

    def test_attributes_compile_errors_to_their_units(self):
        decompiled = self.prepare_units("a/B", "a/C")
        source = os.path.join(decompiled, "a", "B.java")
        output = "%s:3: error: cannot find symbol\n%s:4: error: again\n" % (source, source)
        with mock.patch.object(roundtrip, "run", lambda *_, **__: (1, output)):
            succeeded, failures = self.project.recompile({"a/B": [], "a/C": []}, decompiled)
        self.assertFalse(succeeded)
        self.assertEqual(["a/B"], list(failures))
        self.assertEqual("B.java:3: cannot find symbol", failures["a/B"]["message"])
        self.assertEqual(2, failures["a/B"]["errors"])
        with mock.patch.object(roundtrip, "run", lambda *_, **__: (1, "javac: bad flag")):
            self.assertEqual(["(javac)"], list(self.project.recompile({"a/B": []}, decompiled)[1]))


class GateTests(unittest.TestCase):
    CLEAN = {"failures": {}, "incomplete": [], "tests": {"completed": True, "not_passing": []}}

    def check(self, **changes):
        with tempfile.TemporaryDirectory() as directory:
            write(os.path.join(directory, "p", "report.json"), json.dumps(dict(self.CLEAN, **changes)).encode())
            config = os.path.join(directory, "projects.json")
            write(config, b'{"p": {}}')
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                code = roundtrip.main(["p", "--check", "--config", config, "--work-dir", directory])
            return code, output.getvalue()

    def test_passes_when_nothing_is_broken(self):
        self.assertEqual(0, self.check()[0])

    def test_fails_on_any_broken_unit(self):
        code, output = self.check(failures={"a/B": {"status": "failed", "message": "B.java:1: oops"}})
        self.assertEqual(1, code)
        self.assertIn("unit a/B failed, 1 errors: B.java:1: oops", output)
        self.assertEqual(1, self.check(incomplete=["a/C"])[0])

    def test_fails_on_any_test_not_passing_and_shows_why(self):
        code, output = self.check(tests={"not_passing": ["a.BTest#one", "a.BTest#two", "a.CTest#one"],
                                         "samples": {"a.BTest": ["java.lang.VerifyError", "at a.B.run"]}})
        self.assertEqual(1, code)
        self.assertIn("a.BTest: 2 tests not passing\n    java.lang.VerifyError\n    at a.B.run", output)
        self.assertIn("a.CTest: 1 tests not passing\n    (skipped or not run)", output)
        code, output = self.check(tests={"ran": False, "not_passing": ["a.BTest#one"]})
        self.assertIn("1 tests not passing: not run", output)

    def test_fails_when_the_tests_did_not_complete(self):
        self.assertEqual(1, self.check(tests={"completed": False, "not_passing": []})[0])

    def test_fails_on_a_pipeline_error(self):
        self.assertEqual(1, self.check(error="clone failed")[0])

    def test_samples_one_failure_of_each_regressed_class(self):
        with tempfile.TemporaryDirectory() as directory:
            write(os.path.join(directory, "TEST-a.xml"),
                  b'<testsuite><testcase classname="a.T" name="old"><failure>old</failure></testcase>'
                  b'<testcase classname="a.T" name="bad"><error>boom\nat a.T</error></testcase></testsuite>')
            self.assertEqual({"a.T": ["boom", "at a.T"]},
                             roundtrip.failure_samples(directory, ["a.T#bad"]))


def report_of(failures=(), not_passing=None, **extra):
    units = failures if isinstance(failures, dict) else {unit: {} for unit in failures}
    result = {"failures": units, "incomplete": []}
    if not_passing is not None:
        result["tests"] = {"completed": True, "not_passing": list(not_passing)}
    result.update(extra)
    return result


class DifferentialTests(unittest.TestCase):
    def test_counts_only_what_the_change_adds_as_new(self):
        new, fixed = roundtrip.diff_issues(report_of(["a/B", "a/C"]), report_of(["a/C", "a/D"]))
        self.assertEqual(({"class a/D": 1}, {"class a/B": 1}), (new, fixed))
        base = report_of(not_passing=["T#a"])
        self.assertEqual({"test T#b": 1}, roundtrip.diff_issues(base, report_of(not_passing=["T#a", "T#b"]))[0])

    def test_counts_every_error_not_the_classes(self):
        base = report_of(failures={"a/B": {"errors": 5}})
        head = report_of(failures={"a/B": {"errors": 7}}, incomplete=["a/C"], markers={"a/C": 2})
        new, fixed = roundtrip.diff_issues(base, head)
        self.assertEqual(({"class a/B": 2, "class a/C": 2}, {}), (new, fixed))
        self.assertEqual((9, None), roundtrip.issue_counts(head))
        self.assertEqual({"class a/B": 4}, roundtrip.diff_issues(base, report_of(failures={"a/B": {"errors": 1}}))[1])

    def test_counts_what_a_fix_uncovers_as_new(self):
        new, fixed = roundtrip.diff_issues(report_of(["a/B"]), report_of(["a/C"]))
        self.assertEqual(({"class a/C": 1}, {"class a/B": 1}), (new, fixed))

    def test_adds_nothing_when_a_suite_runs_for_the_first_time(self):
        # While the base did not compile, none of its tests passed.
        base = report_of(["a/B"], not_passing=["T#a", "T#b", "T#c"])
        new, fixed = roundtrip.diff_issues(base, report_of(not_passing=["T#b"]))
        self.assertEqual(({}, {"class a/B": 1, "test T#a": 1, "test T#c": 1}), (new, fixed))
        # And a suite which stops running adds every test which passed.
        self.assertEqual({"class a/B": 1, "test T#a": 1, "test T#c": 1}, roundtrip.diff_issues(report_of(
            not_passing=["T#b"]), base)[0])

    def test_measures_a_suite_which_the_base_did_not_run(self):
        head = report_of(["a/B"], not_passing=["T#a"])
        self.assertEqual(({}, {}), roundtrip.diff_issues(report_of(["a/B"]), head))
        markdown = roundtrip.differential_report({"p (default)": head}, {"p (default)": report_of(["a/B"])},
                                                 ["p (default)"], {"p"}, "x")[1]
        self.assertIn("| :warning: | p (default) | 1 → 1 | not measured → 1 | 0 | 0 |", markdown)

    def test_marks_even_results_as_neutral(self):
        even = {"p (default)": report_of(["a/B"])}
        passed, markdown = roundtrip.differential_report(even, even, ["p (default)"], {"p"}, "x")
        self.assertTrue(passed)
        self.assertIn("## :heavy_minus_sign: Decompiler round trip", markdown)
        self.assertIn("| :heavy_minus_sign: | p (default) |", markdown)

    def test_counts_no_test_as_new_against_a_suite_which_did_not_run(self):
        base = report_of(["a/B"], not_passing=["T#a"])
        base["tests"]["ran"] = base["tests"]["completed"] = False
        # T#flaky failed on the original classes of the base run only.
        for head in (report_of(["a/B"], not_passing=["T#a", "T#flaky"]), report_of(not_passing=["T#flaky"])):
            self.assertEqual({}, roundtrip.diff_issues(base, head)[0])
        self.assertEqual({"class a/C": 1}, roundtrip.diff_issues(base, report_of(["a/B", "a/C"], not_passing=["T#a"]))[0])

    def test_marks_each_job_and_the_whole(self):
        current = {"p (default)": report_of(["a/B"]), "p (options)": report_of()}
        base = {"p (default)": report_of(), "p (options)": report_of()}
        expected = ["p (default)", "p (options)"]
        passed, markdown = roundtrip.differential_report(current, base, expected, {"p"}, "0123456789")
        self.assertFalse(passed)
        self.assertIn("## :x: Decompiler round trip", markdown)
        self.assertIn("**1 new errors**, 0 fixed, compared with `01234567`. Errors: 0 → **1**, target 0.", markdown)
        self.assertIn("| :x: | p (default) | 0 → 1 | not measured → not measured | 1 | 0 |", markdown)
        self.assertIn("| :heavy_minus_sign: | p (options) |", markdown)
        self.assertTrue(roundtrip.differential_report(base, current, expected, {"p"}, "x")[0])

    def test_needs_every_result(self):
        head = {"p (default)": report_of()}
        expected = ["p (default)"]
        self.assertFalse(roundtrip.differential_report({}, {}, expected, {"p"}, "x")[0])
        self.assertFalse(roundtrip.differential_report(head, {}, expected, {"p"}, "x")[0])
        # A new project has nothing to compare with, and neither has a base branch without results.
        self.assertTrue(roundtrip.differential_report(head, {}, expected, set(), "x")[0])
        self.assertTrue(roundtrip.differential_report(head, None, expected, {"p"}, "")[0])

    def test_reads_the_reports_of_the_jobs_and_writes_the_comment(self):
        with tempfile.TemporaryDirectory() as directory:
            for variant in ("default", "options"):
                write(os.path.join(directory, "head", "roundtrip-issues-p-%s" % variant, "report.json"),
                      json.dumps(report_of()).encode())
            config = os.path.join(directory, "projects.json")
            write(config, b'{"p": {}}')
            markdown = os.path.join(directory, "diff.md")
            with contextlib.redirect_stdout(io.StringIO()):
                code = roundtrip.main(["--config", config, "--diff", os.path.join(directory, "head"),
                                       "--markdown", markdown])
            self.assertEqual(0, code)
            with open(markdown, encoding="utf-8") as stream:
                self.assertTrue(stream.read().startswith("<!-- roundtrip-differential -->"))


class ReportingTests(unittest.TestCase):
    def test_renders_results_and_errors(self):
        markdown = roundtrip.render_markdown([
            {"project": "p", "units": 3, "recompiled": 1, "incomplete": ["a/I"],
             "failures": {"a/B": {"status": "compile-error", "message": "B.java:1: oops"}},
             "tests": {"total": 7, "not_passing": ["a.T#x"]}},
            {"project": "q", "error": "clone failed"},
        ])
        for expected in ("| p | 3 | 1 | 1 | 7 | 1 |", "B.java:1: oops", "not passing: `a.T#x`", "clone failed", "a/I"):
            self.assertIn(expected, markdown)

    def test_rejects_unknown_projects(self):
        with self.assertRaises(SystemExit):
            roundtrip.main(["no-such-project"])


if __name__ == "__main__":
    unittest.main()
