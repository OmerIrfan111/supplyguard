# Product

## Register

product

## Users
Two groups. First, the three-person student team who run SupplyGuard against their demo repositories and need to see, at a glance, what the agent received, what it decided and what it did. Second, the course instructor and graders, who watch a live demonstration (often projected in a lit classroom or lab) and judge whether the concurrent pipeline, the policy language and the audit trail really work. Both groups read; nobody edits through the dashboard.

## Product Purpose
SupplyGuard watches repositories for vulnerable dependencies, decides with a written policy what to do (fix pull request, ticket, alert, log) and records every decision in an append-only audit log. The dashboard is a read-only window onto that: the event queue, the actions taken and skipped, the open findings per repository, and the audit trail with the policy version and rule lines behind each action. Success: a viewer can explain why a given pull request was opened, from the screen alone, within a minute.

## Brand Personality
Accountable, bold, exact. The team chose a neo-brutalist look (thick borders, flat bright blocks, a wide black display face) so the demonstration reads clearly from the back of a room. It is loud in form but never alarmist in meaning: every number stays traceable, and confidence comes from showing provenance (policy hash, rule line, event id).

## Anti-references
- Neon-on-black "hacker terminal" security dashboards.
- SaaS hero-metric pages: gradient accents and stat cards with nothing behind them. (The hero here shows large counts, but each one is explained in the panels below.)
- Grafana-style walls of charts where nothing is explained.
- Alert-fatigue red everywhere; red is reserved for critical findings and failures.

## Design Principles
1. Provenance first: every action shown links back to the event, finding, policy hash and rule lines that caused it.
2. Signal over volume: repeats and duplicates are counted and collapsible, never allowed to drown the real decisions.
3. Earned familiarity: standard tables, filters and status indicators that a Linear or GitHub user trusts immediately.
4. Honest states: stale, disconnected, empty and loading are shown as such, never faked.
5. Untrusted data stays data: repository names and advisory text are displayed as text only.

## Accessibility & Inclusion
WCAG 2.2 AA contrast. Severity and reachability are never shown by color alone (text labels plus shape). Full keyboard use with visible focus. Respects prefers-reduced-motion. Readable when projected: base size at least 14px, strong contrast.
