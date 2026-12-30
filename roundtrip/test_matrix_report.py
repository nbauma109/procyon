import pathlib
import tempfile
import unittest

import matrix_report


class MatrixReportTest(unittest.TestCase):
    def run_report(self, head, base=None):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for side, lines in (("head", head), ("base", base)):
                if lines is not None:
                    (root / side).mkdir()
                    (root / side / "results.tsv").write_text("".join(line + "\n" for line in lines))
            status = matrix_report.main(["--head", str(root / "head"), "--base", str(root / "base"), "--markdown", str(root / "diff.md")])
            return status, (root / "diff.md").read_text()

    def test_fails_on_a_combination_which_passed_on_the_base_branch_even_if_listed(self):
        status, markdown = self.run_report(["A javac-jdk-8 -g\tknown\tcompile"], ["A javac-jdk-8 -g\tpass\t"])
        self.assertEqual(1, status)
        self.assertIn("| A | compile | javac-jdk-8 (-g) |", markdown)

    def test_reports_fixed_and_new_combinations_without_failing(self):
        status, markdown = self.run_report(
            ["A ecj-8 -g\tpass\t", "B ecj-8 -g\tknown\tpretty"], ["A ecj-8 -g\tknown\tbehaviour"])
        self.assertEqual(0, status)
        self.assertIn("1 fixed, 1 new failing", markdown)

    def test_lists_the_failures_without_a_base(self):
        status, markdown = self.run_report(["A ecj-8 -g\tfail\tcompile"])
        self.assertEqual(0, status)
        self.assertIn("no results to compare with", markdown)

    def test_joins_consecutive_releases(self):
        names = ["ecj-8 -g", "ecj-9 -g", "ecj-10 -g", "ecj-12 -g", "javac-jdk-8 -g:none"]
        self.assertEqual("ecj-8..10, ecj-12 (-g); javac-jdk-8 (-g:none)", matrix_report.combinations_of(names))

    def test_fails_when_nothing_is_reported(self):
        status, markdown = self.run_report(None)
        self.assertEqual(1, status)
        self.assertIn("No outcomes", markdown)


if __name__ == "__main__":
    unittest.main()
