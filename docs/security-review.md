# Security review (phase 9)

Reviewed on 11 December 2026 against the code at commit 33b019b plus phase 9 documents.
SupplyGuard handles untrusted code and holds a GitHub token, so its own security matters as much
as the findings it reports.

## Scans (T9.3)

| Scan | Command | Result |
| --- | --- | --- |
| Working tree | `gitleaks dir .` | No leaks |
| Full Git history | `gitleaks git .` | No leaks |
| Local database and run data | `gitleaks dir data` | No leaks |
| CI on every pull request | gitleaks job, CodeQL (Java, security-and-quality) | Passing on PR #13 |
| Dependencies | Dependabot security and version updates | Active; one open minor update (#11) |

Test fixtures contain fake tokens such as `ghp_exampleSecretValue123`, made up for redaction
tests; gitleaks does not flag them and they grant nothing.

## Threats and controls

| Threat | Control | Evidence |
| --- | --- | --- |
| Token or webhook URL leaks into logs or output | Secrets only from `SUPPLYGUARD_*` environment variables; `RedactingEncoder` masks their values in every log line; CLI output from stored data passes through `Redactor`; request `toString` hides headers, bodies and Slack webhook paths | `RedactorTest`, `RedactingEncoderTest`, `AuditCommandTest`, `NotifierTest`, BUG-2 |
| Secrets committed | `.env` ignored; `.env.example` has names only; gitleaks in CI | Scans above |
| Forged webhook | HMAC-SHA256 over the raw body, constant-time compare, checked before parsing; 1 MiB limit | `WebhookServerTest` |
| Agent damages a repository | No merge or default-branch push operation exists; agent branches only under `supplyguard/`; branch protection recommended on `main` | `GitHubSafetyTest`, `MockGitHub.requireAgentBranch` |
| Malicious package or test code runs during the fix flow | Tests in Docker: `--network=none` for the test step, `--cap-drop=ALL`, `no-new-privileges`, memory, CPU and process limits, time limit with kill, no environment variables passed; npm `--ignore-scripts`, pip `--only-binary=:all:`; workspace is disposable | `DockerTestRunnerTest`, `DockerSandboxIT` (real Docker) |
| The agent itself executes repository code | Repository files are parsed as text only; only `cli/` and `actions/SystemProcesses` may start processes | `NoScriptExecutionTest` |
| Pull requests from forks run untrusted code | Pull request events are ignored; only pushes to the default branch of configured repositories are processed | `WebhookServerTest` |
| Prompt injection via advisory text or source | The model has no tools; its answer is parsed strictly; it can only *propose*; `PolicyGate` blocks anything the policy did not choose and audits it | `AssessmentParserTest`, `PolicyGateTest`, `EventProcessorGateTest` |
| Markdown or mention injection into alerts | Bodies sanitised (`TextSanitizer`); Slack text escapes `<`, `>`, `&` | `TextSanitizerTest`, `NotifierTest` |
| SSRF through a configured Slack URL | Only `https://hooks.slack.com` accepted | `NotifierTest` |
| Plain-text transport | All remote calls use HTTPS (GitHub API, github.com clone, Gemini, Slack). The only `http://` address is Ollama on `localhost`, which never leaves the machine | URL review of `src/main` |
| Dashboard exposes data | Binds to `127.0.0.1` only; answers only requests whose `Host` is that address and port (no DNS rebinding) | `DashboardServerTest`, `DashboardReposTest` |
| Another web page changes the watched repositories (CSRF) | The only changes are three POST endpoints (connect, scan, disconnect). Each needs an `Origin` equal to the dashboard itself and a JSON body of at most 4 KB; a form on another site cannot send JSON and a script there cannot without a CORS preflight, which is never approved. A read-only dashboard (`dashboard` command) refuses all changes. Disconnecting asks for a second click | `DashboardReposTest` |
| A typed repository name or test command is abused | Names must match `owner/name`; test images must be a Docker image name; commands are one line of at most 300 characters and run only inside the Docker sandbox above. Whoever can reach the page already runs SupplyGuard on that machine | `DashboardReposTest`, `WatchedReposTest` |
| Webhook receiver exposed | Optional since FR-21: started only when `SUPPLYGUARD_WEBHOOK_SECRET` is set. Binds to `127.0.0.1`; a relay forwards GitHub deliveries | `OpsCommands.RunCommand` |
| Scanned code attacks the scanner (FR-22) | Semgrep only reads the code; it never runs it. The container mounts the code read-only, drops every capability, may not gain privileges, is limited in memory, CPU and processes and gets no environment variable, so no token reaches it. It has network only to download rules. Its results are treated as untrusted: paths outside the repository are dropped, texts are shortened, shown as text only, and a line link is built only from a commit id and a checked path | `SemgrepScannerTest`, `CodeScansTest`, `DashboardReposTest` |
| Runaway cost | No paid services; model calls have a daily budget and timeout | `GuardedLlmClientTest` |
| Container runs as root | The image runs as user `supplyguard` | `Dockerfile` |

## Residual risks

- **Docker is not a perfect boundary.** A kernel or Docker escape would reach the host. The
  install step needs network to download packages, so a malicious install script could reach the
  internet (with scripts off for npm and wheels only for pip, but not impossible). No secrets are
  in the container.
- **A passing upgrade can still break behaviour.** The agent never merges; a human must review.
- **The GitHub token is powerful.** Use a fine-grained token limited to the monitored
  repositories, with contents, pull requests and issues permissions only.
- **Reachability is best-effort.** A NOT_REACHABLE result can be wrong (dynamic imports,
  reflection). The policy treats UNKNOWN conservatively.
- **One process per database file.** Two `run` processes on one file are not supported.

## Recommendations before the demo

1. Turn on branch protection for `main` in the demo repository (require a pull request).
2. Create a fine-grained token for the demo repository only; revoke it after the demo.
3. Use a Slack webhook for a demo channel only.
