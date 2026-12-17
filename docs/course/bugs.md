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

## BUG-6: alerts for an unconfigured channel blocked the other channels (phase 8 code)

- **Symptom:** with 100 GitHub alerts waiting and no alert repository set, a Slack alert was never
  delivered. That setup is the default one plus a Slack address.
- **Reproduction:** `OutboxTest.bug6_aChannelWithoutADelivererDoesNotBlockTheOthers` (commit
  ad8de0e, on `bugfix/lost-alerts-and-scans`, before the fix). It failed with "expected: <1> but was: <0>".
- **Location:** `Outbox.due`, found by reading the code in Ali's review of #13, not by an assertion.
- **Cause:** `due(100)` took the oldest 100 messages of every channel. The dispatcher skipped those
  without a deliverer, but they stayed at the front and filled the batch every time.
- **Fix:** the dispatcher passes the channels it can deliver to, and the query reads only those
  (commit adb9708).

## BUG-7: a daily report that failed was never made (phase 8 code)

- **Symptom:** if the report file could not be written, that date's report was lost for good.
- **Reproduction:** `DailyReportTest.bug7_aReportThatFailsIsMadeOnTheNextCall` (commit
  34b8054, on `bugfix/lost-alerts-and-scans`, before the fix). It failed with "expected: <[2026-12-09]> but was: <[]>".
- **Location:** `ReportScheduler.runDue`, found by reading the code in Ali's review of #13, not by
  an assertion.
- **Cause:** the date is claimed before the report is made, so two processes cannot both make it.
  Nothing gave the claim back when making the report failed.
- **Fix:** on failure the claim is released and the next call tries again (commit 712140b).
  Messages already stored are not stored twice, because their keys repeat.
- **Still open:** a process killed between the claim and the report still loses that date. The
  `report now` command can make it by hand.

## BUG-8: a new commit could be recorded as seen without being queued (phase 9 code)

- **Symptom:** if storing the event failed, or the program stopped at that moment, the commit was
  not scanned until a newer commit arrived or someone pressed Scan now.
- **Reproduction:** `ConnectReposTest.bug8_aCommitThatCouldNotBeQueuedIsQueuedAtTheNextCheck`
  (commit cfdefaa, on `bugfix/lost-alerts-and-scans`, before the fix). It makes the database refuse events once.
- **Location:** `Service.check` and `Service.scanNow`, found by reading the code of #22, not by an
  assertion.
- **Cause:** `recordCheck` saved the commit before `enqueue` stored the event.
- **Fix:** the event is queued first (commit aaa49eb). If the program stops in between, the
  commit is queued again and dropped as a repeat.

## BUG-9: work longer than a lease was started twice and ended the worker (phase 5 code, found in phase 9)
- **Symptom:** none seen in a real run. An event is leased for 5 minutes, but one fix may take
  up to 40 (two versions, each with up to 10 minutes to install and 10 to test). After 5
  minutes another worker could take the same event. When the first worker finished, its thread
  ended with "The lease is no longer held" and was never restarted. With every worker gone,
  library checks would stop while the dashboard still answered.
- **Reproduction:** two tests in `RepoAgentWorkerTest`, each committed before its fix on
  `bugfix/lease-renewal`. They move the clock by hand.
  - `bug9_aWorkerThatLostItsLeaseGoesOnWithTheNextEvent` failed with "the worker stopped after
    it lost a lease".
  - `bug9_anEventThatTakesLongerThanALeaseIsNotGivenToAnotherWorker` failed with "a second
    worker was given the same event".
- **Location:** `RepoAgentWorker.process`. It was found by reading the code, not by an `assert`:
  Ali reported, from the review of #6, that nothing called `EventQueue.renew`. Following what
  happens to a lost lease then showed that the worker's thread ends.
- **Cause:**
  - `concurrency.md` listed the missing renewal as a known limit, to be closed in phase 6. It
    was not.
  - `complete` throws when the lease is lost. The `catch` block then called `fail`, which
    throws for the same reason, and that exception left `run`.
- **Fix:** while the handler runs, a helper thread renews the lease every minute. It ends before
  the event is marked. An error while giving an event back is logged and the worker goes on.
- **Lesson:** a known limit that a later phase must close needs a failing test or an open task,
  not only a sentence.

## BUG-10: no fix could pass its tests in a Python project connected from the dashboard (dashboard code, found while preparing the demo)

- **Symptom:** the demo repository got ten issues but no fix pull request. Its critical issue
  said "No upgrade could be opened: 2026.10.18: tests failed in 32 s", yet the same tests
  passed by hand.
- **Reproduction:** running the two commands in Docker the way SupplyGuard does gave
  `pytest: not found` (exit 127). In the code:
  `ConnectReposTest.bug10_whatTheUsualPythonTestsInstallIsStillThereForTheTestRun`, committed
  before the fix (`d8138ea`).
- **Location:** `Service.usualTests`. It was found by reading the issue on GitHub and running
  the commands by hand, not by an `assert`.
- **Cause:** installing and testing run in two containers that share only `/work`.
  `pip install` put the packages in the first container, which was deleted before the tests
  started. The test runner had correct Python settings of its own, but connecting a repository
  used a second, different copy. npm was not affected, because `node_modules` is in `/work`.
