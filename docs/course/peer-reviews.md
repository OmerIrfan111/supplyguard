# Peer reviews

Written reviews of the merged pull requests #6 to #21 by Ali (GitHub account `nowayitsme-eng`),
for FINAL-CHECKLIST item 2.14. Each review was also posted on the pull request on GitHub, and the
link under each heading goes to it.

## How the reviews were done

- Each review reads the diff and the merged code on `main` against
  `docs/course/review-checklist.md`.
- Claims in a pull request description were checked against the code where that was possible, for
  example the response headers of the dashboard and the sandbox flags of the test runner.
- The build was **not** run for these reviews. Test and coverage numbers are quoted from the
  pull requests.
- #10 was closed (a Dependabot bump to Java 24) and #11 is still open, so neither has a review.
- A review ends with a verdict and with suggestions. Suggestions are not changes to the code; the
  open ones are collected in the last section.

## #6: Phase 5: concurrent engine, command executor and simulator

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/6#pullrequestreview-6356848038)

**Verdict:** would approve, with the follow-ups below.

**Checked:** contracts, thread safety, failing fast, safety, tests (from the description).

**What is good**
- `CommandExecutor.execute` checks the ledger before the adapter runs. A repeat is audited as DUPLICATE. If the adapter throws, a FAILED row is audited and the exception is rethrown so the queue retries. The javadoc has a real `@requires` (caller holds the lease) and `@ensures` (at most once).
- The thread-safety argument is written down and checkable: action keys contain the finding id, finding ids contain the repository, and the queue leases one event per repository at a time.
- `EventProcessor` reads the policy once per event from the holder's atomic reference, so one event never sees two policy versions.
- "Known limits" in the description are honest and specific.

**Suggestions**
1. Crash window: if `adapter.perform` succeeds and the process dies before `ledger.markDone`, the ledger stays STARTED and the retry performs the action again. The javadoc says adapters must be safe to call twice. Please add a "perform twice" test for each adapter (the fix-PR flow in #12 has markers; `ConsoleAdapter` and later adapters rely on the same rule).
2. "Ledger update and audit row are two transactions" should also appear in `docs/security-review.md` as a limit of the "append-only audit" claim: a crash between them gives a done action without an audit row.
3. The description says leases are not renewed yet. `EventQueue.renew` exists on `main` now; I did not trace whether every long handler calls it.
4. The PR is 137 files and about 11.6k lines because #2 to #5 were stacked into it, so it cannot be reviewed as one unit. For later work, please merge stacked PRs in order, or keep each PR to one phase.
