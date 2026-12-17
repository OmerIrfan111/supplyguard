# Bug log

Only real bugs, in the order they occurred. Each has symptom, reproduction, location,
cause and fix.

## BUG-1: advisory extraction was slow on very long input (phase 2)

- **Symptom:** `AdvisoryExtractor.extract` took about 0.75 s for 300 000 characters of
  digits and dots without coverage, and more than 2 s under JaCoCo.
- **Reproduction:** test `AdvisoryExtractorTest.fr7_veryLongInputIsHandledQuickly`
  (written before the extractor, commit 382d287). It failed with
  "execution timed out after 2000 ms".
- **Location:** found by timing each input shape with a small harness (not by an
  assertion). The slow input was a long run of digits; the cost sat in the two patterns
  for "N and earlier" and "N and later".
- **Cause:** those patterns could start at every digit, and from each start they read up
  to 31 characters before failing. The work is linear but with a large constant.
- **Fix:** both patterns now start only at the beginning of a number (a negative
  look-behind). Same input: about 0.2 s. All 31 labelled texts still pass.
- **Honest note:** the fix landed in the same commit as the first full implementation, not
  on a `bugfix/*` branch, because the extractor had not been committed before. Later bugs
  must use a `bugfix/*` branch with the failing test committed first.

## BUG-2: request logging printed the Slack webhook secret (phase 6 code, found in phase 8)

- **Symptom:** `HttpTransport.Request.toString()` printed method, host and path. For Slack
  the path of the incoming webhook (`/services/T.../B.../...`) *is* the secret, so any log line
  or exception message that included a request would have leaked it.
- **Reproduction:** `NotifierTest.fr18_slackPostsEscapedText`, written before `SlackNotifier`
  (commit 8622740), asserts `assertFalse(request.toString().contains("/services/"))`. It failed:
  "expected: <false> but was: <true>".
- **Location:** the failing assertion pointed straight at the string; `toString` is defined in
  one place, `core/HttpTransport.java`.
- **Cause:** the method was written in phase 6 to hide headers and bodies (where GitHub and
  Gemini keys go) and assumed paths were never secret. Slack webhooks break that assumption.
- **Fix:** `toString` prints `/...` instead of the path for `hooks.slack.com` (commit 1e6b012).
  `RedactingEncoder` in the logs would also have masked the value if it came from the
  environment, so this was a second line of defence failing, not an observed leak.
- **Honest note:** fixed on the phase 8 feature branch, not a separate `bugfix/*` branch.

## BUG-3: the first daily report run reported the wrong date (phase 8, before commit)

- **Symptom:** on its very first run, before the report time, `ReportScheduler.runDue()`
  reported the day before yesterday instead of nothing.
- **Reproduction:** `DailyReportTest.t85_oneReportPerDateEvenIfFiredTwiceOrMissed`, written
  first: at 08:00 Karachi time on 10 December it expected `[]` and got `[2026-12-08]`.
- **Location:** the expected and actual dates differed by exactly the catch-up window logic, so
  the cause had to be where the first date to report is chosen when no report exists yet.
- **Cause:** with no earlier report, the first date defaulted to "the last due date", which
  before 09:00 is two days back.
- **Fix:** with no earlier report, start from yesterday; before the report time yesterday is not
  due yet, so the loop makes nothing. Landed in commit 1e6b012.
- **Honest note:** this bug never reached `main`; the test caught it before the first commit.

## BUG-4: the service slowed to a crawl as the event table grew (phase 5 code, found in phase 9)

- **Symptom:** in the 85-minute soak run (`scripts/soak.ps1`, T8.10, seed 7, rate 20, 4 workers)
  the first 10 minutes wrote 31 855 audit rows. After that it wrote only 80 to 190 rows per
  10 minutes. After 88 minutes, 7 262 events were done and 942 were waiting. The dashboard took
  49 s to answer `/api/summary`. Memory stayed flat at about 266 MB, so it was not a leak.
- **Reproduction:** `EventQueueTest.bug4_claimWithNothingClaimableIsFastOnALargeTable`
  (commit 393b4f0, on `bugfix/claim-scan-holds-db-lock`, before the fix). It loads 9 000
  finished events, leases every repository's oldest open event and queues 1 800 more. It
  failed with "claim took 3360 ms".
