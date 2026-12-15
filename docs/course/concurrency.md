# Concurrency in SupplyGuard

SupplyGuard watches several repositories at once. Events arrive while earlier ones are still
being handled, and some are delivered twice. The policy can be changed while all of this runs.
This note shows where the code uses message passing and where it uses shared memory, why each
shared class is safe, and how we tested it.

## The pipeline

```
TelemetrySimulator ──submit──▶ inbox ──Dispatcher──▶ EventQueue ──claim──▶ RepoAgentWorker × N
 (later: webhooks)   BlockingQueue   (1 thread)     (SQLite, durable)        │
                                                                             ▼
                                         EventProcessor: analyse → RepoGrid → PolicyEvaluator
                                                                             │
                                         CommandExecutor: ActionLedger → ActionAdapter → AuditStore
```

| Part | File | Model |
| --- | --- | --- |
| Inbox | [Engine.java](../../src/main/java/io/supplyguard/agent/Engine.java) (`LinkedBlockingQueue`, capacity 10 000) | **message passing**: producers hand over immutable `TelemetryRecord`s and share nothing else |
| Dispatcher | [Dispatcher.java](../../src/main/java/io/supplyguard/agent/Dispatcher.java) | one thread; moves messages into the durable queue |
| Durable queue | [EventQueue.java](../../src/main/java/io/supplyguard/store/EventQueue.java) | **shared memory** (rows in SQLite) behind one lock |
| Workers | [RepoAgentWorker.java](../../src/main/java/io/supplyguard/agent/RepoAgentWorker.java) | N platform threads, each with its own loop |
| Repository state | [RepoGrid.java](../../src/main/java/io/supplyguard/adt/RepoGrid.java) | **shared memory** behind a fair `ReentrantLock` |
| Active policy | [PolicyHolder.java](../../src/main/java/io/supplyguard/policy/PolicyHolder.java) | **shared memory** in an `AtomicReference` to an immutable `Policy` |
| Ledger and audit | [ActionLedger.java](../../src/main/java/io/supplyguard/store/ActionLedger.java), [AuditStore.java](../../src/main/java/io/supplyguard/store/AuditStore.java) | shared database, same lock as the queue |

Producers use message passing so they never touch the workers' data. The queue is shared
memory because it must survive a restart (NFR-2), and because "one event per repository at a
time" is a question about all events together, which one SQL query answers atomically.

## Thread-safety arguments

Each shared class states its argument in its Javadoc. In short:

- **Database / EventQueue / ActionLedger / AuditStore / PolicyVersions.** One fair
  `ReentrantLock` in `Database` guards the single connection. Every public method holds it
  for its whole run, and every write is a `BEGIN IMMEDIATE` transaction. So each method is
  atomic, including `claim`, which checks and marks an event in one step.
- **RepoGrid.** Its own fair lock guards a map of mutable `RepoState`s. Callers only get
  immutable `RepoSnapshot` copies, so no reference to the mutable state escapes the lock.
- **PolicyHolder.** `current()` reads an `AtomicReference` without locking. `Policy` is
  immutable, so a reader sees the whole old policy or the whole new one, never a mixture.
  `reload` is `synchronized` so the stored history and the reference change together.
  `EventProcessor` reads the policy **once per event**.
- **Engine, Dispatcher, RepoAgentWorker.** The stop flags are `AtomicBoolean`s. The counters
  are `AtomicLong`s. Wake-ups go through a `Semaphore`. Each worker's loop variables are
  confined to its own thread.
- **CommandExecutor.** It has no mutable state. Two threads never run the same action key at
  once: the key contains the finding id, the finding id contains the repository, and the queue
  leases at most one event per repository.
- **ConsoleAdapter / RecordingAdapter.** Each printed line and each list update happens under a
  lock.

### Lock order

There are two locks: the RepoGrid lock and the Database lock. The rule is **RepoGrid before
Database, never the reverse**. In practice no thread holds both at once: `EventProcessor`
finishes each grid call before the executor touches the database. A thread that never holds
two locks at once cannot be part of a deadlock cycle. `PolicyHolder.reload` holds its monitor
while it takes the Database lock, and no code takes them in the opposite order.

## The race we demonstrate (T5.5)

[ClaimRaceTest.java](../../src/test/java/io/supplyguard/agent/ClaimRaceTest.java) has a
naive claim:

```java
if (owner.containsKey(event)) return Optional.empty();   // check
Thread.sleep(1);                                          // window
owner.put(event, worker);                                 // act
```

Each map call is atomic (`ConcurrentHashMap`), but the pair is not. Two workers can both
pass the check before either acts, so both take the same event. That would mean the same pull
request opened twice. The fix is to make check and act one atomic action under one lock
(`LockedClaim`). The real `EventQueue.claim` does exactly this, with the database lock and a
single transaction. The test shows the naive version giving the event to both workers, the
locked version never doing so, and 8 threads racing for each of 100 events in the real queue
with exactly one winner every time.

## Stress tests and why races hide

| Test | What | Repeats |
| --- | --- | --- |
| T5.2 `t52_eightWorkersHandleAThousandEventsExactlyOnce` | 8 workers, 1 000 events, 25 repositories | 1 run, 1 000 claims |
| T5.3 `t53_oneRepositoryIsNeverProcessedTwiceAtOnceAndKeepsItsOrder` | 150 events, one repository | 5 |
| T5.4 `t54_noActionIsLostOrRepeated` | 100 simulated events, 3 repositories, full pipeline | 20 (one seed each) |
| T5.5 `ClaimRaceTest` | naive, locked and real claim | 100 rounds each |
| T5.6 `t56_eachDecisionUsesOneCompletePolicyWhileItChanges` | a thread reloads the policy non-stop during 300 events | 1 run, thousands of swaps |
| T5.7 `t57_shutdownWhileBusyLeavesTheRestForTheNextRun` | stop after about 30 of 300 events, then restart | 1 |

Races are hard to reproduce for several reasons. They need an unlucky interleaving, and the
scheduler rarely produces it. Adding a print statement or a debugger changes the timing, so
the bug disappears while you look at it. A fast machine or a single core may never interleave
the two steps at all. So a test that passes once proves little. We repeat the tests, widen the
window on purpose where we want to *show* a race (the 1 ms pause), and rely on the design
arguments above for the rest. On 11 December we ran the three concurrency suites five extra
times in a row: 180 runs, no failure.

## Shutdown and restart (NFR-2)

`Engine.shutdown` stops the dispatcher, which stores everything still in the inbox. Then it
sets the workers' stop flag. A worker checks the flag only *between* events, so the event in
hand is finished and marked done. Events not yet started stay `queued` in SQLite. At the next
`start`, `EventQueue.recover()` releases any lease left by a crashed run, and the work goes on.
T5.7 and `nfr2_aLeaseLeftByACrashedRunIsReleasedAtStart` check this. Actions are not repeated
after a restart, because the ledger remembers every action that finished. An action that was
started but never finished is performed again, so real adapters must check whether their
work already exists (phase 6 uses a marker in the pull request body).

## Known limits

- Leases last 5 minutes. While a handler runs, a helper thread renews its lease every minute
  (BUG-9). A handler that never returned would keep its repository's lease until a restart, so
  every handler must limit its own waiting time, as the Docker and HTTP steps do.
- The ledger update and the audit row are two transactions. A crash between them leaves a
  finished action without its SUCCEEDED row. The next attempt then records DUPLICATE.
- Only one process may use a database file at a time. `recover()` assumes it.
