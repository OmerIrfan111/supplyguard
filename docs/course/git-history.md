# Git history

This page shows how the repository was built: one feature branch per phase, tests committed
before code, and one pull request per branch. The output below was captured on
11 December 2026 from https://github.com/OmerIrfan111/supplyguard. The pull request table was
extended to #28 on 15 December 2026; the graph below still ends at #13.

## Branches and pull requests

| PR | Branch | Into | Merge commit | Tag |
| --- | --- | --- | --- | --- |
| #1 | feature/phase-0-setup | main | 087895b | phase-0 |
| #2 | feature/phase-1-model | feature/phase-0-setup | 8fb6275 | phase-1 |
| #3 | feature/phase-2-analysis | feature/phase-1-model | 8a90868 | phase-2 |
| #4 | feature/phase-3-adts | feature/phase-2-analysis | 6b16496 | phase-3 |
| #5 | feature/phase-4-policy | feature/phase-3-adts | 716b441 | phase-4 |
| #6 | feature/phase-5-engine | main | d95adee | phase-5 |
| #7 | chore/security-scanning | main | 4fe18b9 | |
| #8 | feature/dashboard | main | edb5458 | |
| #9 | feature/phase-6-analysis | main | 90e8ff7 | phase-6 |
| #12 | feature/phase-7-github | main | 920cb7e | phase-7 |
| #13 | feature/phase-8-integration | main | 33b019b | phase-8 |
| #14 | feature/phase-9-docs | main | 029d1e8 | |
| #15 | feature/neo-brutalist-dashboard | main | c4c4be1 | |
| #16 | feature/sleepy-mascot | main | a729ee7 | |
| #17 | bugfix/claim-scan-holds-db-lock | main | 1b11baa | |
| #18 | feature/plain-language | main | 6dbc8f8 | |
| #19 | bugfix/bug5-checkrep-scan | main | 3022a53 | |
| #20 | feature/slides-and-topic-checklist | main | a458828 | |
| #21 | feature/dashboard-polish | main | f483d28 | |
| #22 | feature/connect-repos | main | bf5cef7 | |
| #23 | bugfix/run-without-setup | main | 7bb59aa | |
| #24 | feature/easy-start | main | e454809 | |
| #25 | feature/code-scan | main | b096f4b | |
| #26 | bugfix/pin-semgrep | main | a9ecaa8 | |
| #27 | bugfix/problems-show-code | main | 76d8e0b | |
| #28 | feature/history-and-details | main | fa63c97 | |

PRs #2 to #5 were **stacked**: each phase branch started from the previous one so work could go
on while the earlier PR waited. They reached `main` together through #6. From phase 6 on, each
branch starts from `main` and targets `main`. PR #10 (a Dependabot bump to Java 24) was closed
because the project targets Java 21; #11 is an open Dependabot minor update.

## `git log --graph` (main, latest first)

```text
*   33b019b Merge pull request #13 from OmerIrfan111/feature/phase-8-integration
|\
| * 1e6b012 Wire the service: outbox alerts, daily reports, audit CLI and run command
| * 8622740 Add phase 8 tests: notifiers, outbox, daily report, audit CLI, end to end
|/
*   920cb7e Merge pull request #12 from OmerIrfan111/feature/phase-7-github
|\
| * 2ff7542 Phase 7: webhook intake, GitHub client, tested fix pull requests, Docker sandbox
| * e573d8f Phase 7 tests: webhooks, GitHub client, fix flow, sandbox, tickets
|/
*   4fe18b9 Merge pull request #7 from OmerIrfan111/chore/security-scanning
|\
| * dd38027 ci: add CodeQL security analysis and Dependabot updates
* |   90e8ff7 Merge pull request #9 from OmerIrfan111/feature/phase-6-analysis
|\ \
| * | f6388da Phase 6: static reachability, guarded LLM, policy gate, GitHub advisory feed
| * | b79becf Phase 6 tests: reachability, LLM guard, policy gate, feeds, no-script
* | | edb5458 Merge pull request #8 from OmerIrfan111/feature/dashboard
|\| |
| * | 326ff8d feat: read-only operator dashboard
| * | cec92c9 test: dashboard server and audit queries
```

The pattern repeats in every phase: a **tests** commit, then the **code** commit that makes them
pass, then the merge. That is test-first visible in history.

## `git blame` example

`git blame -L 57,62 src/main/java/io/supplyguard/core/HttpTransport.java`:

```text
f6388da4 (Omer Irfan 2026-12-11 11:54:40 +0500 57)          */
f6388da4 (Omer Irfan 2026-12-11 11:54:40 +0500 58)         @Override
f6388da4 (Omer Irfan 2026-12-11 11:54:40 +0500 59)         public String toString() {
1e6b012e (Omer Irfan 2026-12-11 20:20:00 +0500 60)             String path = "hooks.slack.com".equals(uri.getHost()) ? "/..." : uri.getPath();
1e6b012e (Omer Irfan 2026-12-11 20:20:00 +0500 61)             return method + " " + uri.getScheme() + "://" + uri.getHost() + path;
f6388da4 (Omer Irfan 2026-12-11 11:54:40 +0500 62)         }
```

Blame shows the method came from phase 6 (f6388da4) and the two lines that hide Slack webhook
paths came from the phase 8 fix for BUG-2 (1e6b012e). That is how we localized when the
assumption "paths are never secret" entered the code (see `bugs.md`).

## Authors

`git shortlog -sn --all` on 15 December 2026, before the peer review branch:

```text
    76  Omer Irfan
    26  Muhammad Omer Irfan
     1  dependabot[bot]
```

Both human names are the same person under two Git configurations.

## Honest gaps

- **Peer reviews.** All merged PRs were opened and merged from one account, with no review before
  the merge. Ali has since reviewed #6 to #21 in writing (see `peer-reviews.md`). Musa's reviews
  are still open. Every later PR should be reviewed before it is merged.
- **One committer.** Ali's commits are on `feature/peer-reviews-ali`. Musa has not committed under
  their own account yet.
- **Admin merges.** PRs #6 to #21 were merged with an admin override on the owner's instruction,
  which bypasses the "teammate merges" rule in `review-checklist.md`.
- **Later merges.** GitHub shows no review on PRs #22 to #29, all merged by the owner. Whether each
  of them used the admin override is not recorded here and has to be confirmed with Omer.
