# Course checklist

Tick an item only when its evidence exists in the repository. P means build phase.


**Week 1: design, modelling and UML**
- [x] P0: docs/course/design.md explains why the design was modelled first, the chosen architecture and one rejected alternative. (Draft; team to review.)
- [x] P0: use case and component diagrams in docs/uml/ (Mermaid or PlantUML, both free).
- [x] P1: class diagrams for core entities, the agent structure and the command hierarchy.
- [x] P9: sequence diagram of UC-1, activity diagram of the fix flow and state diagram of an event, matching the code. (docs/uml/behaviour.md)

**Week 2: static checking, validation and test design**
- [x] P0: compiler warnings and SpotBugs fail the build; note one real error they caught. (Phase 8: SpotBugs EI_EXPOSE_REP failed the build because DailyReport getters returned their fields; fixed by returning copies.)
- [x] P1 to P8: failing tests are committed before the code that passes them. (Tests commit then code commit in each phase; see git-history.md.)
- [x] P1 to P8: each test class lists equivalence partitions and boundary values. (74 of 74 test classes.)
- [x] P2 onward: black-box and white-box tests are tagged separately; white-box tests use the JaCoCo branch report.
- [x] P9: docs/course/validation.md separates verification from validation against the use cases.

**Week 3: unit testing, code review and version control**
- [x] P1 onward: unit tests run without network access. (DockerSandboxIT is opt-in via SUPPLYGUARD_DOCKER_TESTS=1.)
- [x] P0: docs/course/review-checklist.md covers naming, duplication, magic numbers, failing fast, contracts and tests.
- [ ] Every phase: feature/\* or bugfix/\* branch, merged by pull request with a teammate's written review. **Reason:** every phase has a branch and a PR, and Ali and Musa reviewed all of them (#6 to #28) in writing, but only after the owner had merged them with an admin override. Of the later PRs, #30, #31 and #36 were approved before the merge. See git-history.md.
- [x] Every phase: atomic commits with clear messages and a phase tag. (Tags phase-0 to phase-8 on the merge commits.)
- [x] P9: docs/course/version-control.md compares SVN with Git.

**Week 4: specifications**
- [x] P1 onward: every public method has @param, @return, @throws, @requires and @ensures. (ContractTagsTest and doclint.)
- [x] P1: docs/course/specifications.md compares declarative and operational specs.
- [x] P1: the note also compares stronger and weaker, and deterministic and underdetermined specs.

**Week 5: avoiding debugging, assertions and localizing bugs**
- [x] P1 onward: assertions check invariants and postconditions; bad external input raises exceptions.
- [x] P0: tests and the service run with assertions enabled; assertions have no side effects. (Surefire enableAssertions; start with java -ea.)
- [x] P5 onward: logs carry event and finding IDs.
- [x] P8: docs/course/debugging.md explains how types, immutability, fail-fast checks and tests prevent or localize bugs.

**Week 6: mutability and contracts**
- [x] P1: records copy mutable inputs and return unmodifiable collections.
- [x] P1: tests try to mutate inputs and outputs and fail to change the object.
- [x] P3: a test shows the aliasing risk of returning an internal list, then the fix.
- [x] P3: docs/course/mutability.md lists what is mutable on purpose and its contract.

**Week 7: recursion**
- [x] P2: recursive search for a dependency path, with base cases and cycle handling.
- [x] P2: nested requirement files are read recursively with cycle detection.
- [x] P2: docs/course/recursion.md proves termination and explains the choice of subproblem, helper parameters and common mistakes.
- [x] P2: tests cover empty input, cycles and a very deep chain.
- [x] P4: the policy tree is evaluated recursively.

