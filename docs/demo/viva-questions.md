# Viva question bank

Every member should be able to answer every question, pointing to the file named. Practise in
pairs: one asks, one answers without notes, then swap (T9.6).

## Design and UML

1. **Why model before coding?** Five independent parts had to agree on interfaces before three
   people could work in parallel. Every outside service is an interface, which is why all tests run
   offline. (`docs/course/design.md`, `docs/uml/components.md`)
2. **Walk through UC-1 on the sequence diagram.** (`docs/uml/behaviour.md`)
3. **Why is `Command` a sealed interface?** The set of actions is closed; a switch must handle all
   four records, and adding one breaks incomplete switches at compile time. (`core/Command.java`)

## Specifications and contracts

4. **Declarative versus operational spec, with an example from your code.** `VersionRange.contains`
   says *what* is true of the result, not how the loop runs. (`docs/course/specifications.md`)
5. **Stronger versus weaker spec?** A stronger spec has a weaker precondition or a stronger
   postcondition; it can replace the weaker one safely.
6. **How do you know every public method has a contract?** `ContractTagsTest` parses all sources
   and fails the build otherwise.
7. **When do you throw and when do you assert?** Throw for bad input from outside (callers can
   cause it); assert for invariants that only a bug in our own code could break.

## Testing

8. **Show the partitions of one test class and a boundary value.** `SeverityCalculatorTest`:
   bands below 4, 4 to 6.9, 7 to 8.9, 9 to 10; boundaries 3.9, 4.0, 6.9, 7.0, 8.9, 9.0.
9. **Black-box versus white-box?** Black-box from the spec only; white-box from the code, for
   example rep-exposure tests and the JaCoCo branch report. Tagged separately.
10. **How do tests avoid the network?** Mocks behind every interface (`MockGitHub`,
    `MockLlmClient`, recording notifiers); `HttpTransport` is replaced in client tests.
11. **What does 75.4% branch coverage tell you, and what not?** Which branches ran, not that their
    results were checked. Lines are at 90.0%; the branches that run least are GitHub and Docker
    error paths, which the tests reach through mocks.

## Immutability

12. **How is `TelemetryRecord` immutable?** A record with final fields; the compact constructor
    copies the attribute map with `Map.copyOf`, so neither the caller's map nor the returned one can
    change it. (`core/ImmutabilityTest`)
13. **Show the aliasing bug and its fix.** (`adt/AliasingTest`)
14. **What is mutable on purpose?** `RepoState`, the grid, the stores; each documents its contract.
    (`docs/course/mutability.md`)

## Recursion

15. **Explain `findPath`.** Base cases: target found, already visited, no unvisited children. Each
    call marks one vertex visited before recursing, so unvisited vertices strictly decrease: it
    terminates. Depth limit 1000 gives a clear error instead of a stack overflow.
    (`adt/DependencyGraph.java`, `docs/course/recursion.md`)
16. **Where else is recursion used?** Nested `-r` requirement files; evaluating and printing the
    policy tree.

## ADTs and invariants

17. **Give `RepoGrid`'s AF and RI.** AF: the set of monitored repositories with what is known about
    each. RI: every key equals the name of the state it maps to.
18. **Where is `checkRep` called and what if assertions are off?** At the start and end of every
    public method, as `assert checkRep()`. With assertions off it does nothing, so tests and the
    service run with `-ea`; safety checks that matter for users are exceptions, not asserts.
19. **How do you prevent rep exposure?** Return immutable snapshots and copies, never internal
    objects; copy inputs; tests try to mutate them (`RepoStateTest.t33_...`, `AliasingTest`);
    SpotBugs fails the build on exposure.
20. **An invariant that replaces a precondition?** An invalid `VersionRange` cannot be built, so no
    method needs "range is valid".

## Grammar, ANTLR, AST

21. **Read the grammar: terminals, nonterminals, precedence.** (`Policy.g4`; NOT binds tighter than
    AND, which binds tighter than OR, by alternative order.)
22. **Why your own AST instead of the parse tree?** A small recursive datatype the evaluator,
    validator and printer recurse over; no ANTLR type leaves `policy`.
23. **Visitor versus listener in your code?** `AstBuilder` (visitor, returns values) builds the tree;
    `ChannelCollector` (listener, enter callbacks) collects alert channels.
24. **What happens with a broken policy at run time?** All errors with line and column; the old
    policy stays active; nothing crashes. Demo: `docs/demo/broken.policy`.

