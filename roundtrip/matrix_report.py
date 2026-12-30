#!/usr/bin/env python3
"""Compares the outcomes of the compiler matrix of a pull request with those of its base branch.

The matrix writes one line per combination: "case compiler debug", the outcome
(pass, known, fail or skipped) and the check which failed, separated by tabs.
"""

import argparse
import collections
import pathlib
import sys

MARKER = "<!-- compiler-matrix-differential -->"
FAILING = ("known", "fail")


def read_outcomes(directory):
    """Returns the outcomes by combination, which are none if the matrix did not report any."""
    files = sorted(pathlib.Path(directory).rglob("results.tsv")) if directory else []
    outcomes = {}
    for file in files:
        for line in file.read_text(encoding="utf-8").splitlines():
            name, outcome, check = line.split("\t")
            outcomes[name] = (outcome, check)
    return outcomes


def ranges(compilers):
    """Writes consecutive releases of a compiler as a range, such as ecj-8..25."""
    releases = collections.defaultdict(list)
    for compiler in compilers:
        family, release = compiler.rsplit("-", 1)
        releases[family].append(int(release))
    result = []
    for family, numbers in sorted(releases.items()):
        numbers.sort()
        first = previous = numbers[0]
        for number in numbers[1:] + [None]:
            if number is None or number != previous + 1:
                result.append("%s-%d" % (family, first) if first == previous
                              else "%s-%d..%d" % (family, first, previous))
                first = number
            previous = number
    return result


def combinations_of(options):
    """Summarizes "compiler debug" combinations, joining the compilers which fail with the same options."""
    debug = collections.defaultdict(set)
    for option in options:
        compiler, level = option.split(" ")
        debug[compiler].add(level)
    compilers = collections.defaultdict(list)
    for compiler, levels in debug.items():
        compilers[" ".join(sorted(levels))].append(compiler)
    return "; ".join("%s (%s)" % (", ".join(ranges(names)), levels) for levels, names in sorted(compilers.items()))


def table(title, names, outcomes):
    """Lists the combinations of each case and check on one row."""
    rows = collections.defaultdict(list)
    for name in names:
        case, combination = name.split(" ", 1)
        rows[case, outcomes[name][1]].append(combination)
    lines = ["", "### %s: %d" % (title, len(names)), "", "| Case | Check | Combinations |", "| --- | --- | --- |"]
    for (case, check), combinations in sorted(rows.items()):
        lines.append("| %s | %s | %s |" % (case, check or "-", combinations_of(combinations)))
    return lines


def report(head, base, base_commit):
    """Returns the Markdown of the report and the combinations which the pull request breaks."""
    counts = collections.Counter(outcome for outcome, _ in head.values())
    lines = [MARKER, "## Compiler matrix", ""]
    lines.append("%d passed, %d known failures, %d new failures, %d skipped." % tuple(
        counts[outcome] for outcome in ("pass", "known", "fail", "skipped")))
    failing = [name for name, (outcome, _) in head.items() if outcome in FAILING]
    if not base:
        lines += ["", "The base branch has no results to compare with."]
        if failing:
            lines += table("Failing", failing, head)
        return "\n".join(lines) + "\n", []

    broken = [name for name in failing if base.get(name, ("",))[0] == "pass"]
    added = [name for name in failing if name not in base]
    fixed = [name for name, (outcome, _) in head.items()
             if outcome == "pass" and base.get(name, ("",))[0] in FAILING]
    removed = [name for name in base if name not in head]
    lines.append("Compared with %s: %d broken, %d fixed, %d new failing, %d removed." % (
        base_commit[:8] or "the base branch", len(broken), len(fixed), len(added), len(removed)))
    if broken:
        lines += table("Broken by this pull request", broken, head)
    if fixed:
        lines += table("Fixed by this pull request", fixed, base)
    if added:
        lines += table("New combinations which fail", added, head)
    if removed:
        lines += table("Removed", removed, base)
    return "\n".join(lines) + "\n", broken


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--head", required=True, help="directory of the outcomes of the pull request")
    parser.add_argument("--base", help="directory of the outcomes of the base branch, if it has any")
    parser.add_argument("--base-commit", default="")
    parser.add_argument("--markdown", required=True, help="file which receives the report")
    options = parser.parse_args(arguments)

    head = read_outcomes(options.head)
    markdown, broken = report(head, read_outcomes(options.base), options.base_commit)
    if not head:
        # A matrix which reports nothing must not pass for one without failures.
        markdown += "\n**No outcomes were reported.**\n"
    pathlib.Path(options.markdown).write_text(markdown, encoding="utf-8")
    return 1 if broken or not head else 0


if __name__ == "__main__":
    sys.exit(main())
