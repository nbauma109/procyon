import pathlib
import tempfile
import unittest

import modern_matrix_report as parity


class ModernMatrixReportTest(unittest.TestCase):
    def test_baseline_parity_and_improvements(self):
        base = {"A ecj-8 -g": ("pass", ""), "A javac-jdk-8 -g": ("pass", ""),
                "B ecj-8 -g": ("known", "compile")}
        head = {"A ecj-8 -g": ("pass", ""), "A javac-jdk-8 -g": ("fail", "decompile"),
                "B ecj-8 -g": ("pass", ""), "C ecj-8 -g": ("pass", "")}
        markdown, data = parity.report(base, head, set(head), "base", 1)
        self.assertIn("1/2 master successes reproduced (50.0%)", markdown)
        self.assertEqual(1, data["baseline_known_failures_now_passing"])
        self.assertEqual(1, data["new_combinations_passing"])
        self.assertEqual({"decompile": 1}, data["failure_checks"])
        self.assertEqual([], data["measurement_issues"])

    def test_missing_and_unavailable_are_not_counted_as_success(self):
        base = {"A ecj-8 -g": ("pass", ""), "B ecj-8 -g": ("pass", "")}
        head = {"A ecj-8 -g": ("skipped", "")}
        _, data = parity.report(base, head, set(base), "base", 0)
        self.assertEqual(0, data["reproduced"])
        self.assertEqual(2, data["baseline_unmeasured"])
        self.assertEqual(2, len(data["measurement_issues"]))

    def test_build_failure_without_reported_test_failure_is_invalid(self):
        base = {"A ecj-8 -g": ("pass", "")}
        _, data = parity.report(base, base, set(base), "base", 1)
        self.assertEqual(1, len(data["measurement_issues"]))

    def test_added_fixture_respects_release(self):
        base = {"A ecj-8 -g": ("pass", ""), "A ecj-21 -g": ("pass", "")}
        with tempfile.TemporaryDirectory() as directory:
            subdir = pathlib.Path(directory) / "correctness"
            subdir.mkdir()
            (subdir / "B.java.txt").write_text("// release: 21\n")
            self.assertEqual(set(base) | {"B ecj-21 -g"}, parity.expected_combinations(base, directory))

    def test_duplicate_outcomes_are_invalid(self):
        with tempfile.TemporaryDirectory() as directory:
            file = pathlib.Path(directory) / "results.tsv"
            file.write_text("A ecj-8 -g\tpass\t\nA ecj-8 -g\tpass\t\n")
            with self.assertRaises(ValueError):
                parity.read_tsv(file)


if __name__ == "__main__":
    unittest.main()
