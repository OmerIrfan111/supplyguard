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

## Still needed
The course plan wants at least two non-trivial real bugs localized with runtime assertions
by phase 8. Only BUG-1 exists so far, and it was localized by timing. Do not invent more:
record bugs as they really occur (a failing test that a `checkRep()` assertion catches is
the best evidence).
