# Peer reviews

Written reviews of the merged pull requests #6 to #28 by Ali (GitHub account `nowayitsme-eng`),
for FINAL-CHECKLIST item 2.14. Each review was also posted on the pull request on GitHub, and the
link under each heading goes to it.

## How the reviews were done

- Each review reads the diff and the merged code on `main` against
  `docs/course/review-checklist.md`.
- Claims in a pull request description were checked against the code where that was possible, for
  example the response headers of the dashboard and the sandbox flags of the test runner.
- **How AI was used.** An AI assistant (Claude, from Anthropic) wrote the first drafts of all 14
  reviews and typed the commits of this log, working in Ali's session. It read the pull request
  descriptions, the diffs and the merged code. The first drafts were posted to GitHub from Ali's
  account before Ali had read them. Afterwards the assistant showed Ali each point together with
  the code behind it, and the reviews of #6 to #17 were corrected on Ali's answer, point by
  point. For #18 to #20, Ali asked the assistant to apply the remaining corrections without
  further questions, and #21 was checked and left unchanged. The seven reviews of #22 to #28 were
  written by the assistant after Ali was asked by the team to post them, from the code on `main`, and
  posted on 17 December 2026 without Ali reading them first. Points that the code did not back up
  were corrected or removed on GitHub and on this page. Claims that come from the pull request
  description and were not checked by the assistant, such as coverage numbers, are marked as
  such. Anything Ali checked personally is not recorded here, and should be added by Ali.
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
1. Crash window: if `adapter.perform` succeeds and the process dies before `ledger.markDone` (`CommandExecutor.java` lines 98 and 113), the ledger stays STARTED and the retry performs the action again. The real adapters are already covered (`GitHubActionAdapterTest.t77` for tickets, `FixPrFlowTest.t76` for fix PRs), so this is a reminder that any new adapter must be safe to call twice.
2. Minor: `docs/course/concurrency.md` ("Known limits") already records that the ledger update and the audit row are two transactions. A one-line cross-reference from `docs/security-review.md` would help readers of the security document.
3. **Leases are never renewed.** The description says phase 6 must renew them. `EventQueue.renew` has no caller in `src/main/java`; it is only called in `EventQueueTest`. The lease is 5 minutes (`EventQueue.LEASE`), but the real sandbox runs get 10 minutes for the install step and 10 for the test step (`OpsCommands`, `new DockerTestRunner(...)`). `claim()` re-queues every expired lease first, so a slow fix flow can lose its lease while it is still running, and a second worker can claim the same event. That breaks the "one event per repository at a time" argument above. Please call `renew` from long handlers, or set the lease longer than the longest sandbox run.
4. The PR is 137 files and about 11.6k lines because #2 to #5 were stacked into it, so it cannot be reviewed as one unit. For later work, please merge stacked PRs in order, or keep each PR to one phase.

## #7: CI: CodeQL security analysis and Dependabot

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/7#pullrequestreview-6356849059)

**Verdict:** would approve, with small suggestions.

**Checked:** safety, least privilege, supply-chain consistency.

**What is good**
- `codeql.yml` sets `permissions: contents: read` for the whole workflow and adds `security-events: write` only on the analyze job.
- It uses `security-extended` queries, runs on pull requests, on pushes to `main` and weekly, and needs no build step (`build-mode: none`).
- Dependabot covers Maven, GitHub Actions and Docker, groups minor and patch updates, and limits open PRs.

**Suggestions**
1. Actions are referenced by moving tags (`actions/checkout@v7`, `github/codeql-action/init@v4`, same in `ci.yml`), not by commit SHA. For a project about supply-chain safety, pinning by SHA would be consistent, and the `github-actions` Dependabot entry already in this PR would keep the SHAs current.
2. `docs/security-review.md` (line 14) says CodeQL runs with `security-and-quality`, but `codeql.yml` uses `security-extended`. Please make the two agree. The settings turned on in the repository (Dependabot alerts, automatic security-fix PRs, secret scanning, push protection) are in the PR text but not in `security-review.md`; one line there would show a reader that they exist.
3. There is no ignore rule for Java major versions, so Dependabot opened #10 (Temurin 24), which had to be closed. #13 added the rule later; it could have been here.

## #8: Read-only operator dashboard

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/8#pullrequestreview-6356850144)

**Verdict:** would approve.

**Checked:** safety, naming, tests, description against code.

