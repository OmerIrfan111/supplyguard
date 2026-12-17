# SupplyGuard

An agent that watches your repositories for vulnerable dependencies, decides what to do with a
policy you write, and opens a **tested** fix pull request. It never merges and never pushes to a
default branch: a human always reviews.

Software Construction semester project, NUST SEECS.
Team: Omer Irfan (@OmerIrfan111), Musa Nadeem (@MusaNadeem), Ali Abdullah (@nowayitsme-eng).

![Dashboard during a simulated run](docs/images/dashboard.png)

## What it does

1. A push arrives by webhook, or the advisory feed reports something new.
2. SupplyGuard reads `requirements.txt`, `package.json` or `package-lock.json` and the source.
3. It matches versions against advisories, checks whether the vulnerable code is actually used
   (static analysis first, a language model only when unsure), and scores severity.
4. Your policy decides: open a fix pull request, open a ticket, alert, or log.
5. A fix is tested in a locked-down Docker container before the pull request is opened.
6. Alerts go to GitHub issues and Slack. Every decision is audited with the rule that caused it.
7. It also checks the project's own code with [Semgrep](https://semgrep.dev) (free, open source)
   for risky patterns such as SQL built from strings, `eval`, shell commands from user input or
   secrets in the code. The code is read in a locked-down Docker container and never run; each
   finding links to its line on GitHub.

## Install

Needs **JDK 21 or newer** (Temurin 21 is what CI uses) and Git. Docker is needed only for real fix pull requests (tests run
in a container). No paid service is required.

```
git clone https://github.com/OmerIrfan111/supplyguard.git
cd supplyguard
./mvnw verify          # Linux and macOS
.\mvnw.cmd verify      # Windows
```

This builds `target/supplyguard.jar` and runs all tests. The first build needs the internet to download
Maven and the libraries; the tests themselves use no network. Check the machine:

```
java -ea -jar target/supplyguard.jar doctor
```

`WARN` lines for `config.yaml`, the NVD key, the webhook secret, Gemini and Slack are normal: those
are optional.

## Try it offline (no keys, no network)

```
java -ea -jar target/supplyguard.jar simulate --seed 42 --events 400 --rate 15 --dashboard 8080
```

Open http://127.0.0.1:8080/ to watch the live state of the run: the queue, findings, the active policy with the
lines that fired, actions, alerts and reports, and the audit trail. It works offline (the font
is bundled). Seeded
events go through the real queue, worker threads and policy; actions are printed instead of
performed. When the run is over, press Ctrl+C: only one process may use a database file at a time.
Then:

```
java -ea -jar target/supplyguard.jar audit list --db data/simulator.db
java -ea -jar target/supplyguard.jar audit show 1 --db data/simulator.db
java -ea -jar target/supplyguard.jar report now --db data/simulator.db --zone UTC
java -ea -jar target/supplyguard.jar dashboard --db data/simulator.db --port 8080
```

Databases go to `data/` and daily reports to `reports/`, both in the folder you run from.

## Run it for real

**Quickest way on Windows:** double-click `start.cmd`. It finds Java 21, builds the jar the first
time, asks for your GitHub token (kept in memory only, never saved), starts SupplyGuard and opens
http://127.0.0.1:8080. Keep its window open; closing it stops SupplyGuard. The steps below do
the same by hand.

1. Create a fine-grained GitHub token that may read your projects and write their contents,
   pull requests and issues, and set it in your shell as `SUPPLYGUARD_GITHUB_TOKEN` (the service
   does not read `.env` files). Set `SUPPLYGUARD_SLACK_WEBHOOK_URL` if Slack is a channel, and a
   Gemini key if the provider is `gemini` (see `.env.example`).
2. Optional: copy `config.example.yaml` to `config.yaml` to set an alert repository, Slack, the
   report time or an AI model. Without it, built-in defaults are used (no AI model, no alerts
   until an alert repository is set), and `run` works from any folder.
3. Start Docker Desktop (fixes are tested in Docker and code is checked in Docker) and turn on
   branch protection for each project's default branch. The first code check downloads the
   Semgrep 1.188.0 image (about 500 MB, pinned by digest) and its community rules.
4. Start the service with the dashboard, open http://127.0.0.1:8080, and type a project as
   `owner/name` (or paste its GitHub link) under "Connect a project". SupplyGuard checks that the
   token can read it and that it has a `requirements.txt` or `package.json`, then scans it at
   once. Each project card shows "Safe" or its problems, with a "Review fix" link for every pull
   request it opens. Click a problem to read what it is, how serious it is and how to fix it,
   in plain words. The History page lists every check, even one that found nothing.
5. New commits are found by checking every watched project every 2 minutes. For instant
   reaction instead, set `SUPPLYGUARD_WEBHOOK_SECRET` and add a `push` webhook with that secret
   in each project's settings, pointing to a relay (for example smee.io) that forwards to
   `http://127.0.0.1:8081/webhook`.

