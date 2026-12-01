#!/usr/bin/env python3
"""Reconcile the old in-repo copy of the cql-tests XML against the cql-tests submodule.

Every test of the old copy (the "baseline") gets exactly one row in reconciliation.csv:

    baseline_id,state,upstream_id,detail,source

States:
  upstream   the same ID exists in the submodule
  renamed    the test exists upstream under another ID (upstream_id)
  retired    the test was removed upstream
  copy_only  the test is not upstream; the old copy is the only place it is still covered

What is derived from the XML (nothing is taken on trust):
  * the baseline IDs (every <test> of the old copy),
  * whether an ID exists in the submodule,
  * for shared IDs, whether expression/outputs/invalid are identical and whether only the
    version/capability metadata differs.

What cannot be derived comes from decisions.csv (same columns as the output): the commit history
behind each content difference, rename targets, retirement reasons and the copy_only judgements
(upstream-pr-candidate, held, dropped, spec-unclear). Tests whose content or version range
differs, tests that are not upstream, and tests with a decisions row must all be covered there;
the script fails otherwise.

Test IDs use the harness form: cql/<file without .xml>/<group name>/<test name>.

Usage:
    python3 reconcile.py SUBMODULE_CQL_DIR OLD_COPY_DIR [--decisions FILE] [--out FILE]
                         [--write-manifest FILE]

    SUBMODULE_CQL_DIR  conformance/cql-tests/tests/cql
    OLD_COPY_DIR       the old copy, engine-fhir/src/jvmTest/resources/org/hl7/fhirpath/cql
                       (re-create it from commit e31ffe807 with `git archive` once it is deleted)

Defaults: --decisions and --out are next to this script. --write-manifest regenerates
baseline-manifest.txt (sorted, with its 2-line header); without it the manifest is not touched.
Stdlib only; Python 3.8+.
"""

import argparse
import csv
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = "{http://hl7.org/fhirpath/tests}"
COLUMNS = ["baseline_id", "state", "upstream_id", "detail", "source"]
STATES = {"upstream", "renamed", "retired", "copy_only"}
MANIFEST_HEADER = (
    "# Baseline: tests of the old copy at engine-fhir/src/jvmTest/resources/org/hl7/fhirpath/cql/\n"
    "# Source commit e31ffe807 (cqframework/clinical_quality_language main). One harness-form ID per line.\n"
)


ENGINE_CQL_VERSION = "1.5.3"  # keep in sync with ENGINE_CQL_VERSION in CqlTestsSupport.kt


def _parts(version):
    out = []
    for p in version.strip().split("."):
        try:
            out.append(int(p.strip()))
        except ValueError:
            out.append(0)
    return out


def compare_versions(a, b):
    x, y = _parts(a), _parts(b)
    n = max(len(x), len(y))
    x += [0] * (n - len(x))
    y += [0] * (n - len(y))
    return (x > y) - (x < y)


def applies(info):
    """cql-tests-runner rule, as in CqlVersions.applies: only the test's own version/versionTo."""
    v, vt = info["version"], info["version_to"]
    return (not (v or "").strip() or compare_versions(ENGINE_CQL_VERSION, v) >= 0) and (
        not (vt or "").strip() or compare_versions(ENGINE_CQL_VERSION, vt) <= 0
    )


def range_unchanged(old, new):
    """versionTo must be equal; a changed version only counts as metadata if applicability holds."""
    if old["version_to"] != new["version_to"]:
        return False
    return old["version"] == new["version"] or applies(old) == applies(new)


def with_applicability(rows, upstream):
    """Prefix 'not applicable to 1.5.3: <attrs>' on upstream/renamed rows whose target never runs."""
    out = []
    for r in rows:
        if r[1] in ("upstream", "renamed") and r[2] in upstream and not applies(upstream[r[2]]):
            t = upstream[r[2]]
            if "not applicable" not in r[3].lower():
                prefix = "not applicable to %s: version=%s versionTo=%s" % (
                    ENGINE_CQL_VERSION, t["version"], t["version_to"])
                keep = r[3] and not r[3].startswith(("identical", "upstream added version"))
                r = [r[0], r[1], r[2], prefix + ("; " + r[3] if keep else ""), r[4]]
        out.append(r)
    return out


def norm(text):
    return " ".join((text or "").split())