**What is good**
- The security notes match the code in this PR: `DashboardServer` refuses a non-loopback address, answers only GET (405 otherwise), and sets `Content-Security-Policy`, `X-Content-Type-Options: nosniff` and `Referrer-Policy: no-referrer`. `app.js` has no `innerHTML`, `insertAdjacentHTML` or `outerHTML`. (The `Host` check and the POST endpoints on `main` were added later, in #22.)
- `AuditQueries` is read only, so the audit log stays append-only.
- The description says what was not tested (true phone width).

**Suggestions**
1. Note for the later `Host` check (added in #22, commit `bda6e2a`): no test expects its 421 reply, yet `docs/security-review.md` line 35 cites `DashboardServerTest` and `DashboardReposTest` as its evidence. Please add a test, or correct the evidence column.
2. The dashboard polls every 2 s and shares one database connection and one lock with the workers (WAL is already on, but every read still waits on `db.locked`). BUG-4 (#17) later showed `/api/summary` taking 49 s when a worker held that lock. A separate read-only connection would keep the dashboard responsive.
3. `docs/PRODUCT.md` and `docs/DESIGN.md` describe a light ledger theme that #15 later replaced. Please keep them in step when the look changes.

## #9: Phase 6: reachability analysis, guarded LLM, policy gate, advisory feed

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/9#pullrequestreview-6356851068)

**Verdict:** would approve, with the follow-ups below.

**Checked:** contracts, failing fast, safety (untrusted model text), tests (from the description).

**What is good**
- `PolicyGate.gate` returns the policy's decision unchanged. It computes `blocked` as the model's proposed action types minus the chosen ones, and the javadoc `@ensures` says exactly that. Model text goes through `TextSanitizer.clean` with a 2,000-character cap.
- The guard design is sound: strict JSON schema, daily budget, timeout, cache, and the model can never say "not reachable". Every failure becomes UNKNOWN.
- "Not done" lists the missing NVD source and T6.8 instead of hiding them.

**Suggestions**
1. A model failure leaves no trace. `GuardedLlmClient` already builds a reason for each failure (timeout, malformed reply, service failure, unexpected error) and returns it as `"No model verdict: <reason>"`, but nothing logs it, and `EventProcessor` audits model text only when an action is blocked, which never happens for a failed answer. A wrong API key therefore looks the same as a model that was unsure. Please log the reason (without the key or prompt text) at WARN, or add it to the audit trail.
2. No live Gemini, Ollama or GitHub call has been made; the response bodies are written by hand from the documentation. Please run one real call for each, and keep the real responses as test fixtures.
3. `PolicyGate` compares action types only. A model proposing "fix PR" for a different version than the policy chose is not reported as blocked. This is harmless, since proposals are only audited and never run, but a sentence in the javadoc would stop it being misread.
4. Branch coverage is 76.2% against the 85% target. A good place to add tests is the error branches of `GuardedLlmClient`.

## #12: Phase 7: webhook intake, GitHub client, tested fix pull requests, Docker sandbox

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/12#pullrequestreview-6356852058)

**Verdict:** would approve, with the follow-ups below.

**Checked:** safety (untrusted input, sandbox), contracts, magic numbers, tests.

**What is good**
- `WebhookServer.handle`: non-POST gets 405, an oversized body 413, the HMAC is checked before the JSON is parsed (401 on failure), `ping` gets 200, and only `push` is processed. The reflected event name is stripped with `replaceAll("[^a-z_]", "")`.
- `DockerTestRunner` runs the test step with `--network=none`, `--cap-drop=ALL`, `no-new-privileges`, memory, CPU and pid limits, passes an empty environment, and runs `docker kill` on timeout. npm installs use `--ignore-scripts` and pip uses `--only-binary`.
- The GitHub clients refuse writes outside `supplyguard/` before sending anything.

**Suggestions**
1. The sandbox images are floating tags. The defaults in `DockerTestRunner.defaults` are `node:22-alpine` and `python:3.12-slim`, and `config.example.yaml` uses `python:3.12-slim` and `node:22`. #26 later pinned the Semgrep image by digest (`SemgrepScanner.java`, line 40); the same should apply here, since a changed base image changes what runs your tests.
2. `--memory=2g`, `--cpus=2` and `--pids-limit=512` are hard-coded in `step`, and the webhook pool is `newFixedThreadPool(4)`. Please make them named constants or config.
3. Minor: a body over `MAX_BODY_BYTES` (1 MiB) gets a 413 with no log line. A WARN with the size would help if a delivery is ever rejected. (As far as I know GitHub does not redeliver failed deliveries automatically; this is from the GitHub documentation, not from this repo.)
4. `GitCheckout` has no automated test (stated in the PR). A small test with a local bare repository would cover it without network access.
5. T7.10 (a real push through a relay) is still open and should stay on the final checklist until done.

## #13: Phase 8: integration (alerts, reports, audit CLI, service wiring)

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/13#pullrequestreview-6356853150)

**Verdict:** would approve. Two issues are worth fixing before the demo; they are not blockers.

**Checked:** failing fast, contracts, magic numbers, safety, tests.

**What is good**
- `SlackNotifier` accepts only `https://hooks.slack.com`, escapes `&`, `<` and `>`, and its `toString` hides the secret path.
- `OutboxDispatcher` backs off at `1 min << min(attempts, 6)`, capped at one hour, and honours a longer rate-limit wait. A failing channel does not block the others.
- One report per date is enforced by a claim row (`INSERT OR IGNORE`), and missed dates are caught up oldest first.

**Issues**
1. **Head-of-line blocking.** `Outbox.due(100)` returns the oldest 100 due messages across all channels (`ORDER BY id LIMIT ?`), and `deliverDue` skips any channel without a deliverer. Slack is optional (`OpsCommands.java:321` adds its deliverer only if `SUPPLYGUARD_SLACK_WEBHOOK_URL` is set), but `policies/default.policy` has `alert(slack)` on its high and critical rules, so each such finding queues a SLACK message that is always due and never sent. After 100 of them, GitHub issues stop being delivered. `nfr5_channelWithoutDelivererStaysPending` tests one message, not a full batch. Fix: pass the channels that have a deliverer into `due`.
2. **A report can be lost.** `ReportScheduler.runDue` claims the date (`Reports.claim` commits before returning), then calls `publish`. If `save` throws (for example a disk or permission error on the `reports` folder), `Service.tick` logs it and the date stays claimed, so the next tick starts at the following day and that report is never retried. Please release the claim, or record the failure and retry, when `publish` fails. (The outbox already de-duplicates by `report|date|channel`, so a retry will not send twice.)

**Suggestions**
3. `RateLimitedException.from(..., Instant.now())` in `SlackNotifier` uses the wall clock while the other classes in this PR take a `Clock`. Inject the clock so the rate-limit test is deterministic.
4. Truncation at `MAX_TEXT` happens after escaping, so it can cut an entity such as `&amp;` in half.

## #14: Phase 9: documentation, traceability, security review and demo kit

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/14#pullrequestreview-6356854203)

**Verdict:** would approve; the documents are useful and honest.

**Checked:** that the documents match the repository. I ran these checks on the current `main`.
- Tags `phase-0` to `phase-8` exist and each points to the merge commit named in the `git-history.md` table; every commit hash quoted in that file exists.
- I extracted every file path written in backticks in `concept-mapping.md`, `traceability.md`, `security-review.md`, `demo-script.md` and `README.md`, and checked each against the tree. All exist except `config.yaml`, which the user creates at setup.
- The "Still needs the team" list is honest about open work.

**Suggestions**
1. `docs/course/git-history.md` is a hand-written snapshot (captured 11 December). It was correct when this PR merged, but its PR table, author counts and "Honest gaps" go stale with every later PR. A one-line "regenerate with" command, or a note that it is a dated snapshot at the top of each table, would help. (I updated it in follow-up commits.)
2. Counts such as test numbers appear in several files (`slides.md` and the PR texts here) and will drift. Prefer one source, ideally the Surefire report.
3. `docs/srs-1.1-changes.md` says the SRS PDF itself still needs editing. That open item should be on the team checklist (it is, from #15 on).

## #15: Neo-brutalist dashboard and final submission checklist

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/15#pullrequestreview-6356855277)

**Verdict:** would approve.

**Checked:** safety (CSP, untrusted data), naming, duplication, tests, description against code.

**What is good**
- `app.js` still has no `innerHTML`, `insertAdjacentHTML` or `outerHTML`; data reaches the page through `textContent`.
- The CSP in `DashboardServer` is unchanged (`default-src 'self'`, `style-src 'self'`, `frame-ancestors 'none'`), and the bundled Archivo font is served from the jar with its `OFL.txt` licence next to it, so there is no CDN and no licence gap.
- Tests were committed first (dad32b5) with three new `DashboardServerTest` cases, and the PR lists the screen widths that were checked.
- `.gitattributes` marks `*.ttf` as binary, so the font is not altered by line-ending conversion.
- `docs/FINAL-CHECKLIST.md` gives every rubric item a status and an owner. It is the reason this review exists.

**Suggestions**
1. `scripts/soak.ps1` is PowerShell only, so the T8.10 soak run cannot be repeated on macOS or Linux, while `reset-demo` has both `.ps1` and `.sh` versions. A `soak.sh` would let any teammate repeat the run.
2. `docs/course/review-checklist.md` was written for Java. For front-end PRs it needed: data only via `textContent`, no inline styles (CSP), keyboard focus visible, reduced motion respected. (I added a front-end item to it in a follow-up commit.)
3. Optional: `archivo.ttf` is 659 KB. Subsetting it to the Latin glyphs used would shrink the jar.

## #16: Sleepier, softer mascot logo

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/16#pullrequestreview-6356856320)

**Verdict:** would approve.

**Checked:** naming, duplication, magic numbers (colours), accessibility, description against code.

**What is good**
- The new colours are named tokens in `app.css` (`--mascot-skin`, `--mascot-lid`, `--mascot-line`, defined in `oklch`). Both the nav logo classes (`.g-face`, `.g-eye`, `.g-lid`, `.g-smile`) and the hero classes (`.m-body`, `.m-lid`, `.m-eye`, `.m-mouth`, `.m-arm`) use them, so there are no loose colour literals in the page styles.
- The logo SVG is `aria-hidden="true"` and its link carries `aria-label="SupplyGuard projects"`, so screen readers do not read the drawing.
- The change is small (5 files), the screenshot in the README is refreshed, and `DESIGN.md` is updated.

**Suggestions**
1. The mascot exists in three places: the nav logo and the hero in `index.html` (styled by `--mascot-*` tokens) and `favicon.svg`, which cannot use CSS and carries its own hex colours (`#f7a9cf`, `#b3226e`, `#e872ad` and others). `DESIGN.md` names the tokens and says the logo and favicon share the face, but not that a colour change must be made by hand in the favicon too. One sentence there, or a comment inside `favicon.svg`, would stop the favicon silently keeping the old colours.

## #17: Fix BUG-4: index events so a claim no longer scans the table under the lock

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/17#pullrequestreview-6356857373)

**Verdict:** would approve. This is the best-documented PR in the series.

**Checked:** tests first, contracts, bug write-up against the code.

**What is good**
- Test first: `bug4_claimWithNothingClaimableIsFastOnALargeTable` was committed before the fix (393b4f0) and failed with "claim took 3360 ms". The scenario (9,000 finished events, one leased event per repository, 1,800 queued) is explained in the test javadoc.
- The fix is two indexes in `Database.open` (`events(status, id)` and `events(repo, status, id)`), created with `IF NOT EXISTS`, so existing database files get them when they are opened. The `@ensures` of `open` and the partition list in `EventQueueTest` were updated too.
- `bugs.md` has symptom, reproduction, location, cause and fix, and says honestly that it was found by timing and thread dumps, not by an `assert`.

**Suggestions**
1. The test asserts `millis < 1000`, a wall-clock limit. The claim took 3,360 ms before the fix on the author's machine, so on hardware more than about 3.4 times faster the unindexed query could pass the test and a regression would go unnoticed. Reading `EXPLAIN QUERY PLAN` for the claim query and asserting that it uses `events_by_repo_status` would not depend on the machine.
2. The test uses fully qualified `java.sql.PreparedStatement` and `java.sql.SQLException` instead of imports. Cosmetic.
3. The numbers 9000 and 1800 and the three repository names are literals in the test. Named constants would make the scenario easier to change.

## #18: Plain language and a Help page on the dashboard

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/18#pullrequestreview-6356858556)

**Verdict:** would approve.

**Checked:** naming, description against code, accessibility, the help text against the implementation.

**What is good**
- I checked two help-page claims against the code, and both are right. "A problem your code does not use is always Low": the `SeverityCalculator` class comment says a finding that is not reachable is always low. "A failed action is retried": `CommandExecutor` audits FAILED and rethrows, so the queue retries.
- The "What does this mean?" boxes are plain `<details>` elements, so they work with a keyboard and a screen reader and need no modal or extra script.
- The change is limited to text people read. API names, code and course documents keep the technical terms. The mapping from plain words to technical ones is in this PR's description and in `docs/DESIGN.md`, but not in the Help glossary itself.

**Suggestions**
1. The help text is static HTML, so it can drift from the code (for example if the severity rules change). One test that renders the Help page and checks the few numbers and rules it states (severity levels, retry limit) would catch that.
2. "Skipped" for duplicate and "Gave up" for dead are good, but nothing on the page or in the README says which technical word each one stands for (`docs/DESIGN.md` has part of the mapping). A short "same thing, different word" table in the README, or technical names in the Help glossary, would help someone moving between the dashboard, the audit CLI and the code.
3. The screenshots were taken at 1440 px only. The mobile layout of the Help page is untested; #21 adds mobile checks for the overview only.

## #19: fix(store): index events by attempts so checkRep stays cheap (BUG-5)

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/19#pullrequestreview-6356859842)

**Verdict:** would approve.

**Checked:** tests first, contracts, bug write-up against the code.

**What is good**
- The cause is specific and I could find it: `EventQueue.checkRep` counts `attempts<0 OR attempts>` over the whole `events` table, and with `-ea` it runs before and after every queue call inside the database lock. The new `events(attempts)` index turns it into two index range lookups (0.23 ms instead of 40 to 45 ms in the measurements in the PR).
- `bug5_queueCallsStayFastWithALongHistory` fails before the fix (5,294 ms) and passes after, with a 90-times margin (1 s for 50 calls against about 12 ms).
- The PR states that the third soak run was still running, and the log shows it was recorded afterwards (`d2b1f83`, "record the third soak run, which confirms the BUG-4 and BUG-5 fixes").
- BUG-5 is also written up in `bugs.md`, and the validation and traceability documents are updated.

**Suggestions**
1. The bug is in `checkRep` itself (its cost), not something `checkRep` caught, so item 2.6 of `FINAL-CHECKLIST.md` ("localized with runtime assertions") correctly stays open. That item still said three bugs, BUG-1 to BUG-3, when this PR merged, although this PR edited the file and `bugs.md` already had five. (The count of three was right until #17 added BUG-4.) I fixed the count in a follow-up commit.
2. Consider running the global invariant check on every Nth call, or only in tests. Even indexed, it adds two lookups to every queue call under the single lock.
3. The test limit is wall-clock (1 s for 50 calls). The unindexed check took 5,294 ms on the author's machine, so on hardware more than about 5 times faster the test could pass without the index. Reading `EXPLAIN QUERY PLAN` and asserting that the check uses `events_by_attempts` does not depend on the machine (same suggestion as on #17).

## #20: docs: slide deck with one slide per course topic

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/20#pullrequestreview-6356861160)

**Verdict:** would approve, with some small corrections.

**Checked:** description against the repository, numbers, reproducibility.

**What is good**
- The deck is built from `docs/demo/build-slides.js`, so it can be rebuilt, and `slides.md` carries the outline. The deck needs Node.js and `pptxgenjs`, and both files say so.
- The slide 5 counts add up (16 + 3 + 2 + 3 + 1 = 25 rows, which is what the PR says).
- Slide 26 ("What the long runs found") in the committed `.pptx` shows the confirmed run 3 result (105 minutes, 66,532 events done, memory flat), not a "running" placeholder. I read it from the file.
- Each topic slide gives a status, simple words, how we use it, an excerpt of real code and where to find it. "Not implemented" is stated for the item that is not implemented, instead of an invented example.

**Suggestions**
1. The numbers are typed in by hand in `build-slides.js` and `slides.md` (406 tests, 89.7% lines, 75.6% branches), while #19 reports 408 test cases. They may only be counted differently; if not, one is stale. Please read the test count from the Surefire report, or at least check the number on the day of the demo.
2. The deck is a 1.2 MB binary in Git, and each rebuild adds another 1.2 MB to the history. The generator is the real source; consider publishing the `.pptx` as a release asset instead.
3. Code excerpts on the slides are copied by hand. A line in `build-slides.js` that reads them from the source files would keep them correct.

## #21: Polish dashboard motion and touch details

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/21#pullrequestreview-6356862261)

**Verdict:** would approve.

**Checked:** description against `app.css` and `app.js`, accessibility, safety.

**What is good**
- Every claim in the description matches the code:
  - Hover effects sit inside `@media (hover: hover) and (pointer: fine)`, so a tap never leaves a card lifted.
  - The `prefers-reduced-motion: reduce` block sets `animation: none` on the counters, turns entrances into plain fades and keeps the colour and shadow changes, as described.
  - Phone rules give links and buttons `min-height: 44px`, inputs use `font-size: 16px` (which also stops iOS zooming on focus) and `-webkit-tap-highlight-color: transparent` is set.
- The CSP is untouched: no inline styles were added and the only script change toggles a body class.
- Using one easing curve for everything that answers the pointer makes the motion feel consistent.

**Suggestions**
1. Only the overview was checked at 390 px. The Help, History and connect-a-project pages have the most text and form controls and should also be checked.
2. The 44 px target rule for `.explain summary` and `.seg` applies only at 860 px and below. That is fine for touch phones; a tablet in landscape is wider than 860 px, uses touch, and does not get it.
3. There is no automated check for any of this. A short manual checklist in `DESIGN.md` (what to test at which width, with and without reduced motion) would make the next polish round repeatable.

## #22: Connect projects from the dashboard; find new commits without a webhook

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/22#pullrequestreview-6386700638)

**Verdict:** would approve, with the follow-ups below.

**Checked:** safety (untrusted input, CSRF, rebinding), failing fast, tests (from the description), description against code.

**What is good**
- The guards on the new POST endpoints are in the code as described: a wrong `Origin` gets 403, a body that is not JSON gets 415, and a body over `MAX_BODY_BYTES` (4,096) gets 413 (`DashboardServer.java`, lines 230 to 242). A request whose `Host` is not the dashboard's own address gets 421 (line 189).
- A commit found by the 2-minute check and the same commit delivered by a webhook get the same queue key (`"push-" + sha` in `Service.check` and in `WebhookServer`), so it is analysed once.
- Links on the page are limited to `https://github.com/...` (`DashboardData.GITHUB_URL`), and "not yet run against real GitHub" is stated openly.

**Suggestions**
1. No test expects the 421 for a foreign `Host` (a search of `src/test` for `421` and "Wrong host" finds nothing), yet `docs/security-review.md` cites `DashboardServerTest` and `DashboardReposTest` as evidence for the Host check. Please add a test with a foreign `Host`, or correct the evidence column.
2. `Service.check` records the new head (`watched.recordCheck`) before it queues the event (`queue.enqueue`). If storing the event fails, or the process stops in between, that commit is not scanned until a newer commit arrives or someone presses Scan now. Musa's branch `bugfix/lost-reports-alerts-commits` already reproduces and fixes this as BUG-8.
3. Each project costs two GitHub calls every 2 minutes (`defaultBranch` and `branchHead`), and the default branch rarely changes. Caching it would halve the calls. When GitHub's rate limit is reached, `readError` only shows a message, and the next try is again 2 minutes later, with no back-off. (As far as I know a personal token is limited to 5,000 requests an hour; that is from the GitHub documentation, not from this repo.)

## #23: Let run start without config.yaml, from any folder

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/23#pullrequestreview-6386701317)

**Verdict:** would approve.

**Checked:** failing fast, description against code, tests (from the description).

**What is good**
- `AppConfig.defaults()` is a small, clear definition of "no config file": `llm: {provider: none}` and reports to GitHub only (`AppConfig.java`, lines 173 to 175). The new `none` provider means no model key is needed.
- The default policy is packaged in the jar, so `run` no longer depends on the folder it is started from for its rules.
- The missing-token and refused-token messages say what to do instead of "check the name" (`Service.readError` for the 401 case).

**Suggestions**
1. "From any folder" is only half true. The database defaults to `data/supplyguard.db` (`OpsCommands.java`, line 103) and the reports folder is `Path.of("reports")`; both are relative to the current folder. Starting SupplyGuard from another folder opens a new, empty database with no projects, and nothing says so. Please document it in the README, or default to one fixed folder.
2. The PR description stops in the middle of the last check ("Started the jar from an empty folder with no config.yaml and a dummy token:") with no result. Please add what was seen.

## #24: Add start.cmd: start SupplyGuard and open the dashboard with a double-click

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/24#pullrequestreview-6386701951)

**Verdict:** would approve.

**Checked:** safety (secrets), description against code. I am on macOS and did not run `start.cmd`.

**What is good**
- `start.cmd` is four lines. It starts `scripts\start.ps1` with `-NoProfile -ExecutionPolicy Bypass -File`.
- The token is read with `Read-Host -AsSecureString` and put only in the environment of that process (`$env:SUPPLYGUARD_GITHUB_TOKEN` in PowerShell); I found no line in `start.ps1` that writes it to a file, as the PR says.
- `.gitattributes` gives `*.cmd` CRLF line endings, so the file works after a clone on Windows.

**Suggestions**
1. `-ExecutionPolicy Bypass` switches off PowerShell's script policy for this run. That is usual for a double-click starter, but the README should say it, so a user is not surprised.
2. It exists for Windows only. macOS and Linux users have no equivalent (`reset-demo` has both a `.ps1` and a `.sh`). A `start.sh` that checks for Java 21, asks for the token without echo and opens the page would let any teammate start the app the same way.

## #25: Check each project's own code with Semgrep (FR-22)

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/25#pullrequestreview-6386702602)

**Verdict:** would approve, with the follow-ups below.

**Checked:** safety (untrusted code, secrets), duplication, tests (from the description).

**What is good**
- The scanner container is locked down as described (`SemgrepScanner.java`, lines 119 to 144): `--cap-drop=ALL`, `no-new-privileges`, memory, CPU and pid limits, the checkout mounted read-only (`:ro`), results written to a separate `/out` folder, and `--metrics=off` and `--disable-version-check` so the scanner sends nothing about the scanned project.
- The token does not reach the scanner. `GitCheckout` passes it to git through environment variables (`GIT_CONFIG_KEY_n` for `http.https://github.com/.extraheader`), so it is not written into the `.git/config` of the checkout that is mounted. The clone is deleted after each check (`CodeScanFlow.deleteQuietly`).
- It runs one check at a time on its own thread, so dependency analysis never waits for it, and the limits of untrusted output (dropped paths, shortened texts, text-only display) are listed.

**Suggestions**
1. The image was `semgrep/semgrep:latest` when this PR merged. #26 pinned it, so this is resolved.
2. The rule set is fetched when a scan runs (`RULES = "p/default"`, and `docs/security-review.md` says the container has network "only to download rules"). So a pinned image still gives different results when the rule set changes. For a repeatable demo, consider a rules file kept in the repo.
3. The limits `--memory=2g`, `--cpus=2` and `--pids-limit=512` are written out here and again in `DockerTestRunner`. A shared constant would keep the two sandboxes in step.

## #26: Pin the Semgrep image by version and digest

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/26#pullrequestreview-6386703206)

**Verdict:** would approve.

**Checked:** supply-chain consistency, tests.

**What is good**
- `SemgrepScanner.IMAGE` is `semgrep/semgrep:1.188.0@sha256:6b9720fe...`, and its javadoc says that the version and the digest must be changed together.
- `SemgrepScannerTest` asserts that the docker command contains the image and that it contains `@sha256:` (lines 127 and 128), so a later edit back to a tag fails the build.
- Pinning by digest is the rule that the review of #12 asks for the sandbox images too; this PR applies it to the scanner.

**Suggestions**
1. The same rule still does not cover the test sandbox images (`DockerTestRunner.defaults` and `config.example.yaml` use `node:22-alpine`, `python:3.12-slim` and `node:22`).
2. A digest written in a Java string is not seen by Dependabot: `.github/dependabot.yml` watches the `docker` ecosystem in `/`, which reads the `Dockerfile` and compose file only. The scanner will therefore not be updated automatically. A line in the README ("bump the version and digest together, when") would help.
3. The test checks that a digest is present, not that it is the digest of version 1.188.0. That is fine, since Docker refuses a wrong pair at run time, but a real run is the only proof.

## #27: Show code findings on every page, explain kept alerts, new demo script

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/27#pullrequestreview-6386703895)

**Verdict:** would approve, with one test missing.

**Checked:** tests, description against code, the demo script.

**What is good**
- `/api/repos` now reports `alertChannels`, and `fr18_thePageIsToldWhichAlertChannelsAreSetUp` checks the three cases: read-only dashboard (null), no channel set up (empty list) and Slack set up.
- Explaining why alerts are kept when no channel exists removes a real source of confusion, and the demo script is rewritten for the app as it is, with a troubleshooting table and the simulator on port 8090 so it does not clash with the real app on 8080.

**Suggestions**
1. The main fix, code findings counted on every page (Problems page, tile and the "N security problems in M projects" line), has no new test. The only test added in this PR is the alert-channel one. A project with code findings and no library problems is exactly the case that was wrong; one `DashboardReposTest` case would stop it coming back.
2. `docs/demo/demo-script.md` depends on two public repositories (`anxolerd/dvpwa`, `snyk-labs/nodejs-goof`) staying as they are, and on a rule set that is not pinned (see the review of #25). Please say in the script to check both projects the day before the demo.
3. The PR bundles two fixes and a rewritten script. They are small, but separate PRs would have made each easier to review.

## #28: History lists every check; problems explained in plain words

[Review on GitHub](https://github.com/OmerIrfan111/supplyguard/pull/28#pullrequestreview-6386704546)

**Verdict:** would approve. One claim in the PR is only half true.

**Checked:** contracts, safety, tests, description against code.

**What is good**
- Every library check and code check is logged, including a check that found nothing or could not run, so History is no longer empty for a clean project. The list is limited (`CheckLog.MAX_LIMIT` is 200) and the limit is checked.
- `CheckLogTest` covers order, filtering by project, clipping of long text and invalid input.

**Issue**
1. **"Append-only" is enforced only for updates.** `Database.java` creates `check_log_no_update` (lines 99 and 100) but no delete trigger, while the `audit` table has both `audit_no_update` and `audit_no_delete` (lines 68 to 72). A `DELETE FROM check_log` succeeds, although the PR and the error message call the table append-only. `CheckLogTest.history_invalidChecksAreRefusedAndRowsCannotBeChanged` only tries an `UPDATE`. Please add `check_log_no_delete` and a test for it.

**Suggestions**
2. The table has no retention. One row per check is small, but it grows for as long as the database exists. A note in the README, or a limit on age, would show it was considered.
3. The click-through of the plain-language explanations was checked by hand against sample data. A test that every rule name and CWE group has an explanation (and the general fallback) would keep the table complete when new rules appear.

## Open follow-ups from the reviews

These are the suggestions that matter most. None of them is fixed by the review commits.

| PR | Finding | Suggested fix |
| --- | --- | --- |
| #6 | `EventQueue.renew` has no caller; the lease is 5 minutes but sandbox steps may run 10 minutes each, so a slow event can be claimed twice | Call `renew` from long handlers, or make the lease longer than the longest run (Fix proposed in #30 as BUG-9; open.) |
| #13 | `Outbox.due(100)` takes the oldest 100 messages of all channels; with no Slack webhook, the `alert(slack)` rules of `policies/default.policy` queue SLACK rows that are never sent, and after 100 of them GitHub issues stop | Pass the channels that have a deliverer into `due` (Fixed on `bugfix/lost-reports-alerts-commits` as BUG-6; no pull request yet.) |
| #13 | `ReportScheduler.runDue` claims a date before `publish`; if `save` fails, `Service.tick` only logs it and that day's report is never retried | Release the claim, or record the failure and retry (Fixed on `bugfix/lost-reports-alerts-commits` as BUG-7; no pull request yet.) |
| #9 | A failed model call's reason is built (`unknown(reason)`) but never logged or audited, so a wrong key looks like an unsure model | Log it at WARN (no key or prompt text), or add it to the audit trail |
| #12 | Sandbox images are floating tags, in `DockerTestRunner.defaults` (`node:22-alpine`, `python:3.12-slim`) and in `config.example.yaml` | Pin by digest, as #26 did for Semgrep (`SemgrepScanner.java:40`) |
| #22 | No test expects the dashboard's 421 reply for a foreign `Host`, yet `docs/security-review.md` line 35 cites `DashboardServerTest` and `DashboardReposTest` as evidence | Add a test with a foreign `Host` header, or correct the evidence column |
| #7 | GitHub Actions are referenced by tag, not by commit SHA | Pin by SHA; Dependabot keeps them current |
| #28 | `check_log` blocks UPDATE but not DELETE, although it is called append-only (`audit` has both triggers) | Add `check_log_no_delete` and a test |
| #27 | Code findings on every page has no test; only the alert-channel fix has one | Add a `DashboardReposTest` case for a project with code findings and no library problems |
| #23 | The database and reports folder are relative to the current folder, so another folder gives an empty dashboard | Document it, or use one fixed folder |
| #15 | `scripts/soak.ps1` runs only on Windows | Add `scripts/soak.sh` |
| #20 | Test counts and coverage are typed into the slides by hand | Read them from the Surefire report |
