# Avoiding and localizing bugs

The cheapest bug is the one that cannot be written. The next cheapest is the one that fails
immediately, close to its cause. This note shows how SupplyGuard uses types, immutability,
fail-fast checks and tests for both, with real examples.

## 1. Make bugs impossible: types

- **Sealed command hierarchy.** `core/Command` is a sealed interface with exactly four records
  (`OpenFixPr`, `OpenTicket`, `SendAlert`, `WriteLog`). A `switch` over it must handle all four;
  adding a fifth makes every incomplete switch a compile error instead of a silent default.
- **Enums instead of strings.** `Severity`, `Reachability`, `ActionType`, `Outcome`, `Channel`,
  `Ecosystem`. A typo such as `"HIHG"` cannot compile.
- **Value types with invariants.** A `VersionRange` that is invalid cannot be constructed, so
  no method needs to check "is this range valid?".
- **No ANTLR types outside `policy`.** The rest of the code only sees our small `Expr` tree, so a
  grammar change cannot break code far away.
- **No merge operation at all.** `GitHubClient` has no method to merge or push to a default
  branch, so that bug (the worst one this product could have) cannot be written.

## 2. Make bugs impossible: immutability

All records that travel between threads are immutable and copy their collections. A worker
cannot change an event another worker is reading, so there is no data race to debug. The policy
is immutable and swapped through an `AtomicReference`, so a reader never sees half a policy.
`ImmutabilityTest` and `AliasingTest` show what goes wrong without the copies.

## 3. Fail fast, close to the cause

- **Preconditions on outside input throw.** `core/Checks` rejects a blank id or a repository that
  is not `owner/name` in the constructor, so the stack trace points to whoever built the bad
  object, not to a `NullPointerException` ten calls later.
- **Invariants are asserted.** Every ADT method starts and ends with `assert checkRep()`. If a
  method breaks the invariant, the assertion fails *in that method*. `EventQueueRepTest` corrupts
  the table on purpose and shows `checkRep` trips.
- **Configuration is checked at start-up.** `run --check` and `doctor` report every missing
  variable or tool before any work starts, instead of failing on the first real event.
- **Bad external data becomes a value, not a crash.** A broken policy gives a list of errors with
  line and column; a malformed model answer becomes UNKNOWN; a broken manifest line is skipped and
  listed. These are expected situations, so they are handled, not thrown.

## 4. Localize what remains: tests and logs

- **Tests first, per partition.** Each failing test names one partition, so a red test already
  says which input class is wrong. BUG-3 was found this way: one assertion at "first run, before
  the report time" failed while all others passed.
- **Small steps.** Tests commit, then code commit, then CI. A failure appears within one small
  change.
- **Logs carry ids.** Every log line during processing carries the event id and finding id
  (SLF4J MDC), so one finding's path through the system can be followed with a single search.
  `RedactingEncoder` removes secret values from every log line.
- **The audit log explains decisions.** `audit show <id>` gives the input facts, the rule lines,
  the policy hash and the outcome, so "why did it do that?" is answered from data, not by
  re-running in a debugger.
- **`git blame`** tells when a line and its assumption entered the code (see `git-history.md`).

## Real examples

See `bugs.md`: BUG-1 (slow pattern on long input, localized with a timing harness), BUG-2 (Slack
webhook path printed by `toString`, caught by a test written first, localized with `git blame`)
and BUG-3 (wrong first report date, caught by a partition test). None was caught by a runtime
`assert` firing, which the course asks for; that is stated as a gap.
