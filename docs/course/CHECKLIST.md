# Course checklist

Tick an item only when its evidence exists in the repository. P means build phase.


**Week 1: design, modelling and UML**
- [x] P0: docs/course/design.md explains why the design was modelled first, the chosen architecture and one rejected alternative. (Draft; team to review.)
- [x] P0: use case and component diagrams in docs/uml/ (Mermaid or PlantUML, both free).
- [x] P1: class diagrams for core entities, the agent structure and the command hierarchy.
- [ ] P9: sequence diagram of UC-1, activity diagram of the fix flow and state diagram of an event, matching the code.

**Week 2: static checking, validation and test design**
- [ ] P0: compiler warnings and SpotBugs fail the build; note one real error they caught.
- [ ] P1 to P8: failing tests are committed before the code that passes them.
- [ ] P1 to P8: each test class lists equivalence partitions and boundary values.
- [ ] P2 onward: black-box and white-box tests are tagged separately; white-box tests use the JaCoCo branch report.
- [ ] P9: docs/course/validation.md separates verification from validation against the use cases.

**Week 3: unit testing, code review and version control**
- [ ] P1 onward: unit tests run without network access.
- [x] P0: docs/course/review-checklist.md covers naming, duplication, magic numbers, failing fast, contracts and tests.
- [ ] Every phase: feature/\* or bugfix/\* branch, merged by pull request with a teammate's written review.
- [ ] Every phase: atomic commits with clear messages and a phase tag.
- [ ] P9: docs/course/version-control.md compares SVN with Git.

**Week 4: specifications**
- [ ] P1 onward: every public method has @param, @return, @throws, @requires and @ensures.
- [x] P1: docs/course/specifications.md compares declarative and operational specs.
- [x] P1: the note also compares stronger and weaker, and deterministic and underdetermined specs.

**Week 5: avoiding debugging, assertions and localizing bugs**
- [ ] P1 onward: assertions check invariants and postconditions; bad external input raises exceptions.
- [x] P0: tests and the service run with assertions enabled; assertions have no side effects. (Surefire enableAssertions; start with java -ea.)
- [ ] P5 onward: logs carry event and finding IDs.
- [ ] P8: docs/course/debugging.md explains how types, immutability, fail-fast checks and tests prevent or localize bugs.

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
- [ ] P2 onward: docs/course/bugs.md records symptom, reproduction, location, cause and fix. (Started: BUG-1 only.)
- [ ] P2 onward: a failing test is committed before each fix, on a bugfix/\* branch.
- [ ] By P8: at least two non-trivial real bugs are localized with runtime assertions.

**Week 10: abstraction and abstract data types**
- [x] P2 and P3: each ADT lists its creators, producers, observers and mutators.
- [x] P3: docs/course/adts.md explains what abstraction means and why each ADT hides its representation.
- [x] P2 and P3: clients use only the ADT operations.

**Week 11: abstraction function and invariants**
- [x] P2 and P3: each ADT documents AF, RI and safety from rep exposure.
- [x] P2 and P3: private checkRep() is asserted at the start and end of every public method.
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
- [ ] P5: docs/course/concurrency.md points to message passing and shared memory in the code.
- [ ] P5: a test shows a race in a naive version and its fix.
- [ ] P5: stress tests repeat many times, with a note on why races are hard to reproduce.
- [ ] P5: every shared class has a written thread safety argument and the lock order.

**Week 16: little languages and team version control**
- [x] P4: docs/course/little-language.md explains why the policy language exists, its syntax and meaning.
- [ ] P5: the engine executes syntax tree actions against the live stream (code as data).
- [ ] Every phase: each member commits under their own account and reviews others.
- [ ] P9: docs/course/git-history.md shows git log --graph, git blame and the merged pull requests.

**Week 17: revision and presentation**
- [ ] P9: docs/course/concept-mapping.md gives the reasoning behind every concept.
- [ ] P9: slides, live agent demo and backup video are ready.
- [ ] P9: each member can answer viva questions on every week.
- [ ] P9: every unticked item has a written reason.
