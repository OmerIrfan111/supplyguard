# Traceability audit (T9.4)

Every SRS requirement and brief item, the evidence that it is met, and its status on
17 December 2026. **Pass** means the named automated tests pass in CI on Linux
and Windows. **Partial** means part is proven and the rest is stated. **Gap** means not met.

## SRS requirements

| ID | Requirement | Evidence | Status |
| --- | --- | --- | --- |
| FR-1 | Signed push webhooks | `WebhookServerTest` (T7.1, T7.2) | Partial: the demo repository's commits were checked live; T7.10 (a push that itself leads to a fix pull request) not run |
| FR-2 | Poll advisory feeds, default 15 minutes | `FeedPollerAgentTest` (T6.5), `GitHubAdvisorySourceTest`, `Service.pollFeed` | Partial: GitHub advisories only, no NVD |
| FR-3 | Queue and process without manual start | `EventQueueTest`, `EngineConcurrencyTest` (T5.1) | Pass |
| FR-4 | Ignore duplicate events | `EventQueueTest` (T3.4), `WebhookServerTest` (T7.2) | Pass |
| FR-5 | Parse manifests, transitive tree | `RequirementsParserTest`, `NodeFilesParserTest`, `DependencyGraphTest` | Partial: npm lockfile tree yes; Python transitive resolution not run |
| FR-6 | Match versions, list findings | `AdvisoryMatcherTest`, `VersionRangeTest` | Pass |
| FR-7 | Extract CVE ids and ranges by pattern | `AdvisoryExtractorTest` | Pass |
| FR-8 | Reachable, not reachable, unknown | `ReachabilityAnalyzerTest`, `ReachabilityCombinerTest` | Pass |
| FR-9 | Severity from score and reachability | `SeverityCalculatorTest` | Pass |
| FR-10 | Parse policy to AST with line numbers | `PolicyLanguageTest`, `PolicyValidateCommandTest` | Pass |
| FR-11 | Evaluate policy per finding | `PolicyLanguageTest`, `DefaultPolicyTest` | Pass |
| FR-12 | Block disallowed LLM actions | `PolicyGateTest`, `EventProcessorGateTest` | Pass |
| FR-13 | Branch, upgrade, pull request | `FixPrFlowTest`, `EndToEndTest.t81` | Pass (mock GitHub) |
| FR-14 | Run tests and attach the result | `FixPrFlowTest`, `DockerSandboxIT` | Pass |
| FR-15 | Try another version, then report | `FixPrFlowTest`, `EndToEndTest.t82_uc3` | Pass |
| FR-16 | Ticket for medium findings | `GitHubActionAdapterTest`, `EndToEndTest.t82_uc2` | Pass |
| FR-17 | Log only for low or unreachable | `DefaultPolicyTest`, `EndToEndTest.t82_uc4` | Pass |
| FR-18 | Alerts by GitHub and Slack | `NotifierTest`, `OutboxTest`, `EndToEndTest.t81`, `t83`, `t84` | Partial: alerts are stored and retried; real delivery (T8.9) not run. Real tickets were opened (supplyguard-demo #1 to #10) |
| FR-19 | Daily report | `DailyReportTest` (T8.5, T8.6), `EndToEndTest.t82_uc4` | Pass |
| FR-20 | Audit record per decision | `AuditAndLedgerTest` (T3.6), `AuditCommandTest` (T8.7) | Pass |
| FR-21 | Repositories in parallel | `EngineConcurrencyTest` (T5.4) | Pass |
| FR-22 | No lost or duplicated actions | `EngineConcurrencyTest`, `ClaimRaceTest`, `FixPrFlowTest` (T7.6) | Pass |
| FR-23 | Connect, scan and disconnect repositories from the dashboard; find new commits without a webhook (UC-6, added in 1.1) | `WatchedReposTest`, `ConnectReposTest`, `DashboardReposTest`, `AppConfigTest.fr23_*` | Pass; also run against real GitHub with supplyguard-demo (12 to 17 December) |
| FR-24 | Check each watched repository's own code for risky patterns and show the findings with links to the lines (added in 1.1) | `SemgrepScannerTest`, `CodeScansTest`, `CodeChecksTest`, `DashboardReposTest.fr24_*` | Pass; also run with real Docker on supplyguard-demo (5 risky places found) |
| DSL-1, DSL-2 | Operators and actions | `PolicyLanguageTest` | Pass |
| DSL-3 | First match unless CONTINUE | `PolicyLanguageTest` (T4.6) | Pass |
| DSL-4 | Reject invalid policy, keep previous | `PolicyHolderTest`, `EndToEndTest.t82_uc4` | Pass |
| NFR-1 | Decision within 2 minutes | `EndToEndTest.t88` (0.5 to 1.5 s for 200 dependencies) | Pass (mocks; real network adds latency) |
| NFR-2 | No lost events after a crash | `EngineConcurrencyTest` (T5.7), `EventQueueTest` | Pass |
| NFR-3 | Never merge or push to the default branch | `GitHubSafetyTest`, `MockGitHub.requireAgentBranch` | Pass |
| NFR-4 | Secrets only in the environment | `SecretsTest`, `RedactorTest`, `DockerSandboxIT`, gitleaks (T9.3) | Pass |
| NFR-5 | Continuous operation, retry with backoff | `FeedPollerAgentTest`, `OutboxTest`, `EndToEndTest.t84` | Partial: soak runs of 105 and about 153 minutes passed with no errors (T8.10); no overnight run |
| NFR-6 | Separate modules with specifications | `ContractTagsTest`, package structure, `docs/uml/components.md` | Pass |
| NFR-7 | Mock LLM and GitHub | `MockLlmClient`, `MockGitHub`, all end-to-end tests | Pass |
| NFR-8 | Replaceable LLM provider | `LlmFactoryTest`, `ProviderClientTest` | Partial: no live Gemini or Ollama call made |
| NFR-9 | Explain every action | PR body and alert text tests in `FixPrFlowTest`, `GitHubActionAdapterTest`; `audit show` | Pass |
| CLI | Validate policy, view audit | `PolicyValidateCommandTest`, `AuditCommandTest` | Pass |
| HTTPS | External calls over HTTPS | URL review in `docs/security-review.md` | Pass (review) |
| UC-1 to UC-5 | Main use cases | `EndToEndTest` | Pass (mocks). UC-5: a running service can swap its policy, but only tests do so; a changed file needs a restart |

## Course brief

| Brief item | Evidence | Status |
| --- | --- | --- |
| UML diagrams | `docs/uml/` (use cases, components, three class diagrams, sequence, activity, state) | Pass |
| Javadoc contracts | `ContractTagsTest`, doclint | Pass |
| Partitioning, boundaries, test-first | Partition comments in every test class; tests-then-code commits | Pass |
| Immutability, defensive copying | `ImmutabilityTest`, `AliasingTest` | Pass |
| Recursive search with termination | `DependencyGraph.findPath`, `docs/course/recursion.md` | Pass |
| Bug fix sprint with runtime assertions | `docs/course/bugs.md` (18 real bugs) | Pass, late: BUG-6 and BUG-8 were localized by runtime assertions on the old code, after the fixes |
| ADTs with AF, RI, `checkRep` | `adt/`, `PolicyHolder`, `Redactor` | Pass |
| Rep exposure audit | `RepoStateTest.t33_...`, `RepoGridTest.t33_...`, `AliasingTest`, SpotBugs | Pass |
| ANTLR grammar | `Policy.g4`, built by Maven | Pass |
| AST, traversal, error recovery | `AstBuilder`, `ChannelCollector`, `PolicyCompiler` | Pass |
| Concurrent workers on simulated streams | `simulate`, `EngineConcurrencyTest` | Pass |
| Thread safety, race proofs | `docs/course/concurrency.md`, `ClaimRaceTest` | Pass |
| DSL execution engine | `EventProcessor`, `PolicyEvaluator` | Pass |
| Feature branches, atomic commits | `docs/course/git-history.md` | Pass |
| Merged PRs with peer reviews | `docs/course/peer-reviews.md`, `docs/course/git-history.md`: Ali and Musa reviewed #6 to #28 on GitHub | Partial: reviewed after the merge; of the later PRs only #30, #31 and #36 were approved first |
| Concept mapping with reasoning | `docs/course/concept-mapping.md` | Pass |
| Demonstration and viva | `docs/demo/` | Prepared; rehearsal (T9.5, T9.6) not done |

## Phase 9 tests

| Test | Status |
| --- | --- |
| T9.1 Teammate installs from the README on a clean machine | Partial: the README commands worked for Ali (`docs/install-test.md`), but not on a clean machine |
| T9.2 Build on Linux and Windows | Pass (CI) |
| T9.3 Secret scan of code, history, logs and database | Pass (`docs/security-review.md`) |
| T9.4 Traceability audit | This page; gaps listed |
| T9.5 Rehearse the demo twice from reset | Not done; needs the team |
| T9.6 Viva practice | Not done; questions in `docs/demo/viva-questions.md` |
