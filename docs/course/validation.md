# Verification and validation

- **Verification** asks: *did we build the system right?* Does the code meet its specification
  (contracts, invariants, requirements)?
- **Validation** asks: *did we build the right system?* Does it do what its users need, in the
  situations described by the use cases?

SupplyGuard does both. Verification is mostly automated; validation needs the use cases, the
demonstration and, for some parts, real accounts.

## Verification

| Technique | Where | What it shows |
| --- | --- | --- |
| Static checking | `-Xlint:all` with warnings as errors, SpotBugs, Javadoc doclint, Spotless | Type errors, unsafe patterns, rep exposure (`EI_EXPOSE_REP`), missing docs fail the build |
| Contract check | `quality/ContractTagsTest` | Every public method states `@requires` and `@ensures` |
| Unit tests with partitions | 60+ test classes, each listing partitions and boundaries | Each method meets its spec on every partition |
| Runtime assertions | `assert checkRep()` in every ADT method; tests run with `-ea` | Rep invariants hold before and after each operation |
| White-box tests | `@Tag("whitebox")`, guided by the JaCoCo branch report | Internal branches and rep exposure |
| Concurrency stress | `EngineConcurrencyTest`, `ClaimRaceTest` | No lost or repeated work, no torn policy reads |
| Coverage | JaCoCo: 89.6% lines, 75.5% branches at phase 8 | How much code the tests exercise (not correctness) |
| Security scans | CodeQL, gitleaks in CI | No known vulnerable patterns or committed secrets |

## Validation against the use cases

Each use case from the SRS is run as a whole scenario in `app/EndToEndTest`, with the real
pipeline and mocks only at the outside edges (GitHub, advisory feed, model, chat).

| Use case | Scenario | Expected by the user | Test | Result |
| --- | --- | --- | --- | --- |
| UC-1 | A push adds a vulnerable, reachable package | A tested fix PR, a GitHub alert and a Slack message, all explained in the audit | `t81_uc1PushToPullRequestAndAlertsWithEveryStepAudited` | Pass (mocks) |
| UC-2 | A new advisory names a package a repository uses | A ticket or PR for that repository only | `t82_uc2NewAdvisoryReachesTheRepository` | Pass (mocks) |
| UC-3 | Every upgrade fails its tests | One retry, then a ticket and an alert; no branch left | `t82_uc3FailedFixIsRetriedThenTicketedAndAlerted` | Pass (mocks) |
| UC-4 | A day passes | One report per date, saved and sent | `t82_uc4ReportAndUc5PolicyUpdate`, `DailyReportTest` | Pass |
| UC-5 | An operator changes the policy | Invalid text refused with line numbers, valid text active at once | `t82_uc4ReportAndUc5PolicyUpdate`, `PolicyHolderTest` | Pass |
| NFR-1 | 200 dependencies | Decision in under 2 minutes | `t88_twoHundredDependenciesDecideInUnderTwoMinutes` | Pass, about 0.5 to 1.5 s |
| NFR-5 | Slack is down | Alerts wait and retry; pipeline goes on | `t84_chatOutageDoesNotStopThePipeline` | Pass |

## What only real use can validate

Tests with mocks verify our side of each interface. They cannot show that GitHub, Slack or a model
behave the way our mocks assume. These validation steps need real accounts and are **not done
yet**:

- T7.10: a real push to a demo repository produces a real pull request. **Partly done:** on
  17 December 2026 the running agent opened a real pull request whose tests passed in Docker
  (https://github.com/OmerIrfan111/supplyguard-demo/pull/11). An advisory check started it, not a push.
- T8.9: a real alert arrives in GitHub and Slack and is readable by the team.
- T8.10: an overnight run shows no crash and no steady memory growth. **Partly done:** three
  soak runs of 85 to 112 minutes (`scripts/soak.ps1`, seed 7, rate 20, 4 workers). The first
  two found BUG-4 and BUG-5 (`docs/course/bugs.md`). The third, with both fixes, ran
  105 minutes with no errors: all 66 532 events were done at a level pace of about 634 a
  minute, and memory stayed flat (median 255 MB). It was not an overnight run.

  A fourth run, meant to last 8 hours (576 000 events, rate 20, port 8095), started on
  17 December 2026 at 16:45 on the build with BUG-1 to BUG-18 fixed. The laptop went into
  standby for 34 minutes in the third hour, and Windows restarted at 20:45 without a clean
  shutdown (Kernel-Power event 41), which ended the run. In about 153 minutes of running time it
  finished 98 338 events, about 643 a minute, the same level pace as run 3. No event was given up,
  one was in progress when the laptop restarted, and the logs have no error or `AssertionError`.
  Memory did not grow: median 246 MB, highest 438 MB in the first hour, about 232 MB in the last.
  This is still not an overnight run.
- T6.8: a real model's answers are checked against hand-labelled findings.
- T9.1: a teammate installs from the README on a clean machine without help.

The demonstration (`docs/demo/demo-script.md`) is the main validation with users: the offline
simulator first, then a live push if the accounts are ready.
