#!/usr/bin/env python3
"""Compare the static analyzer plugin's findings for one Sonar rule with SonarCloud's.

The plugin logs ``<module task header>`` followed by ``src/...java:LINE [java:SNNNN] message``
lines, so module-relative paths are re-rooted using the preceding ``> Task :<module>:...``
header. SonarCloud reports the same rule under ``javabugs:SNNNN`` (dataflow engine) while the
plugin reports ``java:SNNNN`` (symbolic execution), so both keys are matched by number.
"""

import argparse
import json
import re
import sys
import urllib.parse
import urllib.request

TASK = re.compile(r"^> Task :(\S+):staticAnalysis(Tests)?$")
FINDING = re.compile(r"^(src/\S+\.java):(\d+) \[java:(S\d+)\] (.*)$")


def read_local(log, rule):
    findings = {}
    module = None
    with open(log, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.rstrip("\n")
            task = TASK.match(line)
            if task:
                module = task.group(1)
                continue
            match = FINDING.match(line)
            if match and module and match.group(3) == rule:
                path = module + "/" + match.group(1)
                findings.setdefault((path, int(match.group(2))), match.group(4))
    return findings


def read_cloud(project, branch, rule):
    findings = {}
    page = 1
    while True:
        query = urllib.parse.urlencode({
            "componentKeys": project, "branch": branch, "ps": 500, "p": page,
            "resolved": "false", "rules": "java:%s,javabugs:%s" % (rule, rule)})
        with urllib.request.urlopen("https://sonarcloud.io/api/issues/search?" + query, timeout=60) as response:
            data = json.load(response)
        issues = data.get("issues", [])
        for issue in issues:
            if issue["rule"].split(":")[1] == rule:
                path = issue["component"].split(":", 1)[1]
                findings.setdefault((path, issue.get("line", 0)), issue["message"])
        if not issues or page * 500 >= data["paging"]["total"] or page >= 20:
            return findings
        page += 1


def read_cloud_revision(project, branch):
    query = urllib.parse.urlencode({"project": project, "branch": branch, "ps": 1})
    with urllib.request.urlopen("https://sonarcloud.io/api/project_analyses/search?" + query, timeout=60) as response:
        analyses = json.load(response).get("analyses", [])
    return analyses[0].get("revision") if analyses else None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--local", required=True, help="plugin log")
    parser.add_argument("--project", default="nbauma109_procyon")
    parser.add_argument("--branch", default="master")
    parser.add_argument("--rule", default="S2259")
    parser.add_argument("--revision", help="revision the plugin log was produced from")
    args = parser.parse_args()
    analyzed = read_cloud_revision(args.project, args.branch)
    if args.revision and analyzed != args.revision:
        print("WARNING: SonarCloud last analyzed %s, plugin analyzed %s; differences may be line drift."
              % (analyzed, args.revision))
    local = read_local(args.local, args.rule)
    cloud = read_cloud(args.project, args.branch, args.rule)
    both = sorted(set(local) & set(cloud))
    local_only = sorted(set(local) - set(cloud))
    cloud_only = sorted(set(cloud) - set(local))
    print("%s: local=%d cloud=%d exact-match=%d local-only=%d cloud-only=%d"
          % (args.rule, len(local), len(cloud), len(both), len(local_only), len(cloud_only)))
    for title, keys, source in (("matched", both, cloud), ("local only", local_only, local),
                                ("cloud only", cloud_only, cloud)):
        print("## " + title)
        for path, line in keys:
            print("%s:%d %s" % (path, line, source[(path, line)]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
