# GitHub intake and the fix flow (phase 7)

This page covers how pushes arrive, how a tested fix pull request is opened, and why the agent can
never merge or push to a default branch.

## Intake (FR-1, T7.1, T7.2)

`intake/WebhookServer` listens on `POST /webhook` (on loopback, behind a webhook relay for the
demo). It runs these checks in order:

1. Reads at most 1 MiB; a larger body gets 413.
2. Checks `X-Hub-Signature-256` (HMAC-SHA256 with the shared secret, compared in constant time).
   A missing or wrong signature gets 401, before the body is parsed.
3. Answers `ping` with 200. Every other event except `push` gets 202 and is ignored. Pull request
   events are ignored on purpose, so code from forks is never tested or fixed.
4. Ignores pushes from unknown repositories, forks, agent branches (`supplyguard/...`, so the agent
   never reacts to itself), branches other than the default, and deletions.
5. Queues a `PUSH` event. The queue de-duplicates by repository and commit, so a redelivery is
   answered "duplicate" and processed once.

The plan named Javalin. The JDK's built-in `HttpServer`, already used by the dashboard, covers one
endpoint without a new dependency.

## Analysis (UC-1)

`agent/RepositoryAnalyzer` reads `requirements.txt`, `package-lock.json` (or exact versions in
`package.json`) and up to 400 source files through the GitHub client. It then:

- asks the advisory source about those packages;
- matches versions and runs the static reachability analysis;
- asks the model only for UNKNOWN findings;
- combines the verdicts and scores severity.

`EventProcessor` passes each model proposal through `PolicyGate`, so refused proposals are audited
as BLOCKED.

## Fix pull request (FR-14, FR-15, NFR-9, T7.3 to T7.6)

```
candidates (lowest safe fixed versions)
  for at most two versions:
    agent branch from the default head  ->  edit one manifest line  ->  copy branch locally
    ->  sandbox: install (network, scripts off)  ->  test (no network)
    pass: commit the updated lockfile, open ONE pull request (reason, rule, versions, test output)
    fail: delete the branch, try the next version
  none passed: ticket + alert (FAILED in the audit, with every attempt)
```

- `VersionChooser` keeps fixed versions above the current one that are in no affected range.
- `DependencyEditor` changes only the version characters, keeping `^`/`~` prefixes, extras,
  markers and comments.
- **Crash safety (T7.6).** The pull request body carries a hidden marker (a hash of the finding id),
  which is looked up first. A branch left by a crash is reused, not recreated. A restart therefore
  opens exactly one pull request.
- **Tickets (T7.7).** The action ledger stops a second run. A hidden marker in the issue body also
  catches a crash between creating the issue and recording it.

## Sandbox (NFR-3, T7.9)

`actions/DockerTestRunner` runs two containers over the workspace:

- **Both steps:** `--cap-drop=ALL`, `--security-opt=no-new-privileges`, memory, CPU and process
  limits, and no `-e` flags. `SystemProcesses` also clears the host environment except `PATH`.
- **Install step:** has network, but runs `npm install --ignore-scripts` or pip `--only-binary=:all:`
  (wheels only, so no `setup.py` runs).
- **Test step:** `--network=none`.
- **Time limit:** the container is killed by name.

`DockerSandboxIT` ran against Docker 29.4.1 on 11 December 2026. A test that searched the
environment for SupplyGuard variables and called `http://example.com` found nothing and could not
connect. A `sleep 600` test was stopped after 5 seconds and no container was left running. That test
needs `SUPPLYGUARD_DOCKER_TESTS=1`, because CI's Windows runners cannot run Linux containers.

## No merge, no push to the default branch (T7.8)

The defence has three layers:

1. `GitHubClient` has no merge or push operation (`GitHubSafetyTest` checks the method names).
2. Every write (`createBranch`, `writeFile`, `deleteBranch`) refuses any branch outside
   `supplyguard/`, before a request is sent, in both the HTTP client and the mock.
3. Branch protection on `main` requires a review.

`NewPullRequest` also refuses an agent branch as base and a non-agent branch as head.

## Not done

- T7.10, a real push to a demo repository through a relay, needs a demo repository, a relay and a
  token. It has not been run yet.
- Wiring the parts into the `run` command, and the GitHub and Slack notifiers, is phase 8.
- Manifests are read only at the repository root. Transitive npm dependencies get a ticket, not a
  fix PR, because `package.json` cannot pin them without `overrides`.
- `GitCheckout` (git clone with the token in environment configuration) has no automated test.
