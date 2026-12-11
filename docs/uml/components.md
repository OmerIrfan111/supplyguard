# Component diagram

The packages as built at the end of phase 8. `app/Service` wires them together; `cli` starts it.

```mermaid
flowchart LR
  subgraph sources [Event sources]
    intake[intake: WebhookServer, FeedPollerAgent]
    sim[sim: TelemetrySimulator]
  end
  cli[cli: run, simulate, audit, report, policy, doctor]
  app[app: Service]
  queue[(store: EventQueue)]
  agent[agent: Engine, Dispatcher, RepoAgentWorker, EventProcessor, CommandExecutor]
  adt[adt: RepoGrid, DependencyGraph, Version, VersionRange]
  analyzer[analyzer: parsers, matcher, reachability, advisory source]
  llm[llm: guarded model clients]
  decider[decider: severity, policy gate]
  policy[policy: ANTLR parser, AST, evaluator, holder]
  actions[actions: FixPrFlow, Docker sandbox, GitHubActionAdapter]
  notifier[notifier: outbox, Slack, GitHub issues]
  report[report: DailyReport, ReportScheduler]
  github[github: GitHubClient]
  audit[(store: ledger, audit, outbox, reports)]
  web[web: read-only dashboard]

  cli --> app
  app --> agent
  intake --> queue
  sim --> queue
  queue --> agent
  agent --> adt
  agent --> analyzer
  analyzer --> llm
  analyzer --> github
  agent --> decider
  decider --> policy
  agent --> actions
  actions --> github
  actions --> notifier
  notifier --> github
  report --> audit
  report --> notifier
  agent --> audit
  web --> audit
```
