# Demo script

About 12 minutes. Part A is fully offline and always works; Part B needs accounts and is done
only if they are ready. If anything fails in Part B, switch to the backup video.

**Before the session:** run the reset script, open two terminals in the repository folder, open
the browser on a blank tab, and set the terminal font large.

```
powershell -ExecutionPolicy Bypass -File scripts\reset-demo.ps1     # Windows
sh scripts/reset-demo.sh                                            # Linux
```

## Part A: offline (no network, no keys), about 9 minutes

### A1. The policy is the program (1 minute)

Show `policies/default.policy`, then:

```
java -ea -jar target/supplyguard.jar policy validate policies/default.policy
```

Expected: `OK policies/default.policy: 5 rules, hash 9cd6f1a7c539`.

Say: the security lead writes rules, not Java. The hash identifies this exact text in every audit
row.

### A2. Errors are reported, the app keeps going (1 minute)

```
java -ea -jar target/supplyguard.jar policy validate docs/demo/broken.policy
java -ea -jar target/supplyguard.jar policy validate docs/demo/broken-syntax.policy
```

Expected: `2:4: Unknown field 'severty' ...`, `3:25: Channel 'telegram' is not supported ...`,
and `2:16: missing {...} at 'THEN'`.

Say: line and column for every error. A running service would keep the previous policy active
(`PolicyHolderTest`).

### A3. Live concurrent run with the dashboard (4 minutes)

```
java -ea -jar target/supplyguard.jar simulate --seed 42 --events 400 --rate 15 --workers 4 --db data/demo.db --dashboard 8080
```

Open http://127.0.0.1:8080/. While it runs, point out:

- the queue panel: events arriving, being claimed by 4 workers, done;
- actions by type and outcome: each real action once, repeats audited as DUPLICATE;
- findings per repository with severity and reachability;
- the audit table: policy hash and rule line on every row.

Say: producers pass immutable records by message passing; workers share the queue and the
repository grid behind locks; the policy is swapped atomically. The same seed always gives the
same run.

Stop with Ctrl+C when the summary has printed.

### A4. Explain one decision (2 minutes)

```
java -ea -jar target/supplyguard.jar audit list --db data/demo.db --limit 10
java -ea -jar target/supplyguard.jar audit show 1 --db data/demo.db
```

Expected: input facts (`"severity":"HIGH","reachability":"REACHABLE"`), `rule lines: [2]`, the
policy hash, the action `OPEN_FIX_PR` and its outcome.

Say: every action can be traced from input to rule to outcome; secrets are redacted from output.

### A5. Daily report (1 minute)

```
java -ea -jar target/supplyguard.jar report now --db data/demo.db --date <today> --zone UTC
```

Open `reports/<today>.md`. Note: the simulator prints actions instead of opening real pull
requests, so "pull requests opened" is 0 here; the counts come from the audit table.

## Part B: live GitHub and Slack (optional), about 3 minutes

Needs: a demo repository with branch protection on `main`, a fine-grained token, a webhook secret,
a Slack webhook for a demo channel, a webhook relay (for example smee.io) forwarding to
`127.0.0.1:8081/webhook`, Docker running, and `config.yaml` listing the demo repository.

```
java -ea -jar target/supplyguard.jar doctor
java -ea -jar target/supplyguard.jar run --dashboard 8080
```

Then push a commit to the demo repository that pins a vulnerable package used in code, for
example `pyyaml==5.3` with `yaml.load(...)` in a Python file. Expected within about two minutes:

1. the push appears in the dashboard queue;
2. a branch `supplyguard/...` and a pull request with the test output in its body;
3. an issue in the alerts repository and a Slack message naming the rule.

Say: the agent opened the pull request; it never merges. A human reviews it.

**Not yet rehearsed live (T7.10, T8.9).** Rehearse Part B twice before the presentation (T9.5)
and record the backup video from a successful run.

## If something goes wrong

| Problem | Do this |
| --- | --- |
| Port 8080 busy | Add `--dashboard 8090` and open that port |
| `data/demo.db` locked | Stop the other run, run the reset script |
| No network | Part A needs none; skip Part B and show the video |
| Webhook does not arrive | Check the relay window; show the video |
