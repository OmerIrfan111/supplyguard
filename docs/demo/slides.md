# Slide outline

Thirty-four slides. The talk itself is slides 1 to 29, about 20 minutes plus the demo; slides 30 to
34 are an appendix for questions. The deck is `docs/demo/SupplyGuard-slides.pptx`, with speaker
notes on every slide. `docs/demo/build-slides.js` regenerates it (Node.js with the `pptxgenjs`
package: `node docs/demo/build-slides.js . "<run 3 summary>"`).

**Introduction**

1. **SupplyGuard.** An agent that finds vulnerable dependencies, decides with a policy you write,
   and opens a tested fix pull request. Team names. Domain: Defense & Security.
2. **The problem.** Most code is third-party; finding, judging and fixing a new advisory is manual.
3. **What happens on a push.** The eight steps from push to audit.
4. **Architecture.** Intake, engine, decide, act; every outside service behind an interface.
5. **Course topics at a glance.** 25 topics from weeks 1 to 17, counted by status: from the start
   (in the code when that part was first written), added later (added afterwards to existing
   code), partly, not yet (team), not implemented (with the reason).

**One slide per course topic (6 to 23).** Each slide has the week, the status, the idea in simple
words, how SupplyGuard uses it, a short excerpt of our real code, and where it lives in the code.

6. Design and UML (week 1)
7. Static checking (week 2)
8. Test design (week 2)
9. Unit testing (week 3)
10. Version control and reviews (weeks 3 and 16)
11. Specifications (week 4)
12. Assertions and failing fast (week 5)
13. Mutability (week 6)
14. Recursion (week 7)
15. Debugging (week 8)
16. Abstract data types (week 10)
17. AF, RI and rep exposure (week 11)
18. Recursive data types (week 12)
19. Regular expressions (week 12)
20. Grammars and ANTLR (week 13)
21. Parse trees and errors (week 14)
22. Concurrency (week 15)
23. A little language (week 16)

**The product and its evidence**

24. **A safe agent.** The model only proposes; the policy decides; no merge operation exists.
25. **Quality evidence.** 472 tests, 90.0% lines and 75.4% branches, CI on Linux and Windows.
26. **What the long runs found.** Run 1 found BUG-4, run 2 found BUG-5, runs 3 and 4 on the fixed build.
27. **The operator view.** Dashboard screenshot; the six pages and the plain-language help.
28. **Changed from the requirements.** Planned, what we did, why (`docs/srs-1.1-changes.md`).
29. **Scope, then the demo.**

**Appendix (30 to 34).** The full checklist table: all 25 topic rows with the classes and tests
that implement each one, and its status.

Backup: the dashboard screenshot `docs/images/dashboard.png` and the backup video.
