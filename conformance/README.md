# CQL conformance (cql-tests)

## What this is

The engine is checked against the upstream [cql-tests](https://github.com/cqframework/cql-tests) suite, which is
pulled in as a git submodule. This directory holds the submodule and the bookkeeping that goes with it.

```text
conformance/
  README.md                       this file
  cql-tests/                      git submodule, pinned to a cqframework/cql-tests commit (read-only)
  known-failures.txt              baseline of tests the engine currently fails: <test id> | <reason>
  coverage/
    baseline-manifest.txt         the 1773 test IDs of the old in-repo copy (sorted)
    reconciliation.csv            one row per baseline ID: where its coverage lives now
    decisions.csv                 hand-maintained judgements that feed reconcile.py
    reconcile.py                  regenerates reconciliation.csv (stdlib Python)
```

The harness lives in `engine-fhir/src/jvmTest/kotlin/org/cqframework/cql/conformance/`. It is opt-in
(`./gradlew :engine-fhir:cqlTests`) and is not part of `jvmTest` or `check`. Test IDs have the form
`cql/<file without .xml>/<group name>/<test name>`.

## Where things started

The engine repository was merged into this one in #854 (December 2022). That brought a copy of the test XML to
`engine-fhir/src/jvmTest/resources/org/hl7/fhirpath/cql/` (originally under `Src/java/`, moved by #1797 and #1812).
Later PRs edited the copy in place. From `git log` over the directory and its earlier paths: #854, #1111, #1346,
#1353, #1368, #1369, #1371, #1387, #1391, #1393, #1396, #1398, #1399, #1526, #1530, #1531, #1535, #1551, #1556,
#1576, #1578, #1668, #1755, #1774, #1790, #1796, #1802, #1804, #1806, #1843 and #1849 (merged as #1863).

At cql-tests commit `0a8f7d3` (the current pin):

- The copy has 1773 tests; upstream has 2043.
- The copy has no `CqlQueryTests.xml`.
- The old harness (`CQLOperationsR4Test.kt`) has 40 skip entries for `cql/` tests. All of them exist in the copy,
  but 4 name tests that upstream does not have: `CqlTypesTest/Time/TimeUpperBoundMillis` (renamed upstream to
  `TimeMillisParsing`) and the three copy-only `ValueLiteralsAndSelectors/Decimal/*10Pow20` tests. Those three
  copy-only tests are skipped by the old harness, so the old copy never ran them.
- Schema drift: the engine builds two generated model packages. The old one (`org.hl7.fhirpath.tests`) is generated
  from the schema next to the FHIRPath test files and is still used by `TestFhirPath.kt`. The new one
  (`org.hl7.cqltests.model`) is generated from `conformance/cql-tests/tests/testSchema.xsd`. The upstream schema is
  not a superset of the old one: it adds `capability`, `versionTo`, `library`, `skipStaticCheck` and more `invalid`
  and `mode` values, but removes `context` and `checkOrderedFunctions`, renames `loose` to `lenient` and
  `quantity` to `Quantity`, and drops `long`. Loading the FHIRPath files with the new classes would silently change
  one test's output type, so the two packages stay separate.

## How we ensured no coverage was dropped

`coverage/reconciliation.csv` has exactly one row per baseline ID, with columns
`baseline_id,state,upstream_id,detail,source`. `reconcile.py` derives what it can from the XML (which IDs exist in
the submodule, and whether content or only version/capability metadata differs) and takes the rest from
`decisions.csv`.

| State | Meaning | Rows |
| --- | --- | ---: |
| `upstream` | the same ID exists in the submodule | 1699 |
| `renamed` | exists upstream under another ID (`upstream_id`) | 24 |
| `retired` | removed upstream | 3 |
| `copy_only` | not upstream; still covered by the old copy | 47 |
| Total | | 1773 |

Of the 1699 `upstream` rows, 1551 differ only in version/capability metadata that upstream added. The other 148,
plus the 24 renamed, 3 retired and 47 copy-only tests, make up the 222 tests whose content or version range
differs. Their classification, from the commit history of both sides:

| Class | Tests | Meaning |
| --- | ---: | --- |
| `upstream_newer` | 129 | upstream changed after the copy was taken; the copy is stale |
| `copy_local_addition` | 47 | added to the copy only (the `copy_only` rows) |
| `renamed_upstream` | 24 | `renamed` rows |
| `copy_local_fix` | 15 | the copy was rewritten locally (12 equivalent `not exists(...)` rewrites from #1525, 2 where upstream is correct, 1 `.substring` workaround) |
| `both_changed` | 4 | both sides changed; a CQL 1.5.3 versus 2.0 split with an open upstream issue |
| `removed_upstream` | 3 | `retired` rows |

The 47 copy-only additions:

- 20 are candidates for a future cql-tests PR (`upstream-pr-candidate`): 11 `is` tests from #1755, three `ToChars`
  tests, three list tests from #1525, two ratio tests from #1575 and one `Long` equivalence test. Each is checked
  against the CQL specification text. None has been proposed yet.
- 1 (`ToChars/ToCharsMalformed`) is `spec-unclear`; the specification never defines the CQL-level signature.
- 3 are `dropped`: the Decimal `*Pow20ToZeroOneStep*` tests depend on implementation precision.
- 10 are `held: overlaps <link>` because open upstream work covers the same ground. Each link points to the open
  issue or PR; recheck it before proposing the test.
- 13 keep their provenance verdict in `detail` (mostly `unclear`).

`copy_only` tests stay covered by the old copy until they are upstreamed or explicitly retired.

The old and new harnesses differ in one way worth knowing. The old harness passes a test marked invalid when it
returns a result instead of failing. The new harness fails it. Some tests that passed before can therefore show as
known failures now; they are listed in `known-failures.txt`.

Rule: the old copy may be deleted only when no `copy_only` row remains without either an upstream PR merged (the row
becomes `upstream` or `renamed`) or an explicit retirement (the row becomes `retired` with a reason). The coverage
test (`CqlTestsCoverageAccountingTest`, run by `cqlTests`) fails if a baseline ID has no row or has duplicate rows,
if a state is unknown, if an `upstream` or `renamed` row names an ID the submodule does not contain, if that ID does not apply to
CQL 1.5.3 and the row's `detail` does not say "not applicable" (`reconcile.py` writes `not applicable to 1.5.3: ...`
for such rows), or if a `copy_only` or `retired` row has an empty `detail`. Its parser has unit tests that run in `jvmTest`.

To regenerate the CSV after editing `decisions.csv` (while the old copy is still in the repository):

```sh
python3 conformance/coverage/reconcile.py conformance/cql-tests/tests/cql \
  engine-fhir/src/jvmTest/resources/org/hl7/fhirpath/cql \
  --decisions conformance/coverage/decisions.csv --out conformance/coverage/reconciliation.csv
```

## Baseline numbers and known failures

At cql-tests `0a8f7d3`:

| Metric | Count |
| --- | ---: |
| Upstream tests | 2043 |
| Apply to CQL 1.5.3 | 2015 |
| Pass | 1938 |
| Known failures | 77 |
| Excluded by `versionTo="1.3"` | 1 |
| CQL 2.0 only (listed as not supported) | 27 |

How a test is checked: the harness translates a library with two separate defines, `Actual` (the test
expression) and `Expected` (the output), using the translator API and its error list. If that translates, it adds
`Eq` (`Actual = Expected`) and `Eqv` (`Actual ~ Expected`) and, when this second library translates too, evaluates
it once and uses CQL's own semantics, including implicit conversions: `Eq` true passes, and a null `Eq` falls back
to `Eqv`. When the second library does not translate (a static type mismatch such as an Integer expression with an
Interval output) or throws only in `Eq`/`Eqv`, the runtime values of the first library are compared in Kotlin with
the engine's `Equal` and then `Equivalent` evaluators. Either way an expected `null` requires a null result and an
expected `{ }` requires a non-null empty list. If `Expected` itself fails to compile or evaluate, the test fails
with a `harness:` reason and is listed separately in the summary. `invalid` tests only define `Actual`. The summary
counts how many tests used each comparison (1958 typed, 19 runtime fallback at the pin).

`known-failures.txt` records the failures at the pin, with no diagnosis. Each line is `<test id> | <reason>`; `#`
comments and blank lines are ignored. A failing test that is not listed fails the run. A listed test that now
passes is reported as "now passing" and should be removed from the file. A listed ID that no longer exists, or that exists
but is not run for CQL 1.5.3 (excluded by the version rule or 2.0 only), is reported as "stale" ("not run:
<reason>"). Both reports appear in the summary.

## Day-to-day

Clone with the submodule, or fetch it into an existing clone:

```sh
git clone --recurse-submodules <repository-url>
git submodule update --init conformance/cql-tests
```

Run the suite and read the summary:

```sh
./gradlew :engine-fhir:cqlTests
cat engine-fhir/build/reports/cql-tests/summary.md
```

Without the submodule the task stops with the command above. The summary has the counts, a per-file table, and the
unexpected failures, now-passing tests and stale entries.

To bump the pin:

```sh
git -C conformance/cql-tests fetch
git -C conformance/cql-tests checkout <commit>
./gradlew :engine-fhir:cqlTests
```

Then update `known-failures.txt` (add new failures, remove fixed ones), review the reconciliation if tests moved,
and commit the new pointer together with those edits. Dependabot also proposes pin bumps weekly.

When a fix needs a test change, open the PR against cql-tests first, then bump the pin once it merges. Do not edit
files inside the submodule.

## CQL version

The engine targets CQL 1.5.3 (`ENGINE_CQL_VERSION` in `CqlTestsSupport.kt`). The rule follows cql-tests-runner:
only a test's own `version` and `versionTo` count; a test applies when `version <= 1.5.3 <= versionTo`, comparing
dotted numbers with zero padding. Group-level and file-level attributes are ignored. At the pin this excludes the
one `versionTo="1.3"` test; the five `versionTo="1.5.3"` tests apply.

Tests with `version` 2.0 or later are listed in the summary as not supported (27 at the pin). They are not
failures.

## CI

`.github/workflows/cql-tests.yml` runs on pull requests, pushes to `main`, manual dispatch and nightly. It needs no
secrets and only has `contents: read`, because fork PRs get a read-only token.

- `pinned` checks out with submodules, runs `./gradlew :engine-fhir:cqlTests`, appends the summary to the job
  summary and uploads the results and summary as an artifact.
- `latest` (nightly and manual only) first moves the submodule to cql-tests `main` HEAD and records the
  upstream commit, so drift shows up before a pin bump.

### Path to blocking

1. Stage 1 (now): report only. Both jobs have `continue-on-error: true`; the check never blocks a merge.
2. Stage 2: remove `continue-on-error` from `pinned` so it fails on unexpected failures only. Known failures stay
   non-blocking.
3. Stage 3: make `pinned` a required check, then delete the old copy once no `copy_only` row is left unresolved
   (see the rule above).
