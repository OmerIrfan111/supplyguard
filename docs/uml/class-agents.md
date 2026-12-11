# Class diagram: agent structure

The five interfaces exist in the code. Classes marked <<planned>> arrive in phase 5.

```mermaid
classDiagram
  class Dispatcher { <<planned>> }
  class RepoAgentWorker { <<planned>> }
  class FeedPollerAgent { <<planned>> }
  class CommandExecutor { <<planned>> }
  class AdvisorySource { <<interface>> +fetchChanges(since) +query(dependencies) }
  class LlmClient { <<interface>> +assess(request) Assessment }
  class GitHubClient { <<interface>> +readFile() +branchHead() +createBranch() +deleteBranch() +findByMarker() +openPullRequest() +openIssue() +comment() }
  class Notifier { <<interface>> +send(channel, message) }
  class TestRunner { <<interface>> +run(workspace, settings) TestResult }

  Dispatcher "1" --> "*" RepoAgentWorker
  FeedPollerAgent --> AdvisorySource
  FeedPollerAgent --> Dispatcher
  RepoAgentWorker --> LlmClient
  RepoAgentWorker --> CommandExecutor
  CommandExecutor --> GitHubClient
  CommandExecutor --> Notifier
  CommandExecutor --> TestRunner
```