## Concurrency

25. **Where is message passing and where is shared memory?** Inbox `BlockingQueue` (message
    passing); `EventQueue`, `RepoGrid`, `PolicyHolder` (shared memory). (`docs/course/concurrency.md`)
26. **Explain the race in `ClaimRaceTest`.** Check-then-act on a concurrent map: each call is atomic,
    the pair is not; two workers can claim one event. Fix: one atomic step under one lock.
27. **Why can't a reader see half a policy?** `Policy` is immutable and published through an
    `AtomicReference`; the processor reads it once per event.
28. **Can the system deadlock?** Two locks with a fixed order (grid before database), and in
    practice no thread holds both at once.
29. **Why are races hard to reproduce?** They need a rare interleaving; logging or a debugger changes
    timing. We repeat stress tests and rely on written arguments.

## DSL engine and agent safety

30. **What does "code as data" mean here?** The rules are a tree loaded at run time, hashed and
    swappable; the engine executes whatever actions the tree produces. Every audit row stores the
    hash and rule lines.
31. **What may the LLM do?** Only answer "is this reachable?" when static analysis cannot. It may
    propose; `PolicyGate` blocks anything the policy did not choose and audits it.
32. **How do you guarantee the agent never merges?** The GitHub client has no merge or default-branch
    push method; agent branches must start with `supplyguard/`. (`GitHubSafetyTest`)
33. **How are untrusted tests run?** Docker with no network for the test step, no capabilities, no
    secrets, resource and time limits. (`actions/DockerTestRunner.java`)
34. **How are secrets kept out of logs?** Environment only; `RedactingEncoder` masks their values in
    logs, `Redactor` in CLI output; BUG-2 was a path leak we fixed.

## Git and teamwork

35. **Show your branching model.** One feature branch per phase; tests commit then code commit;
    pull request; CI. (`docs/course/git-history.md`)
36. **Git versus SVN?** (`docs/course/version-control.md`)
37. **What did your review checklist catch?** Six real bugs, BUG-11 to BUG-16 in `bugs.md`: for
    example deletable check-history rows (BUG-11), broken links in GitHub alerts (BUG-13) and a demo
    reset that deleted real reports (BUG-16). Answer from the reviews you wrote.

## Debugging

38. **Walk through one bug from symptom to fix.** BUG-2 or BUG-3. (`docs/course/bugs.md`)
39. **How do types and immutability prevent bugs?** (`docs/course/debugging.md`)

## Follow-up questions on our evidence

- **How were the pull requests reviewed?** Every change went on its own branch and pull request,
  and CI built and tested it on Linux and Windows. Ali and Musa reviewed #6 to #28 in writing on
  GitHub using `review-checklist.md`; #30, #31 and #36 were approved by a teammate. The reviews
  found BUG-11 to BUG-16, each logged and fixed (`docs/course/git-history.md`).
- **Show a bug localized with an assertion.** BUG-8: the rule is "a new commit is recorded as seen
  only if its event is in the queue", written as an `assert` in `Service.check`. On the code
  before the fix, 7 of 9 `ConnectReposTest` tests stop with `AssertionError` at that line.
  BUG-6: `OutboxDispatcher.deliverDue` asserts that every channel has a deliverer; on the old code
  `OutboxTest` stops with "No deliverer for GITHUB". Both fixes came with a failing test first.
- **How long has it run without problems?** Run 3 on the fixed build: 105 minutes, all 66,532
  events done, no errors, memory flat (median 255 MB). Run 4 on the build with all 18 fixes:
  about 153 minutes, 98,338 events at about 643 a minute, no errors, memory flat (median 246 MB).
- **Has it worked against real GitHub?** Yes. The running agent opened real tickets
  (supplyguard-demo #1 to #10) and a real fix pull request whose tests passed in Docker
  (supplyguard-demo #11), and it noticed real commits on the demo repository.
- **Your SRS planned 85% branch coverage. Where are you?** 75.4% branches and 90.0% lines. The
  branches that run least are GitHub and Docker error paths; the decision logic, the policy
  language and the ADTs are covered, and CI fails the build if coverage drops.
- **Where do advisories come from?** GitHub's advisory database, which already carries CVSS scores
  and affected version ranges. NVD would be a second `AdvisorySource`; the interface is there.
- **Where do alerts go?** Into an outbox in the database, retried with backoff until delivered to
  the GitHub alert repository or Slack address set in the configuration.