def load_dir(directory):
    """Returns {harness id: info} for every test below directory/*.xml."""
    tests = {}
    for path in sorted(Path(directory).glob("*.xml")):
        root = ET.parse(path).getroot()
        file_name = path.name[: -len(".xml")]
        for group in root.findall(NS + "group"):
            for test in group.findall(NS + "test"):
                test_id = "cql/%s/%s/%s" % (file_name, group.get("name", ""), test.get("name"))
                if test_id in tests:
                    sys.exit("duplicate test id in %s: %s" % (directory, test_id))
                expr = test.find(NS + "expression")
                outputs = [(norm(o.text), o.get("type"), o.get("name")) for o in test.findall(NS + "output")]
                caps = lambda e: sorted(c.get("code") for c in e.findall(NS + "capability"))
                tests[test_id] = {
                    "content": (
                        norm(expr.text) if expr is not None else None,
                        expr.get("invalid") if expr is not None else None,
                        outputs,
                    ),
                    "version": test.get("version"),
                    "version_to": test.get("versionTo"),
                    "meta": (test.get("version"), test.get("versionTo"), caps(test),
                             group.get("version"), group.get("versionTo"), caps(group)),
                }
    return tests


def read_decisions(path):
    rows = {}
    with open(path, newline="", encoding="utf-8") as f:
        lines = [l for l in f if not l.startswith("#")]
    for row in csv.DictReader(lines):
        if list(row.keys()) != COLUMNS:
            sys.exit("%s: unexpected columns %s" % (path, list(row.keys())))
        if row["baseline_id"] in rows:
            sys.exit("%s: duplicate decision for %s" % (path, row["baseline_id"]))
        rows[row["baseline_id"]] = row
    return rows


def main():
    here = Path(__file__).resolve().parent
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("submodule_dir")
    ap.add_argument("old_copy_dir")
    ap.add_argument("--decisions", default=str(here / "decisions.csv"))
    ap.add_argument("--out", default=str(here / "reconciliation.csv"))
    ap.add_argument("--write-manifest", metavar="FILE")
    args = ap.parse_args()

    upstream = load_dir(args.submodule_dir)
    baseline = load_dir(args.old_copy_dir)
    decisions = read_decisions(args.decisions)
    errors = []

    for d in decisions:
        if d not in baseline:
            errors.append("decision for unknown baseline id: %s" % d)

    rows = []
    for test_id in sorted(baseline):
        old = baseline[test_id]
        dec = decisions.get(test_id)
        if test_id in upstream:
            new = upstream[test_id]
            content_same = old["content"] == new["content"]
            range_same = range_unchanged(old, new)
            if content_same and range_same and dec is None:
                detail = "identical" if old["meta"] == new["meta"] else "upstream added version/capability metadata"
                rows.append([test_id, "upstream", test_id, detail, ""])
            elif dec is None:
                errors.append("content or versionTo differs but no decision: %s" % test_id)
            elif dec["state"] != "upstream":
                errors.append("%s is upstream but decision says %s" % (test_id, dec["state"]))
            else:
                rows.append([test_id, "upstream", test_id, dec["detail"], dec["source"]])
        else:
            if dec is None:
                errors.append("not upstream and no decision: %s" % test_id)
            elif dec["state"] == "upstream":
                errors.append("%s is not upstream but decision says upstream" % test_id)
            elif dec["state"] not in STATES:
                errors.append("%s: unknown state %s" % (test_id, dec["state"]))
            elif dec["state"] == "renamed" and dec["upstream_id"] not in upstream:
                errors.append("%s: rename target not in submodule: %s" % (test_id, dec["upstream_id"]))
            elif dec["state"] in ("copy_only", "retired") and not dec["detail"].strip():
                errors.append("%s: empty detail" % test_id)
            else:
                up = dec["upstream_id"] if dec["state"] == "renamed" else ""
                rows.append([test_id, dec["state"], up, dec["detail"], dec["source"]])

    rows = with_applicability(rows, upstream)
    for r in rows:
        if r[1] in ("upstream", "renamed") and r[2] not in upstream:
            errors.append("target missing from the submodule: %s -> %s" % (r[0], r[2]))

    # Everything is validated; only now touch the output files.
    if errors:
        sys.exit("\n".join(errors))

    if args.write_manifest:
        with open(args.write_manifest, "w", encoding="utf-8", newline="\n") as f:
            f.write(MANIFEST_HEADER)
            f.writelines(i + "\n" for i in sorted(baseline))

    with open(args.out, "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(COLUMNS)
        w.writerows(rows)

    counts = {}
    for r in rows:
        counts[r[1]] = counts.get(r[1], 0) + 1
    print("rows: %d (baseline %d, upstream tests %d)" % (len(rows), len(baseline), len(upstream)))
    for state in sorted(counts):
        print("  %-10s %d" % (state, counts[state]))
    print("  not applicable to %s: %d" % (ENGINE_CQL_VERSION, sum(1 for r in rows if "not applicable" in r[3])))


if __name__ == "__main__":
    main()
