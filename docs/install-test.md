# Install test from the README (T9.1)

Done by Ali on 17 December 2026. This page records what happened when the README's **Install**
and **Try it offline** sections were followed, and what was unclear. An AI assistant (Claude) ran
the commands in Ali's terminal and wrote the notes; Ali did not type them.

## What this test is, and is not

- **Machine:** Ali's MacBook Air (macOS, Apple silicon). Temurin 21.0.13 was installed for the test
  because the machine only had Java 27. Docker and Node.js were already installed.
- **Not a clean machine.** Builds of this project had already been run on this computer, so the
  Maven download cache was warm. The 31 s build time below is therefore much shorter than a first
  build would be. T9.1 (a teammate on a clean machine, without help) is **not** met by this test;
  it answers "do the README commands work", not "can a newcomer do it alone".
- The clone was made fresh from `https://github.com/OmerIrfan111/supplyguard.git` (`main`).

## Results

| Step (as in the README) | Result |
| --- | --- |
| `git clone` | Worked, 7 s. |
| `./mvnw verify` | `BUILD SUCCESS`, 453 tests, 0 failures, 31 s (warm cache). Built `target/supplyguard.jar` (17.8 MB). |
| `java -ea -jar target/supplyguard.jar doctor` | Exit 0. Java 21, git, Docker, the Docker daemon and Node.js all `OK`; the rest are `WARN` (see below). |
| `simulate --seed 42 --events 400 --rate 15 --dashboard 8080` | Worked. The dashboard answered HTTP 200 after about 3 s. `/api/summary`, read partway through the run, showed 148 events done and 388 decisions. The run printed its summary and kept the dashboard open. |
| `audit list --db data/simulator.db` | Worked (newest decision first). |
| `audit show 1 --db data/simulator.db` | Worked (input, rule line, policy hash, outcome). |
| `report now --db data/simulator.db --zone UTC` | Worked: wrote `reports/2026-12-16.md`. |
| `dashboard --db data/simulator.db --port 8080` | Worked (HTTP 200 on `/` and `/api/summary`), after the simulator was stopped. |
| `run --check` (no `config.yaml`, no token) | Exit 2 with a clear message about the token. |

The same clone also built with Java 27 (`BUILD SUCCESS`, 453 tests), so Java 21 is not the only
version that works.

## Unclear or wrong in the README

1. **"(no network needed)"** after `./mvnw verify`. The tests need no network, but the first build
   downloads Maven and every dependency from Maven Central. An offline attempt on this machine,
   before the cache was filled, failed with "Cannot access central ... in offline mode".
2. **`simulate` does not return.** After the run it prints "The run is over; the dashboard stays
   open. Press Ctrl+C to stop." The README then says "Then:" and lists `audit` and `report`
   commands, without saying that the simulator must be stopped first (a database file may be used
   by one process at a time) and that a second terminal or Ctrl+C is needed. The `dashboard`
   command in the same list uses port 8080 too, the port the simulator is still holding.
3. **`doctor` warns about things that are optional.** It prints `WARN config: Copy
   config.example.yaml to config.yaml`, although the README says `config.yaml` is optional. It
   also warns about `SUPPLYGUARD_NVD_API_KEY`, although `docs/srs-1.1-changes.md` (row C5) says the NVD feed is not built, and
   about the webhook secret, Gemini key and Slack address, which the README says are optional. On
   a fresh install every line but five is a warning, which looks like a failed install.
4. **`run --check` needs a token.** The README comment says "settings only", and a reader may expect
   it to pass on a fresh install. Without `SUPPLYGUARD_GITHUB_TOKEN` it exits with status 2. The
   message is clear, but the README does not say it is expected.
5. **Java version.** The README says "Needs JDK 21 (Temurin)", and the Windows starter looks for
   Java 21 or newer (see `scripts/start.ps1`). Java 27 built the project and passed all tests, so the
   README should say whether "21 or newer" is meant.
6. **`reports/` and `data/` are created in the current folder.** After `report now`, a `reports/`
   folder appeared next to `data/`. This is fine, but the README does not say where files go (see
   the review of #23: starting from another folder gives another database).

## Not tested

- Anything that needs a GitHub token: connecting a project, the 2-minute commit check, fix pull
  requests, issues and alerts (T7.10, T8.9).
- The Docker sandbox and Semgrep (the first code check downloads about 500 MB).
- `start.cmd` and `scripts/start.ps1` (Windows only).
- A webhook through a relay.
- The first-build time on a machine without a Maven cache.
