#!/usr/bin/env python3
"""Measure modern-engine parity against the actual legacy matrix artifact.

Unlike the normal differential gate, baseline failures are migration work,
not a reason to fail the diagnostic run. Missing outcomes, unavailable
compilers and broken test execution are still CI failures.
"""

import argparse
import collections
import json
import pathlib
import re
import sys

import matrix_report


def read_tsv(path):
    outcomes = {}
    for number, line in enumerate(pathlib.Path(path).read_text(encoding="utf-8").splitlines(), 1):
        fields = line.split("\t")
        if len(fields) != 3 or len(fields[0].split()) != 3 or fields[1] not in (
                "pass", "fail", "known", "skipped"):
            raise ValueError(f"{path}:{number}: invalid matrix outcome")
        name, outcome, check = fields
        if name in outcomes:
            raise ValueError(f"{path}:{number}: duplicate combination {name}")
        outcomes[name] = (outcome, check)
    if not outcomes:
        raise ValueError(f"{path}: no outcomes")
    return outcomes


def expected_combinations(base, fixtures):
    # The legacy artifact defines the exact compiler/debug configurations.
    # Include the branch's supplemental fixtures, respecting minimum releases.
    options = {name.split(" ", 1)[1] for name in base}
    expected = set(base)
    for path in pathlib.Path(fixtures).glob("*/*.java.txt"):
        source = path.read_text(encoding="utf-8")
        release = re.search(r"^// release: (\d+)$", source, re.MULTILINE)
        minimum = int(release.group(1)) if release else 8
        case = path.name.removesuffix(".java.txt")
        for option in options:
            compiler = option.split()[0]
            if int(compiler.rsplit("-", 1)[1]) >= minimum:
                expected.add(f"{case} {option}")
    return expected


def family(name):
    return name.split()[1].rsplit("-", 1)[0]


def breakdown(names, head, group):
    rows = collections.defaultdict(collections.Counter)
    for name in names:
        rows[group(name)]["target"] += 1
        status = head.get(name, ("missing", ""))[0]
        rows[group(name)][status] += 1
    return {key: dict(row) for key, row in sorted(rows.items())}


def report(base, head, expected, base_commit, matrix_exit):
    target = {name for name, (status, _) in base.items() if status == "pass"}
    if not target:
        raise ValueError("the baseline has no successful combinations")
    reproduced = {name for name in target if head.get(name, ("missing", ""))[0] == "pass"}
    missing = expected - head.keys()
    unexpected = head.keys() - expected
    skipped = {name for name, (status, _) in head.items() if status == "skipped"}
    failed = {name for name in target if head.get(name, ("missing", ""))[0] in matrix_report.FAILING}
    fixed = {name for name, (status, _) in head.items()
             if status == "pass" and base.get(name, ("missing", ""))[0] in matrix_report.FAILING}
    extra_passes = {name for name, (status, _) in head.items() if name not in base and status == "pass"}
    counts = collections.Counter(status for status, _ in head.values())
    gaps = collections.Counter(head[name][1] for name in failed)
    by_family = breakdown(target, head, family)
    by_case = breakdown(target, head, lambda name: name.split()[0])
    issues = []
    if missing:
        issues.append(f"{len(missing)} expected combinations did not report an outcome")
    if unexpected:
        issues.append(f"{len(unexpected)} unexpected combinations (compiler configuration differs from baseline)")
    if skipped:
        issues.append(f"{len(skipped)} combinations skipped because a compiler/runtime was unavailable")
    if bool(matrix_exit) != bool(counts["fail"]):
        issues.append(f"Gradle exit {matrix_exit} does not match the recorded new failures ({counts['fail']})")
    result = {
        "base_commit": base_commit,
        "baseline_successes": len(target),
        "reproduced": len(reproduced),
        "remaining": len(target) - len(reproduced),
        "baseline_failures": len(failed),
        "baseline_unmeasured": len(target) - len(reproduced) - len(failed),
        "baseline_known_failures_now_passing": len(fixed),
        "new_combinations_passing": len(extra_passes),
        "expected": len(expected),
        "outcomes": dict(counts),
        "by_family": by_family,
        "by_case": by_case,
        "failure_checks": dict(gaps),
        "measurement_issues": issues,
    }
    lines = ["## Modern engine — full compiler-matrix parity", "",
             f"Baseline: `{base_commit}`.", "",
             f"**{len(reproduced)}/{len(target)} master successes reproduced "
             f"({100 * len(reproduced) / len(target):.1f}%).**", "",
             f"{len(failed)} baseline successes currently fail; "
             f"{result['baseline_unmeasured']} are unmeasured.", "",
             f"Full matrix: {counts['pass']} passed, {counts['fail']} failed, "
             f"{counts['known']} known failures, {counts['skipped']} unavailable, "
             f"{len(head)}/{len(expected)} expected outcomes recorded.", "",
             f"{len(fixed)} previously failing legacy combinations now pass; "
             f"{len(extra_passes)} new combinations pass.", "",
             "### By compiler family", "",
             "| Family | Master successes | Reproduced | Failing | Unmeasured |",
             "| --- | ---: | ---: | ---: | ---: |"]
    for key, row in by_family.items():
        bad = row.get("known", 0) + row.get("fail", 0)
        lines.append(f"| {key} | {row['target']} | {row.get('pass', 0)} | {bad} | "
                     f"{row['target']-row.get('pass', 0)-bad} |")
    lines += ["", "### By existing fixture (highest remaining count first)", "",
              "| Fixture | Reproduced | Master successes | Remaining |",
              "| --- | ---: | ---: | ---: |"]
    for key, row in sorted(by_case.items(), key=lambda pair: (-(pair[1]["target"] - pair[1].get("pass", 0)), pair[0])):
        passed = row.get("pass", 0)
        lines.append(f"| {key} | {passed} | {row['target']} | {row['target'] - passed} |")
    if gaps:
        lines += ["", "### Failing master successes by check", ""]
        lines += [f"- {check}: {count}" for check, count in gaps.most_common()]
        lines += matrix_report.table("Failing master combinations", failed, head)
    if fixed:
        lines += matrix_report.table("Previously failing master combinations now passing", fixed, base)
    if issues:
        lines += ["", "### Incomplete measurement", ""] + [f"- {issue}" for issue in issues]
    return "\n".join(lines) + "\n", result


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, help="legacy results.tsv")
    parser.add_argument("--head", required=True, help="modern results.tsv")
    parser.add_argument("--base-commit", required=True)
    parser.add_argument("--fixtures", required=True, help="matrix fixture root")
    parser.add_argument("--matrix-exit", required=True, type=int)
    parser.add_argument("--markdown", required=True)
    parser.add_argument("--json", required=True)
    options = parser.parse_args(arguments)
    try:
        base = read_tsv(options.base)
        head = read_tsv(options.head)
        markdown, result = report(base, head, expected_combinations(base, options.fixtures),
                                  options.base_commit, options.matrix_exit)
    except (OSError, ValueError) as error:
        print(f"Cannot measure parity: {error}", file=sys.stderr)
        return 1
    pathlib.Path(options.markdown).write_text(markdown, encoding="utf-8")
    pathlib.Path(options.json).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return bool(result["measurement_issues"])


if __name__ == "__main__":
    sys.exit(main())
