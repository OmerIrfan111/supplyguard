# Component diagram

Planned design. Only `core` and `cli` contain code after phase 0.

```mermaid
flowchart LR
  subgraph sources [Event sources]
    intake[intake: webhook and pollers]
    sim[sim: simulator]
  end
  queue[(store: event queue)]
  agent[agent: dispatcher and workers]
  analyzer[analyzer]
  llm[llm adapters]
  decider[decider: severity and gate]
  policy[policy: parser and evaluator]
  actions[actions: fix PR and ticket]
  notifier[notifier: alerts and report]
  github[github client]
  audit[(store: ledger and audit)]

  intake --> queue
  sim --> queue
  queue --> agent
  agent --> analyzer
  analyzer --> llm
  agent --> decider
  decider --> policy
  agent --> actions
  agent --> notifier
  actions --> github
  notifier --> github
  agent --> audit
```
