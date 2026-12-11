# Class diagram: agent structure

Updated in phase 5. FeedPollerAgent and the GitHub and Slack adapters are still <<planned>>
(phases 6 and 7).

```mermaid
classDiagram
  class Engine { +start() +submit(record) +awaitIdle(timeout) +shutdown(timeout) }
  class Dispatcher { <<Runnable>> +run() +drain() }
  class RepoAgentWorker { <<Runnable>> +run() }
  class EventHandler { <<interface>> +handle(record) }
  class EventProcessor { +handle(record) }
  class Analyzer { <<interface>> +analyse(record) Analysis }
  class SimulatedAnalyzer
  class CommandExecutor { +execute(decision, finding, eventId) }
  class ActionAdapter { <<interface>> +perform(command, finding) ActionResult }
  class ConsoleAdapter
  class RecordingAdapter
  class GitHubAdapter { <<planned>> }
  class SlackAdapter { <<planned>> }
  class EventQueue { +enqueue() +claim() +complete() +fail() +recover() }
  class PolicyHolder { +current() +reload(text) }
  class RepoGrid
  class ActionLedger
  class AuditStore
  class TelemetrySimulator { +next() +take(n) }
  class Simulation
  class FeedPollerAgent { <<planned>> }
  class AdvisorySource { <<interface>> +fetchChanges(since) +query(dependencies) }
  class LlmClient { <<interface>> +assess(request) Assessment }
  class GitHubClient { <<interface>> }
  class Notifier { <<interface>> +send(channel, message) }
  class TestRunner { <<interface>> +run(workspace, settings) TestResult }

  Engine *-- Dispatcher
  Engine *-- "1..64" RepoAgentWorker
  Dispatcher --> EventQueue : enqueue
  RepoAgentWorker --> EventQueue : claim, complete, fail
  RepoAgentWorker --> EventHandler
  EventHandler <|.. EventProcessor
  EventProcessor --> Analyzer
  EventProcessor --> RepoGrid
  EventProcessor --> PolicyHolder
  EventProcessor --> CommandExecutor
  Analyzer <|.. SimulatedAnalyzer
  CommandExecutor --> ActionLedger
  CommandExecutor --> AuditStore
  CommandExecutor --> ActionAdapter
  ActionAdapter <|.. ConsoleAdapter
  ActionAdapter <|.. RecordingAdapter
  ActionAdapter <|.. GitHubAdapter
  ActionAdapter <|.. SlackAdapter
  GitHubAdapter --> GitHubClient
  GitHubAdapter --> TestRunner
  SlackAdapter --> Notifier
  Simulation --> Engine
  Simulation ..> TelemetrySimulator : fed by
  FeedPollerAgent --> AdvisorySource
  FeedPollerAgent ..> Engine : submit
  EventProcessor ..> LlmClient : phase 6
```