- **Fix:** connecting a Python repository now uses the test runner's own settings. The example
  configuration file and the hints on the connect form had the same mistake and are corrected.
  Repositories connected earlier keep their old settings, so disconnect and connect them again.
- **Lesson:** keep one copy of a default, and run it once for real. The tests fake Docker, so
  none of them could see that the commands did not work.

## BUG-11: rows of the check history could be deleted (dashboard code, found in peer review)

- **Symptom:** none seen in use. The check history is described as append-only, but
  `DELETE FROM check_log` succeeded. No SupplyGuard code deletes from it.
- **Reproduction:** `CheckLogTest.bug11_rowsCannotBeDeleted`, committed before the fix
  (`412df41`). It failed because nothing was thrown.
- **Location:** the table definitions in `Database`. It was found in Ali's review of #28, not by an
  `assert`.
- **Cause:** the `audit` table has one trigger against updates and one against deletes. Only the
  first was copied for `check_log`, and its test tried only an update.
- **Fix:** a second trigger refuses deletes. It is also added to existing databases when they are
  opened.
- **Lesson:** when a class promises two things, test both.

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

## BUG-17: the audit said an alert was sent when it was only stored (phase 8 code, found while testing the demo)

- **Symptom:** the audit trail said "alert sent to SLACK" although no Slack address was set up and no
  alert had left the computer. The overview showed ten messages still waiting.
- **Reproduction:** `GitHubActionAdapterTest.bug17_anAlertIsRecordedAsWaitingForDeliveryNotAsSent`, which
  fails before the fix (`f4b6f65`).
- **Location:** `GitHubActionAdapter.perform`. Found by comparing the audit rows with the alert
  counts on the dashboard after a real run, not by an `assert`.
- **Cause:** the text was written before the outbox existed. Since phase 8 the adapter only stores the
  alert; `OutboxDispatcher` delivers it later.
- **Fix:** the audit row now says "alert stored for delivery to SLACK", and the dashboard says "Alert raised". Rows written earlier keep the
  old text, because the audit trail cannot be changed.

## BUG-18: the desktop start ran without assertions (dashboard code, found while preparing the demo)

- **Symptom:** none visible. Started from `start.cmd`, the program ran without `-ea`, so no `assert` and no
  `checkRep()` was checked, although our documents said the service runs with them.
- **Reproduction:** `AssertionsOnTest.bug18_everyCommandThatStartsTheProgramTurnsAssertionsOn`, which fails
  before the fix (`f043e3b`) and names the line in `start.ps1` and two hints on the dashboard.
- **Location:** `scripts/start.ps1`, last line. Found by reading it.
- **Cause:** Java leaves assertions off unless `-ea` is given. The README, the container and the soak
  scripts had it; the start script, written later, did not.
- **Fix:** all of them now start with `-ea`, and the test checks every script, the container, the README and
  the dashboard.

## Localizing two of these bugs with runtime assertions

The brief asks for at least two real bugs to be reproduced, localized and resolved with runtime
assertions. No `assert` found a bug first: all were found by timing, tests, a real run or reading.
So on 17 December 2026, after the fixes, we asked a narrower question: would an assertion have led
us to the faulty line? We wrote down the rule each bug broke as an `assert`, put the same assertion
into the old code from just before the fix, and ran the existing tests with `-ea`.

### BUG-8 with an assertion

- **Rule:** a new commit may be recorded as seen only if its event is in the queue.
- **Assertion**, just before `watched.recordCheck` in `Service.check`:
  `assert head.equals(r.lastHead()) || queue.knows(push(r.name(), head.get()))`.
- **Reproduced** on commit 712140b (the code before the fix aaa49eb) with `ConnectReposTest`. Seven of
  its nine tests stopped, including ordinary ones that passed before:
  ```text
  java.lang.AssertionError: A commit of me/demo would be recorded as seen without being queued
      at io.supplyguard.app.Service.check(Service.java:378)
      at io.supplyguard.app.Service.checkRepos(Service.java:347)
  ```
- **Localized:** the stack trace names the line before `recordCheck`, where the two steps were in the
  wrong order. The JUnit test for BUG-8 had to make the database fail to show the bug; the
  assertion shows it on every new commit.
- **Resolved:** with the fix the event is queued first and the assertion holds.

### BUG-6 with an assertion

- **Rule:** every message the outbox hands to the dispatcher has a deliverer.
- **Assertion**, in the loop of `OutboxDispatcher.deliverDue`: `assert n != null`.
- **Reproduced** on commit cfdefaa (the code before the fix adb9708) with `OutboxTest`:
  ```text
  java.lang.AssertionError: No deliverer for GITHUB: it would fill the batch
      at io.supplyguard.notifier.OutboxDispatcher.deliverDue(OutboxDispatcher.java:56)
  ```
- **Localized:** it stops at the line where the old code skipped such a message with `continue`, which
  hid that it still took a place in the batch.
- **Resolved:** with the fix the query reads only channels with a deliverer and the assertion holds.

Both assertions are now in `main` and run in every test and in the service (`java -ea`).

To repeat: check out the old commit in a separate worktree, add the assertion (for BUG-8 also
`EventQueue.knows`), and run `./mvnw test -Dtest=ConnectReposTest` or `-Dtest=OutboxTest`.

**Lesson:** the bugs passed the tests because nothing stated the rule. An assertion at the point where a
rule must hold finds the mistake in normal runs, not only in the failure case someone thought of.