- **Location:**
  - The audit rows of a single event were about 20 s apart, so every step was waiting, not
    one slow action.
  - The database queries were timed alone on a copy of the soak database. Only the claim
    query was slow: 7.8 s when nothing could be claimed.
  - Two thread dumps (`jcmd <pid> Thread.print`) of a fast reproduction run showed one worker
    inside `EventQueue.claim` (line 208) running that query. The other workers, the
    dispatcher and the dashboard were all parked on the `Database` lock.
  - It was localized with runtime observation, not by an `assert`.
- **Cause:**
  - The claim query keeps "one event per repository at a time" with a `NOT EXISTS` subquery.
    The `events` table had no index on `repo` or `status`.
  - SQLite therefore walked the table from the first row for every waiting event, past every
    finished event, so the cost grew with the size of the table.
  - When every repository already had an event in progress (3 repositories, 4 workers), the
    spare worker repeated this scan on every new event, holding the one lock everything
    needs.
  - Slower processing made the backlog longer, and a longer backlog made each scan slower.
- **Fix:** two indexes, `events(status, id)` and `events(repo, status, id)`, created by
  `Database.open` (so existing database files get them too).
  - The same query on the soak database now takes 3 ms instead of 7.8 s, with the same
    result.
  - In the same 2-minute reproduction run, 1 632 events finished instead of 398, and 8 037
    audit rows were written instead of 1 863.
- **Honest note:** the first soak run did its job. It found this bug, so it is not evidence of
  stable long-running operation. The run was repeated after the fix and found BUG-5.

## BUG-5: the rep-invariant check itself slowed the queue as history grew (phase 5 code, found in phase 9)

- **Symptom:** the soak run repeated after the BUG-4 fix (same settings) did far better at first,
  but still fell behind.
  - After 112 minutes, 38 494 events were done and 22 322 were waiting.
  - At the end the queue finished only 36 events a minute, and `/api/summary` took 3.0 s.
  - The simulator stored 61 224 new events and dropped 30 719 repeated deliveries. It then waited
    the full 5 minutes for the queue to empty and stopped with work left (`awaitIdle` timed out).
  - Memory again stayed flat, 245 to 267 MB over 117 minutes, so it was not a leak.
- **Reproduction:** `EventQueueTest.bug5_queueCallsStayFastWithALongHistory` (commit 9281519,
  on `bugfix/bug5-checkrep-scan`, before the fix). It stores 60 000 finished events with
  realistic payloads and makes 50 `count()` calls. It failed with "50 calls took 5294 ms".
- **Location:**
  - Three thread dumps (`jcmd <pid> Thread.print`), a few seconds apart, showed the lock
    holder in two places: in `EventQueue.claim` (line 208) and inside
    `EventQueue.checkRep` → `one()` (line 450). Everyone else was parked on the `Database` lock.
  - Timed alone on the soak database, the claim query now took 1 ms (BUG-4 stays fixed). Of
    the three `checkRep` queries, two took under 1 ms and one took 40 to 45 ms:
    `SELECT COUNT(*) FROM events WHERE attempts<0 OR attempts>5`. Its query plan was
    `SCAN events`, a read of every stored event including its payload.
  - It was localized with runtime observation. No `assert` failed: the invariant always held;
    checking it was the slow part.
- **Cause:**
  - The service runs with `-ea`, as the course asks, and every `EventQueue` call checks the rep
    invariant before and after its work, inside the database lock.
  - One part of that check had no index to use, so its cost grew with the whole history, not
    with the number of open events.
  - `Engine.awaitIdle` polls `count()` every 10 ms, and idle workers call `claim()`; each call
    paid for two full scans. As the table grew, these checks took most of the lock time.
- **Fix:** one index, `events(attempts)`, created by `Database.open` (commit b1153d6).
  - SQLite now answers the check with two range lookups on the index (`MULTI-INDEX OR`).
  - On the soak database the check takes 0.23 ms instead of 40 to 45 ms. Building the index
    on that 61 000-event file took 89 ms.
  - The reproduction test passes, and the invariant checked is unchanged.
- **Lesson:** a `checkRep` should cost in proportion to the part of the rep that an operation
  can change. Ours cost in proportion to everything ever stored.
- **Checked again:** a third soak run with both fixes (same settings, `-Xmx512m`) ran for
  105 minutes with no error lines.
  - All 66 532 new events were done and none were left queued, leased or dead; 33 468 repeated
    deliveries were dropped.
  - The pace stayed level: about 31 500 audit rows every 10 minutes (about 634 events a
    minute) from the first ten minutes to the last.
  - Memory stayed flat: median 255 MB, 95th percentile 287 MB, over 106 samples.

