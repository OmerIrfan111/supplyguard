# SRS version 1.1: change list

This list records every change from *SupplyGuard SRS version 1.0* (27 November 2026,
`docs/SRS.pdf`) to version 1.1, which describes the system as built (`docs/SRS-1.1.pdf`,
editable as `docs/SRS-1.1.docx`). Each row says what changed and why. `docs/SRS.docx` holds the text
of version 1.0 unchanged. It was rebuilt from the PDF because no editable original was found, so its
layout differs a little.

**Team (title page):** Omer Irfan, Musa Nadeem, Ali Abdullah. Software Construction, NUST SEECS.

## Platform and channels

| # | Section | Version 1.0 | Version 1.1 | Reason |
| --- | --- | --- | --- | --- |
| C1 | Overview, constraints | Python service | Java 21 (LTS) service, built with Maven | The course brief requires Javadoc contracts, ADTs with `checkRep` and Java concurrency tools |
| C2 | FR-18, interfaces | Alerts by Telegram, among others | Alerts by GitHub issues (primary) and Slack incoming webhook | Telegram is blocked in Pakistan |
| C3 | Interfaces | Web framework for webhooks | JDK built-in `HttpServer` | One endpoint does not justify a dependency |
| C4 | FR-8 | Static reachability with a parser library | A token-level lexer per language (`SourceLexer`) | tree-sitter's Java bindings need native code; a lexer is enough for imports and calls and is fully testable |
| C5 | FR-2 | Poll NVD and GitHub advisories | Poll GitHub advisories only | NVD source not built in this release (see Deferred) |
| C6 | Overview | Real events only | Adds a seeded telemetry simulator that feeds the same pipeline | The brief requires live simulated data streams; the demo must work offline |
| C7 | New FR-23, UC-6; FR-1 | Repositories only in the configuration file; new commits only by webhook | Users connect, scan and disconnect repositories from the dashboard; every watched repository is checked for new commits every 2 minutes, so the webhook and relay are optional; `config.yaml` may list none | Without it the dashboard only reported; setting up a token, a webhook secret and a relay for each repository was too hard for the people it is for |
| C8 | New FR-24 | Only dependencies were checked | Each watched repository's own code is checked with Semgrep's community rules in a locked-down Docker container, on connect, on each new commit and on Scan now; findings show on the project card with a link to the line | A project with up-to-date libraries could still have SQL injection or `eval` in its own code, and the dashboard called it "Safe" |
| C9 | 3.3.1 User interfaces | No graphical interface is required | A web dashboard, reachable only from the computer that runs the service | Shows the live state and is where repositories are connected (C7) |

## Gaps in 1.0 and the decisions taken

| # | Requirement | Gap in 1.0 | Decision in 1.1 |
| --- | --- | --- | --- |
| D1 | FR-9 | No severity formula | Score bands LOW < 4.0 ≤ MEDIUM < 7.0 ≤ HIGH < 9.0 ≤ CRITICAL, adjusted by reachability (`SeverityCalculator`) |
| D2 | FR-13 | Text says CRITICAL gets a PR; the example rule says `severity >= HIGH` | The policy file decides; the default policy opens a PR for HIGH and above when reachable |
| D3 | FR-8, DSL | `reachable` is boolean but FR-8 has three results | `reachable` accepts `true`, `false`, `unknown` |
| D4 | DSL | No action when no rule matches | Default is `log` |
| D5 | DSL-3 | Rule order not defined precisely | First matching rule wins unless it says `CONTINUE` |
| D6 | FR-12 | How far the LLM may act | The model only proposes; it can never add actions or lower risk; it alone can never mark a finding not reachable; blocked proposals are audited |
| D7 | FR-14 | Running tests executes repository code | Tests run in a Docker sandbox: no network for the test step, no secrets, no capabilities, time and resource limits |
| D8 | FR-1 | The agent's own PRs raise new webhook events | Branches under `supplyguard/` are ignored; pull request events are ignored (no code from forks) |
| D9 | UC-2 | A new advisory needs each repository's dependencies | Each repository is re-analysed when the feed has news; a catch-up scan runs at start-up |
| D10 | FR-15 | "Alternative version" not bounded | At most two candidate versions; on failure the branch is deleted, a ticket opened and an alert sent |
| D11 | FR-19 | Report time and duplicates | One report per local date at a configured time, claimed in the database before sending; missed dates caught up (at most 7) |
| D12 | FR-18 | Duplicate alerts | Alerts are stored in an outbox keyed by finding and channel; delivered and retried with backoff |
| D13 | NFR-3 | How "never merge" is enforced | The GitHub client has no merge or default-branch push operation |
| D14 | Appendix A | Traceability incomplete | Full table in `docs/traceability.md` |
| D15 | UC-5, DSL-4 | When a changed policy file is read | At start-up. A file with errors stops the service from starting, with the errors listed |
| D16 | FR-5 | Transitive dependencies promised for every project | Only for npm projects with a `package-lock.json` (see Deferred) |
| D17 | FR-19 | "Open items" not defined | The report lists findings, actions and pull requests opened; it has no section for open items |
| D18 | FR-16, FR-18 | Tickets only for medium and alerts only for critical findings | The policy file decides, as for FR-13; the requirements state what the default policy does |

## Deferred from 1.1 (stated limits)

| Item | Status |
| --- | --- |
| NVD feed (FR-2) | Not built; GitHub advisories carry CVSS scores |
| Transitive Python dependencies | `requirements.txt` gives direct pins and `-r` includes only; pip resolution is not run. npm uses `package-lock.json` for the full tree |
| Ecosystems | Python and JavaScript (npm) only |
| Manifests | Repository root only |
| Transitive npm fixes | Become tickets, not pull requests |

## Requirement numbers

Version 1.0 already uses FR-21 (repositories in parallel) and FR-22 (protecting shared state). The new
requirements are therefore FR-23 (C7) and FR-24 (C8). Both belong in the functional requirements and
in Appendix A.

## Requirements unchanged

FR-3, FR-4, FR-6, FR-7, FR-10, FR-11, FR-17, FR-20 to FR-22, DSL-1, DSL-2 and NFR-1, NFR-2,
NFR-4 to NFR-9 keep their 1.0 wording; the design above refines how they are met.
