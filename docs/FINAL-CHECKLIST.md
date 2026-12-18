# Final submission checklist

Due 20 December 2026. This is the single list of everything the project must show. Each item
gives its status, its evidence and, if it is open, who has to do it.
- Detail per requirement: [traceability.md](traceability.md).
- Detail per course week: [course/CHECKLIST.md](course/CHECKLIST.md).

`[x]` means done and checked in the repository. `[ ]` means open, with a reason.

## 1. Grading rubric

| Weight | Criterion | Status | Evidence |
| --- | --- | --- | --- |
| 10% | Idea submission and brainstorming | [ ] | Submitted: `docs/SRS.pdf` (1.0), `docs/SRS-1.1.pdf`. **Open:** the session date, who attended and the options considered are blank in `docs/course/idea.md`; the team must fill them in |
| 15% | Specifications and immutability | [x] | `ContractTagsTest`, doclint, `ImmutabilityTest`, `AliasingTest`, SpotBugs `EI_EXPOSE_REP` |
| 10% | Testing, assertions and bug localization | [x] | Partitions listed in all 74 test classes, `-ea` everywhere, `docs/course/bugs.md`; see 2.6 |
| 15% | ADT design and invariants | [x] | `adt/` with AF, RI and `assert checkRep()`; `docs/course/adts.md` |
| 10% | Grammar, ANTLR and AST | [x] | `Policy.g4`, `AstBuilder` visitor, `ChannelCollector` listener, `PolicyLanguageTest` |
| 10% | Concurrency, Git and teamwork | [x] partly | `EngineConcurrencyTest`, `ClaimRaceTest`; see 2.10 for reviews |
| 10% | Documentation and concept mapping | [x] | `docs/course/concept-mapping.md`, README, this file |
| 10% | Demonstration and viva | [ ] | Prepared in `docs/demo/`; the team must rehearse (section 5) |

## 2. Brief milestone items

### Phase 1: foundations
- [x] 2.1 Class diagrams of the core entities, the agent structure and the command hierarchy (`docs/uml/`).
- [x] 2.2 Javadoc with `@param`, `@return`, `@throws`, `@requires` and `@ensures` on every public method. `ContractTagsTest` fails the build otherwise.
- [x] 2.3 Immutable DTOs (`Event`, `Finding`, `AuditRecord`, `DailyReport` and others) with defensive copies in and out.
- [x] 2.4 Tests first, with equivalence partitions and boundary values listed in every test class. Test commits come before code commits in each phase (`docs/course/git-history.md`).
- [x] 2.5 Recursive search (`DependencyGraph.findPath`, nested requirement files, policy tree evaluation) with base cases and a termination proof (`docs/course/recursion.md`).
- [x] 2.6 Bug fix sprint. Eighteen real bugs are logged (BUG-1 to BUG-18), each with reproduction, location, cause and fix. BUG-6 and BUG-8 were also reproduced and localized with runtime assertions, on the old code. **Limit:** that was done after they had been found by reading and fixed; no assertion found a bug first (`docs/course/bugs.md`, last section).

### Phase 2: ADTs and parsing
- [x] 2.7 ADTs (`RepoGrid`, `RepoState`, `DependencyGraph`, `EventQueue`, `VersionRange`) document their AF and RI, and call `assert checkRep()` at the start and end of every public method. `CheckRepTest` fails the build if a method in `adt/` does not.
- [x] 2.8 Rep exposure audit with white-box tests (`RepoStateTest.t33`, `RepoGridTest.t33`, `AliasingTest`).
- [x] 2.9 The `Policy.g4` grammar builds an AST through a visitor. A syntax error reports its line and column, and the old policy stays active (`demo/broken-syntax.policy`).

### Phase 3: concurrency and version control
- [x] 2.10 Workers read the simulated stream and evaluate rules at the same time (`simulate --workers 4`).
- [x] 2.11 Thread safety: locks, atomics, and leases claimed inside `BEGIN IMMEDIATE` transactions; a naive race and its fix (`ClaimRaceTest`); a lock order for every shared class.
- [x] 2.12 The DSL engine executes AST actions against the live stream (code as data).
- [x] 2.13 `feature/*` and `bugfix/*` branches, atomic commits and phase tags `phase-0` to `phase-8`.
- [x] 2.14 Merged pull requests with documented peer reviews. Ali and Musa each reviewed #6 to #9 and #12 to #28 in writing on GitHub, after the merge, with drafts written by an AI assistant (Ali's are logged in `docs/course/peer-reviews.md`). Both have commits on `main`. **Limit:** of the later pull requests only #30, #31 and #36 were approved before the merge; see "Honest gaps" in `docs/course/git-history.md`.

