# Slide outline

Twenty-one slides, about 15 minutes plus the demo; slides 14 to 20 answer the topic checklist and
can be shown quickly or kept for questions. One idea per slide; the code and the demo carry the
detail.

1. **SupplyGuard.** An agent that finds vulnerable dependencies, decides with a policy you write,
   and opens a tested fix pull request. Team names. Domain: Defense & Security, supply-chain
   threat analysis.
2. **The problem.** Most applications are mostly third-party code. A new advisory lands; someone
   must find which repositories are affected, whether the flaw is actually used, and fix it
   safely. Today that is manual and slow.
3. **What the agent does (UC-1).** Push → parse manifests → match advisories → reachability →
   severity → policy → tested pull request → alerts. Use the sequence diagram from
   `docs/uml/behaviour.md`.
4. **Architecture.** Component diagram. Every outside service behind an interface, so the whole
   system runs offline with mocks.
5. **Design and contracts.** Immutable records, sealed command hierarchy, `@requires` and
   `@ensures` on every public method, enforced by a test. One example contract.
6. **ADTs.** `RepoGrid` and `DependencyGraph`: abstraction function, rep invariant, `checkRep`
   asserted on entry and exit, snapshots instead of internal state.
7. **Recursion.** `findPath`: base cases, visited set, termination argument, depth limit.
8. **The policy language.** Three-line example, the grammar, our own AST (`Expr = Not | And | Or |
   Compare`), visitor and listener, errors with line and column, safe reload.
9. **Concurrency.** Message passing into the inbox, shared memory in the queue, grid and policy
   holder; the race we demonstrate and its fix; stress results.
10. **Safety of an agent.** The model only proposes; the policy decides; no merge operation exists;
    tests run in a locked-down container; secrets never printed.
11. **Quality evidence.** 406 tests, coverage 89.7% lines and 75.6% branches, CI on Linux and
    Windows, SpotBugs, CodeQL, secret scans, 200 dependencies decided in about a second.
12. **What the long runs found.** Soak run 1 found BUG-4 (claim scan), run 2 found BUG-5 (checkRep
    scan), run 3 on the fixed build. Memory flat in every run.
13. **The operator view.** Dashboard screenshot; the six pages and the plain-language help.
14. **Course topics at a glance.** 25 topics from weeks 1 to 17, counted by status: from the start
    (in the code when that part was first written), added later (added afterwards to existing
    code), partly, not yet (team), not implemented (with the reason).
15. to 19. **Course topics, week by week.** For each topic: the classes and tests that implement
    it, and its status.
20. **Changed from the requirements.** Planned, what we did, why (`docs/srs-1.1-changes.md`).
21. **Limits, then the demo.** Root-level Python and npm manifests only, deep npm flaws become
    tickets, one process per database. Then the demo.

The deck itself is `docs/demo/SupplyGuard-slides.pptx`, with speaker notes on every slide.
Backup: the dashboard screenshot `docs/images/dashboard.png` and the backup video.
