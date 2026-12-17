# Demo script

About 12 minutes. Part 2 uses the real app with real public GitHub projects. Parts 3 to 5 run
offline and always work. If the network fails during Part 2, skip to Part 3 and show the backup
video afterwards.

## Before the session (10 minutes before)

1. Start **Docker Desktop** and wait until its whale icon stops moving.
2. Double-click the **SupplyGuard** icon on the desktop (or `start.cmd` in the repository
   folder). It opens http://127.0.0.1:8080. Keep its black window open; closing it stops
   SupplyGuard.
3. **Connect the example projects now, not on stage.** A first check takes a minute or more.
   Under "Connect a project", add:
   - `anxolerd/dvpwa`: its libraries are up to date, but its own code has an SQL injection.
   - `OmerIrfan111/supplyguard-demo`: our own demo project with old libraries and unsafe code. It
     already has a fix pull request (#11) that SupplyGuard opened. Do not merge or close it before
     the demo: SupplyGuard does not open the same fix twice.

   Do not connect a project of someone else with vulnerable libraries: the rules would try to open
   issues and pull requests there.

   Wait until both cards show their results (no "Checking" badge).
4. Reset the offline demo database and open two terminals in the repository folder with a large
   font:

   ```
   powershell -ExecutionPolicy Bypass -File scripts\reset-demo.ps1
   ```

5. Do not show the GitHub token, the token settings page or `config.yaml` with secrets on the
   projector.

## 1. The problem (1 minute, slides)

Teams use hundreds of libraries, and their own code has mistakes too. When a hole is announced,
someone has to find it, judge it, fix it and test the fix, for every project. SupplyGuard does
that loop and leaves the final decision to a person.

## 2. A real project (4 minutes, browser)

On the **Projects** page:

- **`OmerIrfan111/supplyguard-demo`**: library problems, worst first, each with the first safe version.
  Click **Review fix** next to certifi. GitHub opens pull request #11: why, the one-line change, the
  rule that chose it and the result of the project's tests in Docker. Say: *"The agent found it,
  decided by our rule, changed it and tested it. It never merges; a person does."*
- **`anxolerd/dvpwa`**: its libraries are safe, but under **Code** there is a **High** finding,
  SQL built from user input in `sqli/dao/student.py`, line 45. Click the link: GitHub opens at
  that exact line.

Say: *"Updating libraries is not enough. SupplyGuard also reads the project's own code with
Semgrep, in a locked-down container, without running it."*

- Open the **Problems** page: every project's library and code problems in one place, worst
  first. Click one (for example the SQL injection in dvpwa) to show the plain-language
  explanation: what it is, how serious, what could happen and how to fix it.
- Open the **History** page: every check of every project, then every decision with its rule.
- Optionally connect one more small project live (paste its github.com link) to show how
  easy it is.

## 3. The rules decide (2 minutes, terminal)

```
java -ea -jar target/supplyguard.jar policy validate policies/default.policy
java -ea -jar target/supplyguard.jar policy validate docs/demo/broken.policy
java -ea -jar target/supplyguard.jar policy validate docs/demo/broken-syntax.policy
```

Expected: `OK policies/default.policy: 5 rules, hash 9cd6f1a7c539`, then
`2:4: Unknown field 'severty' ...`, `3:25: Channel 'telegram' is not supported ...` and
`2:16: missing {...} at 'THEN'`.

Say: *"The security lead writes rules, not Java. Every mistake is reported with its line and
column, and a running service keeps the previous rules active."*

## 4. Many projects at once (3 minutes, offline)

Port 8080 is busy with the real app, so the simulator uses 8090:

```
java -ea -jar target/supplyguard.jar simulate --seed 42 --events 400 --rate 15 --workers 4 --db data/demo.db --dashboard 8090
```

Open http://127.0.0.1:8090/ and point out events arriving, 4 workers handling them, and repeated
events skipped. Stop with Ctrl+C when the summary has printed.

Say: *"Same seed, same run, every time. It also passed a 105-minute run of 100,000 events with no
errors and flat memory."*

## 5. Explain one decision (1 minute)

```
java -ea -jar target/supplyguard.jar audit show 1 --db data/demo.db
```

Point out the input facts, the rule line that fired, the policy hash and the action with its
outcome. Say: *"Every action can be traced from input to rule to outcome."*

## 6. Close (1 minute)

It proposes fixes, tests them in Docker, and never merges on its own: a person reviews every pull
request.

## Still to prepare

- **Backup video:** recorded on 17 December 2026 from the real program, with captions and no voice.
  Keep a copy on a USB stick and on the laptop. Talk over it if you have to use it.
- **Rehearse twice**, each teammate presenting one part.

## If something goes wrong

| Problem | Do this |
| --- | --- |
| The page does not open | Make sure the black SupplyGuard window is open; double-click the desktop icon again |
| A card says "Docker is not running" | Start Docker Desktop, wait, then press Scan now |
| A card says "Cannot read" | The token cannot read that repository; use a public one from the list above |
| Port 8090 busy | Use `--dashboard 8091` and open that port |
| `data/demo.db` locked | Stop the other run, run the reset script |
| No network | Skip part 2; parts 3 to 5 need no network; show the video |