## BUG-12: a package imported under another name was called unused (phase 6 code, found in peer review)

- **Symptom:** pycryptodome is imported as `Crypto`. SupplyGuard looked for `import pycryptodome`,
  found none and called the package not reachable. Even a critical hole then became low severity
  and was only logged.
- **Reproduction:** `ReachabilityAnalyzerTest.bug12_aPackageImportedUnderAnotherNameIsNotCalledUnused`,
  committed before the fix (`abde6fb`).
- **Location:** `ReachabilityAnalyzer.pythonModule`. Musa found it by reading the code in the review
  of #9, not by an `assert`.
- **Cause:** a short list held the packages whose module has another name. For every other package
  the module name was a guess, but the result was treated as certain.
- **Fix:** the list is longer, and a second list names common packages whose module has the same
  name. For any other package, finding no import now gives "unknown", which the default policy
  does not ignore. Some unused packages will therefore be reported that were not before.
- **Lesson:** a guess must not lead to the answer "safe".

## BUG-13: links in GitHub alerts did not work (phase 8 code, found in peer review)

- **Symptom:** the ticket link in a "Fix failed" alert was shown as `https[:]//github.com/...`.
- **Reproduction:** `NotifierTest.bug13_linksToOurOwnTicketsAndPullRequestsWorkInGitHubAlerts`,
  committed before the fix (`b35953a`).
- **Location:** `GitHubIssueNotifier.send`. Musa found it by reading the code in the review of #13,
  not by an `assert`.
- **Cause:** the whole message is cleaned as untrusted text, and cleaning breaks every link,
  including SupplyGuard's own.
- **Fix:** after cleaning, only links to an issue or a pull request on github.com are restored. All
  others stay broken on purpose.

## BUG-14: a code check interrupted by a stop was never done (dashboard code, found in peer review)

- **Symptom:** if SupplyGuard stopped during a code check, the project stayed "running", or showed a
  failure, until a new commit arrived or someone pressed Scan now.
- **Reproduction:** `CodeChecksTest.bug14_aCheckInterruptedByAStopIsDoneAtTheNextStart`, committed
  before the fix (`95327e8`).
- **Location:** `CodeScanFlow` and `CodeScans`. Musa found it by reading the code in the review of
  #25, not by an `assert`.
- **Cause:** the next start saw that this commit already had a check and did not look at whether
  the check had finished. Stopping normally also stored the interruption as a failure.
- **Fix:** a stop is no longer stored as a failure, and checks still marked running are forgotten
  at start-up, so the first look at the project does them again.

## BUG-15: a failed library check was missing from the History page (dashboard code, found in peer review)

- **Symptom:** when a library check failed, for example because GitHub's advisories could not be
  read, the History page showed nothing.
- **Reproduction:** `CodeChecksTest.bug15_aLibraryCheckThatFailsIsListedInTheHistory`, committed
  before the fix (`76f2824`).
- **Location:** `Service.logged`. Musa found it by reading the code in the review of #28, not by an
  `assert`.
- **Cause:** the check was recorded after the work, and an exception skipped that line.
- **Fix:** a failure is recorded as "Could not check" and then passed on, so it is still retried.
  Each failed try is one line, at most five for one commit.

## BUG-16: resetting the demo deleted real daily reports (phase 9 script, found in peer review)

- **Symptom:** `reset-demo.ps1` and `reset-demo.sh` deleted the whole `reports` folder, which also
  holds the reports of the real service.
- **Reproduction:** by hand: put a file in `reports`, run the script, and the file is gone. There is
  no automated test for the scripts.
- **Location:** both scripts. Musa found it by reading them in the review of #14.
- **Cause:** the scripts assumed that only the demo writes reports.
- **Fix:** they delete only `data/demo.db`, which is all the demo needs.

## Still needed
The course plan wants at least two non-trivial real bugs localized with **runtime
assertions**. BUG-1 was localized by timing, BUG-2 and BUG-3 by failing test assertions
(JUnit), BUG-4 and BUG-5 by timing and thread dumps, not by a `checkRep()` or `assert` firing
at run time. BUG-5 was inside a `checkRep`, but it was a cost problem, not a failed assertion. We do not invent more: if a
`checkRep()` assertion catches a real bug before submission, record it here.
