# Concept mapping

This document maps every item of the course brief to where it lives in SupplyGuard and **why** it
was built that way. Each row names files you can open and tests you can run. Gaps are stated, not
hidden; the last section lists them.

SupplyGuard is an agent for the *Defense & Security* domain: a supply-chain threat analysis
pipeline. Its telemetry is repository pushes and vulnerability advisories. Its rules are written in
a small policy language. Its control operations are fix pull requests, tickets and alerts, run by
concurrent workers.

Paths below are relative to `src/main/java/io/supplyguard/` (code) and
`src/test/java/io/supplyguard/` (tests) unless written in full.

## How the brief's vocabulary maps to this domain

| Brief term | SupplyGuard |
| --- | --- |
| Environmental telemetry | `core/TelemetryRecord`: push, pull request and advisory events (webhook, feed poller, simulator) |
| Custom DSL | The policy language, `src/main/antlr4/io/supplyguard/policy/Policy.g4` |
| System invariants | Rep invariants of the ADTs, plus product rules: never merge, never push to a default branch |
| Concurrent control operations | Worker threads that analyse repositories and run `OpenFixPr`, `OpenTicket`, `SendAlert`, `WriteLog` |
| `SystemGrid`, `ZoneState` | `adt/RepoGrid`, `adt/RepoState` |
| `ZoneAgentWorker` | `agent/RepoAgentWorker` |
| `TelemetryRecord`, `EventLog` | `core/TelemetryRecord`, `core/EventLog` |

---

## Phase 1: core design and verification

### UML diagrams and architectural specs

- **Where:** `docs/uml/`: use cases, components, class diagrams of entities
  (`class-entities.md`), agents (`class-agents.md`) and the command hierarchy
  (`class-commands.md`); a sequence diagram of UC-1, an activity diagram of the fix flow and a
  state diagram of an event (`behaviour.md`). Architecture reasoning is in `docs/course/design.md`.
- **Why:** we modelled first because the system has several independent parts (intake, analysis,
  policy, actions, alerts) and the boundaries between them had to be fixed before three people
  could work in parallel. Every outside service sits behind an interface (`GitHubClient`,
  `AdvisorySource`, `LlmClient`, `Notifier`, `TestRunner`, `HttpTransport`). That one decision is
  what lets every test run offline with mocks.
- **Diagrams are Mermaid text** so they live in Git, are reviewed in pull requests and render on
  GitHub without paid tools.

### Defensive contracts (pre/postconditions)

- **Where:** every public method has `@param`, `@return`, `@throws`, `@requires` and `@ensures`.
  `quality/ContractTagsTest` parses all main sources and fails the build if any public method,
  including overrides and interface methods, lacks the two contract tags. Javadoc doclint is on.