## 3. Dashboard (operator view)

- [x] 3.1 Neo-brutalist design to match the team's reference: pink page, split white and pink frame, a huge wide black wordmark (bundled Archivo), a purple stat box, a yellow button, stack cards, 3px ink borders, hard shadows and an original mascot drawn for the project.
- [x] 3.2 Everything in one view: the overview hero holds the event queue, decisions, findings, repositories, actions carried out, policy hash, failed, blocked and repeats.
- [x] 3.2a Separate pages for Overview, Findings, Policy, Actions & alerts and Audit (`#/…` routes). The nav marks the current page.
- [x] 3.2b Original mascot and logo (a pink guard in a cap) in the nav, the hero and the favicon.
- [x] 3.3 Panels:
  - findings per repository (severity, CVSS, reachability, action);
  - the active policy with hit counts per line;
  - actions by outcome;
  - alerts and reports;
  - the full audit trail with a repository filter and repeats.
- [x] 3.3a Plain language for anyone: everyday words on screen, a "What does this mean?" box on every panel, tooltips on the counts, and a Help page with the steps, severity levels, actions and a glossary.
- [x] 3.4 Works offline: no CDN, and the font is bundled under the SIL OFL (`/fonts/OFL.txt`).
- [x] 3.5 Read only: GET only, loopback address only, CSP `default-src 'self'`, and all data inserted as text (`DashboardServerTest`).
- [x] 3.6 Live: polls every 2 s, can pause, and shows "stale" when the agent stops answering.
- [x] 3.7 Accessible:
  - a skip link and visible focus;
  - severity and reachability shown by words and shapes, not color alone;
  - `aria-pressed` filters;
  - reduced motion respected.
- [x] 3.8 Responsive at 1440, 1180, 820 and 520 px, checked in screenshots.
- [x] 3.9 New endpoints are tested: `/api/policy`, the outbox and report counts in `/api/summary`, and font serving.
- [x] 3.10 `docs/DESIGN.md` and `docs/PRODUCT.md` describe the new look, and the README screenshot is updated.

## 4. Quality gates (every push)

- [x] 4.1 `.\mvnw.cmd verify` passes: compile with `-Xlint:all` and warnings as errors, Spotless, SpotBugs, doclint and JaCoCo.
- [x] 4.2 CI passes on Ubuntu and Windows, with CodeQL and a secret scan.
- [x] 4.3 Tests never call real GitHub, NVD, an LLM or Slack.
- [x] 4.4 Gitleaks finds no leaks in the working tree or in the full history.
- [x] 4.5 No paid services, and no Telegram.

## 5. Team tasks before 20 December

These need people, so they cannot be done in the repository alone.

| Task | Who | Notes |
| --- | --- | --- |
| Read the AI-written reviews posted under your name | Ali, Musa | You may be asked about them in the viva. Ali: also update the note on how AI was used in `docs/course/peer-reviews.md` |
| Install from the README on a clean machine (T9.1) | A teammate | Note anything unclear in the README. Ali ran the README commands on a Mac that was not clean (see `docs/install-test.md`, six unclear points); a teammate on a clean machine is still needed |
| Read SRS version 1.1 before submitting it | Team | `docs/SRS-1.1.pdf` is written; changes listed in `docs/srs-1.1-changes.md` |
| Read through the slides | Team | `docs/demo/SupplyGuard-slides.pptx`, with speaker notes; 29 slides and an appendix, about 20 minutes plus the demo. Cut slides if the slot is shorter |
| Watch the backup demo video | Team | A captioned screen recording of the real program, without a voice. It is too large for the repository; Omer has the file. Record your own voice over it if the instructor wants one |
| Rehearse the demo twice from reset (T9.5) | Team | `scripts/reset-demo.ps1` |
| Viva practice (T9.6) | Team | `docs/demo/viva-questions.md` |
| Optional live check: a real Slack or GitHub alert (T8.9) | Owner | Needs an alert repository in `config.yaml` or a Slack address in an environment variable. A real fix pull request was already opened on 17 December: [supplyguard-demo #11](https://github.com/OmerIrfan111/supplyguard-demo/pull/11) |

## 6. Long-running check

- [ ] 6.1 NFR-5, continuous operation (T8.10). `scripts/soak.ps1` runs the simulator for about 85 minutes and records memory every minute in `data/soak/memory.csv`. The third run (both fixes) ran 105 minutes with no errors, finished all 66 532 events at a level pace and kept memory flat (median 255 MB). **Partial:** this is not the overnight run the plan asked for. A fourth run on 17 December did about 153 minutes and 98 338 events with no errors and flat memory, until the laptop restarted on its own. See `docs/course/validation.md`.
