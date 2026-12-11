# Slide outline

Twelve slides, about 10 minutes plus the demo. One idea per slide; the code and the demo carry the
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
11. **Quality evidence.** 401 tests, coverage 89.6% lines and 75.5% branches, CI on Linux and
    Windows, SpotBugs, CodeQL, secret scans, 200 dependencies decided in about a second.
12. **Limits and what is next.** Honest list: no NVD feed yet, Python and npm only, live tests to
    finish, branch coverage below target. Then the demo.

Backup: the dashboard screenshot `docs/images/dashboard.png` and the backup video.
