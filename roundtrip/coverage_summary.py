"""Rank uncovered Java source lines in an aggregate JaCoCo report."""

import argparse
import xml.etree.ElementTree as ElementTree


def summarize(report, limit):
    rows = []
    covered = 0
    missed = 0
    partial = 0
    for package in report.iter("package"):
        for source in package.findall("sourcefile"):
            lines = source.findall("line")
            source_missed = sum(int(line.get("ci", 0)) == 0 for line in lines)
            source_partial = sum(int(line.get("ci", 0)) > 0 and
                                 (int(line.get("mb", 0)) > 0 or int(line.get("mi", 0)) > 0) for line in lines)
            source_covered = len(lines) - source_missed - source_partial
            covered += source_covered
            missed += source_missed
            partial += source_partial
            if source_missed or source_partial:
                rows.append((source_missed, source_partial, package.get("name") + "/" + source.get("name")))
    rows.sort(key=lambda row: (-(row[0] + row[1]), row[2]))
    total = covered + missed + partial
    if not total:
        raise ValueError("The coverage report contains no executable source lines")
    yield "## Coverage gap inventory"
    yield ""
    yield "Fully covered: %d/%d (%.2f%%); missed: %d; partially covered: %d" % (
        covered, total, 100.0 * covered / total, missed, partial)
    yield ""
    yield "Additional fully covered lines needed for 80%%: %d" % max(0, (4 * total + 4) // 5 - covered)
    yield ""
    yield "| Source file | Missed lines | Partially covered lines |"
    yield "|---|---:|---:|"
    for source_missed, source_partial, name in rows[:limit]:
        yield "| `%s` | %d | %d |" % (name, source_missed, source_partial)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report")
    parser.add_argument("--limit", type=int, default=50)
    options = parser.parse_args()
    if options.limit < 1:
        parser.error("--limit must be positive")
    report = ElementTree.parse(options.report).getroot()
    print("\n".join(summarize(report, options.limit)))


if __name__ == "__main__":
    main()