```
java -ea -jar target/supplyguard.jar run --check            # settings only; needs the token
java -ea -jar target/supplyguard.jar run --dashboard 8080
```

## Commands

| Command | What it does |
| --- | --- |
| `run [--config F] [--check] [--db F] [--webhook-port N] [--dashboard N]` | Start the service, or only check settings |
| `simulate [--seed N] [--events N] [--workers N] [--rate N] [--db F] [--dashboard N]` | Offline run on simulated events |
| `dashboard [--db F] [--port N]` | Read-only web view of a database |
| `policy validate FILE` | Check a policy and list every error with line and column |
| `audit list [--repo R] [--limit N] [--db F]` | Latest decisions |
| `audit show ID [--db F]` | One decision in full: input, rule lines, policy hash, proposal, outcome |
| `report now [--date D] [--zone Z] [--out DIR] [--db F]` | Write a daily report file now |
| `doctor [--config F]` | Check Java, Git, Docker, Node.js, settings and secrets |

Output from stored data is redacted: values of `SUPPLYGUARD_*` variables are never printed.

## Policy guide

A policy is a list of rules, checked top to bottom for each finding. The **first matching rule
wins**, unless it ends with `CONTINUE`, in which case later rules are checked too. If nothing
matches, the action is `log`. Lines starting with `#` are comments.

```
IF severity >= HIGH AND reachable == true THEN pr, alert(github), alert(slack)
IF severity == CRITICAL AND reachable == unknown THEN pr, alert(github), alert(slack)
IF severity == MEDIUM AND reachable != false THEN ticket
IF severity >= LOW THEN log
```

| Part | Values |
| --- | --- |
| Fields | `severity`, `reachable`, `cvss`, `package`, `ecosystem`, `direct`, `fix_available` |
| Severity | `LOW` < `MEDIUM` < `HIGH` < `CRITICAL` |
| Reachable | `true`, `false`, `unknown` |
| Other values | numbers (`cvss >= 9.0`), quoted strings (`package == "lodash"`), `true` / `false` |
| Comparisons | `==` `!=` `>=` `<=` `>` `<` |
| Logic | `NOT`, `AND`, `OR`, parentheses; `NOT` binds tightest, then `AND`, then `OR` |
| Actions | `pr` (tested fix pull request), `ticket` (issue), `alert(github)`, `alert(slack)`, `log` |

Validate before use: `policy validate my.policy`. An invalid policy is refused with every error,
and a running service keeps the previous policy. Every audit row records the policy's SHA-256
hash and the line numbers of the rules that fired. More in
[docs/course/little-language.md](docs/course/little-language.md).

The language model can never add an action or lower a risk: it may only help decide whether
vulnerable code is reachable, and any action it proposes outside the policy is blocked and
audited.

## Known limitations

- Python (`requirements.txt`) and JavaScript (npm) only; manifests at the repository root only.
- Python transitive dependencies are not resolved (direct pins and `-r` includes only); npm
  uses the lockfile's full tree. Transitive npm fixes become tickets.
- Advisories come from GitHub's advisory database; the NVD feed is not built.
- Reachability is best-effort static analysis; dynamic imports or reflection can hide a use.
- Code checks find known risky patterns with Semgrep's community rules; they are not a full
  security review, and some findings may be harmless in context. They need Docker running and
  internet access to download the rules.
- Docker isolates tests but is not a perfect security boundary; the install step needs network.
- One process per database file.
- Not yet validated live: a push that itself leads to a fix pull request (T7.10), real GitHub and
  Slack alerts (T8.9), an overnight run (T8.10), Gemini or Ollama answers. The running agent did open
  a real, tested fix: [supplyguard-demo #11](https://github.com/OmerIrfan111/supplyguard-demo/pull/11).

## Documentation

| Document | Contents |
| --- | --- |
| [docs/course/concept-mapping.md](docs/course/concept-mapping.md) | Every course concept: where it is and why |
| [docs/traceability.md](docs/traceability.md) | Every requirement and its evidence, with gaps |
| [docs/FINAL-CHECKLIST.md](docs/FINAL-CHECKLIST.md) | Everything due for submission, with status and owner |
| [docs/course/peer-reviews.md](docs/course/peer-reviews.md) | Written peer reviews of the merged pull requests, and what is still open |
| [docs/uml/](docs/uml/) | Use case, component, class, sequence, activity and state diagrams |
| [docs/security-review.md](docs/security-review.md) | Threats, controls and scan results |
| [docs/srs-1.1-changes.md](docs/srs-1.1-changes.md) | Changes from SRS 1.0 |
| [docs/demo/](docs/demo/) | Demo script, slide outline, viva questions |
| [docs/course/](docs/course/) | Course notes: ADTs, recursion, grammar, concurrency, bugs, Git and more |

Javadoc: `./mvnw javadoc:javadoc`, then open `target/reports/apidocs/index.html`.
