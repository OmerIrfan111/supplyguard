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

## Still needed
The course plan wants at least two non-trivial real bugs localized with **runtime
assertions**. BUG-1 was localized by timing, BUG-2 and BUG-3 by failing test assertions
(JUnit), not by a `checkRep()` or `assert` firing at run time. We do not invent more: if a
`checkRep()` assertion catches a real bug before submission, record it here.