- **Example:** `adt/VersionRange` documents `contains(Version)` declaratively ("true exactly when
  version satisfies all bounds of some alternative") instead of describing the loop.
- **Why declarative:** a client needs *what* holds afterwards, not how it was computed. Operational
  specs change whenever the implementation changes; declarative ones do not.
  `docs/course/specifications.md` compares declarative and operational, stronger and weaker, and
  deterministic and underdetermined specs with examples from the code.
- **Failing fast:** preconditions on external input are checked and throw (`core/Checks`), so a
  bad repository name or blank id fails at the boundary with a clear message. Internal invariants
  use `assert`.

### Equivalence partitioning and test-first

- **Where:** each test class starts with a comment listing its partitions and boundaries, for
  example `adt/VersionRangeTest`, `decider/SeverityCalculatorTest` (score boundaries 0.0, 3.9,
  4.0, 6.9, 7.0, 8.9, 9.0, 10.0) and `notifier/OutboxTest`. Test method names carry the
  requirement id (`fr18_...`, `t85_...`).
- **Test-first:** in every phase the tests were committed before the code that passes them; the
  Git history shows pairs such as "Add phase 8 tests ..." followed by "Wire the service ...".
- **Black-box and white-box** tests are tagged `@Tag("blackbox")` (61 classes) and
  `@Tag("whitebox")` (12 classes: corrupted-representation `checkRep` tests and race tests). White-box tests were guided by
  the JaCoCo branch report.
- **Why:** writing the partitions first forced us to decide behaviour at the edges (an empty
  manifest, a score of exactly 7.0, a report time that fires twice) before code existed, which is
  where most of our defects would otherwise have been.

### Immutability and defensive copying

- **Where:** all data transfer objects are records that copy their collections in the compact
  constructor and return unmodifiable views: `core/TelemetryRecord`, `core/EventLog`,
  `core/Finding`, `core/Advisory`, `core/AuditRecord`, `core/Decision`, the command records.
  `core/ImmutabilityTest` mutates every input and output it can reach and checks the object did
  not change. `adt/AliasingTest` shows the aliasing bug of returning an internal list, then the
  fix.
- **Why:** these objects cross threads (inbox to dispatcher to workers). An immutable object needs
  no lock to be shared safely, so immutability removed a whole class of races instead of guarding
  against them. `docs/course/mutability.md` lists the few classes that are mutable on purpose and
  their contracts.

### Recursive search routing

- **Where:** `adt/DependencyGraph.findPath` and its private recursive helper `search` find a path
  from a root package to a vulnerable one (depth-first, with a visited set). Also:
  `analyzer/RequirementsParser.read` follows nested `-r` includes recursively with cycle
  detection, and `policy/ExprOps.evaluate`, `toText` and `fieldsUsed` recurse over the policy
  tree.
- **Termination:** each call marks one node visited before recursing, and only recurses into
  unvisited nodes. The visited set grows strictly and is bounded by the node count, so the
  recursion depth is at most the number of nodes. A depth limit throws `GraphTooDeepException`
  instead of overflowing the stack. The proof is in `docs/course/recursion.md`.
- **Tests:** `adt/DependencyGraphTest` covers the empty graph, a cycle, a diamond (each node
  visited once), a node not reachable from any root, a chain just below the depth limit and a
  chain of 5 000 that stops with a clear error.
- **Why recursion here:** a dependency tree *is* a recursive structure, so the recursive search
  mirrors the data, and the path falls out of the call stack ("why is this package here?"), which
  is exactly the evidence a fix pull request needs.

### Bug fix sprint

- **Where:** `docs/course/bugs.md` records seventeen real bugs with symptom, reproduction, location,
  cause and fix. BUG-4 and BUG-5 were found by the soak runs (`scripts/soak.ps1`); each has a
  failing test committed before its fix on a `bugfix/*` branch (`EventQueueTest.bug4_...`,
  `bug5_...`).
- **With runtime assertions:** BUG-6 and BUG-8 were reproduced and localized by an `assert` that
  states the rule they broke, run on the old code. This was done after the fixes: all seventeen
  bugs were first caught by failing tests, a timing harness, thread dumps, live runs, code reading
  or peer review, not by an assertion firing.

---

## Phase 2: data abstraction and parsing

### ADTs with abstraction function and rep invariant

- **Where:** `adt/Version`, `adt/VersionRange`, `adt/DependencyGraph`, `adt/RepoState`,
  `adt/RepoGrid`, plus `policy/PolicyHolder` and `core/Redactor`. Each class comment states the
  **abstraction function**, the **rep invariant**, **safety from rep exposure** and **thread
  safety**. The store classes (`EventQueue`, `ActionLedger`, `AuditStore`, `Outbox`, `Reports`)
  document AF and RI over their database tables; `Outbox` and `Reports` leave the checking to the
  table's own constraints and have no `checkRep()`.
- **Example (`RepoGrid`):** AF(states) = the set of monitored repositories, each with what is known
  about it (inventory, open findings, last analysed commit). RI: every key equals the name of the
  state it maps to; each `RepoState` has its own RI over its inventory and findings.
- **checkRep catching corruption:** `store/EventQueueRepTest` corrupts the table directly (two
  leased events for one repository, a lease without an owner) and shows `checkRep` trips; the
  ADT white-box tests do the same by reflection (see the next section).
- **checkRep():** each of those classes, except `Outbox` and `Reports`, calls its private
  `checkRep()` as `assert checkRep()` at the start and end of every public method
  (`quality/CheckRepTest` enforces it for `adt/`). The one method without it is
  `PolicyHolder.current()`, a single atomic read that takes no lock. Tests and the service run with
  `-ea` (Surefire `enableAssertions`, and the README starts the jar with `java -ea`).
- **An invariant instead of a precondition:** an invalid `VersionRange` cannot be constructed, so
  no method needs the precondition "range is valid".
- **Why:** the grid is shared by all workers. Writing its invariant down told us exactly what the
  lock must protect, and `checkRep` turns a silent corruption into an immediate failure at the
  method that caused it. `docs/course/adts.md` explains each ADT's creators, producers, observers
  and mutators.

### Prevention of representation exposure

- **Where:** `RepoGrid.snapshot` returns an immutable `RepoSnapshot` copy, never the mutable
  `RepoState`. `DependencyGraph.nodes/children` return copies.
- **Audit (T3.3):** `RepoStateTest.t33_changingPassedInOrReturnedCollectionsLeavesTheStateUnchanged`,
  `RepoGridTest.t33_snapshotsAreIndependentCopies`, `DependencyGraphTest.nfr6_returnedListsAreCopies`
  and `AliasingTest.mut_repoStateReturnsCopiesSoOutsideChangesFail` modify every collection passed
  in or returned, then use observers to show the ADT did not change. `AliasingTest` also shows a
  deliberately leaky holder being changed from outside, so the test is known to detect exposure.
- **checkRep works (T3.2):** the white-box tests `RepoStateRepTest`, `DependencyGraphRepTest`,
  `RepoGridTest.t32_...` and `EventQueueRepTest` corrupt the representation by reflection or SQL
  and show `checkRep` trips.
- **Static check:** SpotBugs' `EI_EXPOSE_REP` and `EI_EXPOSE_REP2` detectors fail the build; the
  only exclusion (`spotbugs-exclude.xml`) is `Service.Parts`, which passes shared service objects on
  purpose and says so.

### ANTLR grammar (.g4) design

- **Where:** `src/main/antlr4/io/supplyguard/policy/Policy.g4`. Maven regenerates the parser on
  every build with tool and runtime 4.13.2.
- **The language:**

  ```
  IF severity >= HIGH AND reachable == true THEN pr, alert(github), alert(slack)
  IF severity == MEDIUM AND reachable != false THEN ticket
  IF severity >= LOW THEN log
  ```

- **Why a DSL:** security teams change their rules more often than the code. A policy file can be
  reviewed in a pull request, validated with line numbers (`policy validate`), hashed, and swapped
  at run time, while the agent's code stays fixed. Precedence (NOT over AND over OR) is encoded in
  the grammar's rule order rather than in the evaluator. `docs/course/grammar.md` explains
  terminals, nonterminals and operators and shows a saved parse tree;
  `docs/course/little-language.md` explains the syntax and meaning.

### AST construction and parse tree traversal

- **Visitor:** `policy/AstBuilder` extends the generated visitor and builds our own syntax tree:
  `Expr = Not | And | Or | Compare` (`policy/Expr`), inside `Rule` and `Policy`. No ANTLR type
  leaves the `policy` package.
- **Listener:** `policy/ChannelCollector` walks the parse tree with a listener to collect the alert
  channels a policy uses.
- **Error recovery:** `policy/PolicyCompiler` replaces ANTLR's console listener with one that
  records every syntax error with line and column, then runs `PolicyValidator` for semantic
  errors (no rules, unknown field, unknown or unsupported channel such as `telegram`). A broken policy returns a
  `ParseResult` with all errors; nothing is thrown, the application keeps running and
  `PolicyHolder.reload` keeps the previous policy active (`policy/PolicyHolderTest`,
  `app/EndToEndTest.t82_uc4ReportAndUc5PolicyUpdate`).
- **Round trip:** parsing `toText(tree)` gives the same tree (`policy/PolicyLanguageTest`).
- **Why our own AST:** the generated parse tree is tied to the grammar's shape. Our tree is a small
  recursive datatype that the evaluator, the validator and `toText` can recurse over, and it can be
  stored, compared and hashed independently of ANTLR.

---

## Phase 3: concurrency and system integration

### Shared-memory and message-passing models

- **Message passing:** producers (webhook receiver, simulator) hand immutable `TelemetryRecord`s to
  the engine's `LinkedBlockingQueue` inbox (`agent/Engine`). A single `agent/Dispatcher` thread moves
  them into the durable queue. Producers share nothing else with workers.
- **Shared memory:** the durable `store/EventQueue` (SQLite, one lock), the repository state
  `adt/RepoGrid` (fair `ReentrantLock`), and the active policy in `policy/PolicyHolder`
  (`AtomicReference` to an immutable `Policy`).
- **Why both:** message passing keeps producers simple and decoupled. The queue is shared memory
  because it must survive a crash (NFR-2), and because "at most one event per repository at a
  time" is a question about all events together that one SQL statement answers atomically. Full
  argument: `docs/course/concurrency.md`.

### Thread safety and race-condition proofs

- **Arguments:** every shared class states its thread-safety argument in Javadoc; the lock order
  (RepoGrid before Database, and in practice never both) is in `docs/course/concurrency.md`.
- **Race demonstration:** `agent/ClaimRaceTest` shows a naive check-then-act claim handing the same
  event to two workers, then the locked version and the real `EventQueue.claim` never doing so
  (8 threads, 100 rounds each).
- **Stress tests:** `agent/EngineConcurrencyTest` (T5.2 to T5.7): 8 workers and 1 000 events
  processed exactly once; one repository never processed twice at once; no action lost or
  repeated across 20 seeds; every decision uses one complete policy while another thread reloads
  it non-stop; shutdown under load loses nothing.
- **Why these tools:** a lock where an operation must be atomic across several fields (grid, queue
  claim); an atomic reference where readers must never block and the value is immutable (policy);
  atomics for counters and stop flags.

### DSL execution engine (code as data)

- **Where:** `agent/EventProcessor.handle` reads the policy **once per event** from the holder,
  evaluates each finding with `policy/PolicyEvaluator` (which walks the syntax tree), passes the
  decision through `decider/PolicyGate` (the model may propose but never add or lower actions),
  and `agent/CommandExecutor` executes the resulting commands against the live stream.
- **Code as data:** the rules are not Java code. They are a tree loaded at run time, stored with
  its SHA-256 hash in `policy_versions`, and replaceable without restarting
  (`Service.reloadPolicy`). Every audit row records the policy hash and the rule lines that fired,
  so any action can be traced to the exact rule text that caused it (`audit show`).
- **Live stream:** `simulate` drives seeded telemetry through the real engine; `run` drives real
  webhooks and the advisory feed through the same engine (`app/Service`).

### Team Git flow and peer code reviews

- **Where:** feature branches per phase (`feature/phase-N-...`), small commits with clear messages,
  tests committed before code, and one pull request per phase (#1 to #13). CI runs the full build
  on Linux and Windows, CodeQL and a secret scan on every pull request.
  `docs/course/review-checklist.md` is the review checklist; `docs/course/git-history.md` shows
  the history; `docs/course/version-control.md` compares Git with SVN.
- **Gap:** Ali and Musa reviewed the merged pull requests in writing only after the merge, and most
  later ones were merged by the owner without an approval (`docs/course/git-history.md`).

---

## Beyond the brief: agentic behaviour

The brief asks for an agentic AI system. SupplyGuard's agency is bounded on purpose:

- The model (`llm/`) is asked only when static analysis says UNKNOWN. Its answer is parsed
  strictly (`AssessmentParser`); bad output becomes UNKNOWN, never an action.
- `decider/PolicyGate` lets the policy, not the model, choose actions. A model proposal outside the
  policy is blocked and audited (`CommandExecutor.auditBlocked`).
- `GuardedLlmClient` enforces a daily budget, a timeout and a fallback provider.
- The agent can open branches under `supplyguard/` and pull requests, but has no merge or push
  operation at all (`github/GitHubClient` has none; `github/GitHubSafetyTest`).
- Repository code and advisory text are treated as untrusted data: never executed by the agent
  (`analyzer/NoScriptExecutionTest`), sanitised before it reaches GitHub or Slack, and tests run in
  a Docker container with no network, no capabilities and no secrets (`actions/DockerTestRunner`).

## Gaps (honest list)

| Item | State |
| --- | --- |
| Peer code reviews on merged PRs | Written for #6 to #28, but after the merge; of the later ones only #30, #31 and #36 were approved first |
| Each member commits under their own account | Yes, but Ali and Musa only from the last week on |
| Bugs localized with runtime assertions | BUG-6 and BUG-8, but only after they were fixed; no assertion found a bug first |
| NVD feed (SRS FR-2) | Not built; only GitHub advisories |
| Live tests T7.10, T8.9, T6.8 | Not run in full. The live agent did open real tickets and a real, tested fix pull request (supplyguard-demo #11) |
| Branch coverage | 75.4% overall, below the 85% target |
| Ecosystems | Python and JavaScript only |
