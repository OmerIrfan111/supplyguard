# Behaviour diagrams

These diagrams match the code at the end of phase 8. Class and file names are the real ones.

## Sequence: UC-1, a push adds a vulnerable package

The eight UC-1 steps are numbered. Each lands in the audit row that `EndToEndTest.t81` checks.

```mermaid
sequenceDiagram
  autonumber
  participant GH as GitHub
  participant WH as WebhookServer
  participant Q as EventQueue (SQLite)
  participant W as RepoAgentWorker
  participant EP as EventProcessor
  participant RA as RepositoryAnalyzer
  participant AS as AdvisorySource
  participant PE as PolicyEvaluator + PolicyGate
  participant CE as CommandExecutor
  participant AD as GitHubActionAdapter
  participant FX as FixPrFlow
  participant OB as Outbox
  participant AU as AuditStore

  GH->>WH: POST /webhook (push, HMAC signed)
  WH->>WH: check size, signature, repo, branch
  WH->>Q: enqueue PUSH (dedup repo|push|sha)
  WH-->>GH: 202 queued
  W->>Q: claim (one event per repository)
  W->>EP: handle(record)
  EP->>RA: analyse(record)
  RA->>GH: list files, read manifests and source
  RA->>AS: query(dependencies)
  AS-->>RA: advisories
  RA->>RA: match versions, static reachability, model if UNKNOWN, severity
  RA-->>EP: findings
  EP->>PE: evaluate(policy, finding), gate model proposal
  PE-->>EP: decision (commands, rule lines, policy hash)
  EP->>CE: execute(decision, finding)
  CE->>AD: perform(OpenFixPr)
  AD->>FX: open(finding, candidates)
  FX->>GH: branch supplyguard/..., edit manifest
  FX->>FX: tests in Docker sandbox (no network, no secrets)
  FX->>GH: open pull request (never merge)
  CE->>AU: audit row (input, rule lines, hash, outcome)
  CE->>AD: perform(SendAlert github), perform(SendAlert slack)
  AD->>OB: store messages (dedup per channel)
  CE->>AU: audit rows
  W->>Q: complete
  Note over OB: Service.tick() delivers later and retries on failure
```

## Activity: the fix flow (UC-1, UC-3)

```mermaid
flowchart TD
  start([OpenFixPr command]) --> marker{PR with this finding's<br/>marker already open?}
  marker -- yes --> reuse[Return that PR: idempotent after a crash]
  marker -- no --> cand{Next candidate version?<br/>at most 2}
  cand -- none left --> fail[All attempts failed:<br/>open ticket, alert GitHub and Slack,<br/>outcome FAILED with every attempt]
  cand -- yes --> branch[Create or reuse branch supplyguard/...<br/>from the default branch]
  branch --> edit[Change only the manifest line]
  edit --> checkout[Copy branch to a temporary workspace]
  checkout --> install[Install in container with network,<br/>scripts off, no secrets]
  install --> test[Run tests in container:<br/>no network, no capabilities, time limit]
  test --> pass{Passed?}
  pass -- no --> del[Delete the branch] --> cand
  pass -- yes --> lock[Copy back the updated lockfile]
  lock --> pr[Open pull request with reason, rule,<br/>policy hash, versions and test output]
  pr --> done([Outcome SUCCEEDED, PR url in audit])
  reuse --> done
  fail --> stop([Outcome FAILED])
```

## State: an event in the durable queue

```mermaid
stateDiagram-v2
  [*] --> QUEUED: enqueue (new dedup key)
  [*] --> [*]: enqueue (repeat key): dropped
  QUEUED --> LEASED: claim (no other lease for the repository)
  LEASED --> DONE: complete
  LEASED --> QUEUED: fail, attempts < 5 (retry later)
  LEASED --> DEAD: fail, attempts = 5
  LEASED --> QUEUED: lease expired or restart (recover)
  DONE --> [*]
  DEAD --> [*]: operator looks
```
