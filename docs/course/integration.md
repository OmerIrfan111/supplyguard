# Integration: alerts, reports, audit and the running service (phase 8)

This page covers how the parts are wired into one service, how alerts survive a chat outage, how
the daily report is made exactly once, and how an operator reads the audit log.

## The service (UC-1 to UC-5)

`app/Service` builds the whole pipeline from one configuration and a set of **parts**: the GitHub
client, the advisory source, the model, checkout, the test runner and one deliverer per channel.
The tests pass mocks for every part, so the whole service runs with nothing leaving the machine
(T8.1 to T8.4, T8.8). The `run` command passes the real HTTP clients instead.

| Source of work | How it enters | What follows |
| --- | --- | --- |
| Push webhook | `WebhookServer` puts a `PUSH` event in the durable queue | Workers analyse that commit |
| Start-up | `catchUp()` queues each repository's default-branch head | Pushes missed while stopped are seen |
| Advisory feed | `pollFeed()` (every `poll_interval_minutes`) queues an `ADVISORY` event per repository when there is news | Each repository is re-analysed against the new advisory (UC-2) |
| Clock | `tick()` every minute | Due reports are made, then due messages are delivered |

Policy changes (UC-5) go through `reloadPolicy`: text with errors is refused and the old policy
stays active. Nothing watches the policy file yet, so a changed file is read at the next start.

## Alerts through an outbox (FR-17, FR-18, T8.3, T8.4)

Actions never call Slack or GitHub issues directly. `OutboxNotifier` stores each message in the
`outbox` table, keyed by channel and the message's de-duplication key. The same finding alerted
twice is one row, so one alert (T8.3).

`OutboxDispatcher` delivers due rows. A failed delivery stays in the table with a retry time of
1 minute × 2^attempts (at most 1 hour), or the wait a rate-limited service asked for if longer.
A Slack outage therefore delays alerts but never stops analysis or fix pull requests (T8.4).

Deliverers:

- `SlackNotifier` posts to an incoming webhook. It refuses any address that is not
  `https://hooks.slack.com`, escapes `<`, `>` and `&` so advisory text cannot inject mentions or
  links, and never prints the webhook path, which is the secret.
- `GitHubIssueNotifier` opens one issue per finding in the alerts repository, mentioning the
  configured people, and comments on that issue for later alerts. Bodies are sanitised.

Telegram is not used (blocked in Pakistan).

## The daily report (FR-18, UC-4, T8.5, T8.6)

`DailyReport.build(db, date, zone)` counts that local date's audit rows by action and outcome,
distinct findings by severity, and pull requests opened. Every number comes from the audit table,
so the report always agrees with the database (T8.6). Only counts, severities and pull request
links are printed: no free-text detail, so no secret or untrusted text can leak.

`ReportScheduler.runDue()` makes the report for a date at the configured time on the next day:

- The first run only ever reports yesterday.
- A date is claimed in the `reports` table before anything is sent, so firing twice, or two
  processes, still give one report per date.
- After a stop, missed dates are caught up oldest first (at most 7).

Each report is saved to `reports/<date>.md`, sent in full to GitHub and as a one-line summary to
Slack.

## Reading the audit log (FR-20, T8.7)

```
supplyguard audit list [--repo owner/name] [--limit N] [--db FILE]
supplyguard audit show <id> [--db FILE]
supplyguard report now [--date YYYY-MM-DD] [--zone ZONE] [--out DIR] [--db FILE]
```

`audit show` prints the input facts, the rule lines that matched, the policy hash, any model
proposal, the action, the outcome and the detail. Every printed line passes through the redactor,
which removes the values of all `SUPPLYGUARD_*` variables, so a secret that reached a stored detail
is still never shown.

## Running it

```
supplyguard run --check            # check settings and secrets, then exit
supplyguard run --dashboard 8080   # webhooks on 127.0.0.1:8081, dashboard on 127.0.0.1:8080
```

The webhook port listens on loopback; a webhook relay forwards GitHub deliveries to it.

## Measured

T8.8, 200 dependencies with 200 matching advisories, mock GitHub and model, 5 runs per test
execution. Over two executions on a laptop, each run took 471 to 1506 ms, far below the 120 s limit.
The first run of each execution is slowest (JIT warm-up).

## Not done

- T8.9: real alerts to the team's Slack and GitHub were not sent from this build; that needs the
  team's webhook and token and a manual check.
- T8.10: the overnight run has not been done.
- The `run` command's real wiring is not covered by automated tests (it would call GitHub); the
  same wiring with mocks is covered by `EndToEndTest`.