**Week 8: debugging (bug fix sprint)**
- [x] P2 onward: docs/course/bugs.md records symptom, reproduction, location, cause and fix. (BUG-1 to BUG-18; BUG-4 and BUG-5 were found by the soak runs in phase 9, BUG-6 to BUG-9 by reading the code, BUG-10, BUG-17 and BUG-18 while preparing the demo, BUG-11 to BUG-16 in peer review.)
- [ ] P2 onward: a failing test is committed before each fix, on a bugfix/\* branch. **Reason:** done for BUG-6 to BUG-15, BUG-17 and BUG-18, for BUG-4 (393b4f0, then 71b7ea4, on bugfix/claim-scan-holds-db-lock) and BUG-5 (9281519, then b1153d6, on bugfix/bug5-checkrep-scan). BUG-2's failing test was committed before its fix (8622740, then 1e6b012), but on the phase 8 feature branch; BUG-1 and BUG-3 were caught before their code was first committed, and BUG-16 is in the demo scripts, which have no automated test.
- [x] By P8: at least two non-trivial real bugs are localized with runtime assertions. (BUG-6 and BUG-8, on the old code. Done in phase 9, after they had been found by reading and fixed; no assertion found a bug first. See the last section of bugs.md.)

**Week 10: abstraction and abstract data types**
- [x] P2 and P3: each ADT lists its creators, producers, observers and mutators.
- [x] P3: docs/course/adts.md explains what abstraction means and why each ADT hides its representation.
- [x] P2 and P3: clients use only the ADT operations.

**Week 11: abstraction function and invariants**
- [x] P2 and P3: each ADT documents AF, RI and safety from rep exposure.
- [x] P2 and P3: private checkRep() is asserted at the start and end of every public method. (Until phase 9 most observers checked only at the start; `CheckRepTest` now enforces both ends.)
- [x] P2: one example where an invariant replaces a precondition (an invalid VersionRange cannot exist).
- [x] P3: white-box tests show that internal state cannot be changed from outside.

**Week 12: recursive data types, regular expressions and grammars**
- [x] P4: the policy tree is written as a datatype definition: Expr = Not, And, Or or Compare.
- [x] P4: evaluate, toText and fieldsUsed recurse over it; parsing toText(tree) returns the same tree.
- [x] P2: advisory regular expressions use named groups and are tested, including very long input.
- [x] P4: docs/course/grammar.md explains terminals, nonterminals and operators.

**Week 13: parser generators and ANTLR**
- [x] P4: Policy.g4 generates the parser with no errors or warnings.
- [x] P4: the Maven build regenerates it; tool and runtime versions match.
- [x] P4: the parse tree of the example rule is saved in docs/course/grammar.md.

**Week 14: parse trees, syntax trees and errors**
- [x] P4: a visitor builds the syntax tree and a listener collects alert channels.
- [x] P4: no ANTLR type leaves the policy package.
- [x] P4: errors report line and column, the application keeps running and the old policy stays active.

**Week 15: concurrency**
- [x] P5: docs/course/concurrency.md points to message passing and shared memory in the code.
- [x] P5: a test shows a race in a naive version and its fix.
- [x] P5: stress tests repeat many times, with a note on why races are hard to reproduce.
- [x] P5: every shared class has a written thread safety argument and the lock order.

**Week 16: little languages and team version control**
- [x] P4: docs/course/little-language.md explains why the policy language exists, its syntax and meaning.
- [x] P5: the engine executes syntax tree actions against the live stream (code as data).
- [ ] Every phase: each member commits under their own account and reviews others. **Reason:** all three members have commits on main and Ali and Musa have reviewed the others' work, but only from the last week on, not in every phase.
- [x] P9: docs/course/git-history.md shows git log --graph, git blame and the merged pull requests.

**Week 17: revision and presentation**
- [x] P9: docs/course/concept-mapping.md gives the reasoning behind every concept.
- [ ] P9: slides, live agent demo and backup video are ready. **Reason:** the slides and the demo script are in docs/demo/, the offline demo was run once, and the live agent opened a real fix pull request on the demo repository on 17 December. A captioned backup video is recorded. The rehearsals need the team.
- [ ] P9: each member can answer viva questions on every week. **Reason:** the question bank is in docs/demo/viva-questions.md; practice (T9.6) has not happened yet.
- [x] P9: every unticked item has a written reason.
