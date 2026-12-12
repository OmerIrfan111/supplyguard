# Design

The visual system of the read-only dashboard (`src/main/resources/dashboard/`). Strategy and
audience are in [PRODUCT.md](PRODUCT.md).

## Visual theme

Neo-brutalist, chosen by the team in December 2026 to replace the earlier quiet ledger theme.
Scene: a grader watching a live demonstration projected in a lit lab, so the theme is light,
with very strong contrast and large type that still reads from the back of the room.

The look rests on four things:
- thick ink borders;
- hard offset shadows with no blur;
- flat saturated blocks;
- one wide, heavy display face.

Color strategy: **full palette**. Each color has one job, listed below.

## Color (OKLCH)

| Token | Value | Use |
| --- | --- | --- |
| `--pink` | `oklch(0.76 0.19 340)` | page background |
| `--pink-soft` | `oklch(0.9 0.08 340)` | right half of the hero frame, alerts panel |
| `--paper` | `oklch(0.99 0.004 330)` | frame, panels, tables |
| `--ink` / `--ink-2` | `oklch(0.19 0.02 330)` / `oklch(0.36 0.02 330)` | text, borders, shadows / secondary text |
| `--purple` / `--purple-soft` | hue 295 | decisions box, pause button / policy lines that fired |
| `--yellow` | `oklch(0.95 0.13 105)` | main button, policy panel, new audit rows |
| `--teal` | `oklch(0.82 0.07 195)` | repository headers, table headers, mascot |
| `--red`, `--orange`, `--yellow`, `--teal` | | severity: critical, high, medium, low |
| `--green` | `oklch(0.8 0.15 150)` | "Done" outcome, live dot |

Neutrals are tinted toward hue 330. Pure black and pure white are never used. Severity is never
shown by color alone: every tag carries its word.

## Typography

- **Archivo**, a variable font with width (62 to 125%) and weight (100 to 900) axes. It is
  bundled at `dashboard/fonts/archivo.ttf` under the SIL Open Font License (`fonts/OFL.txt`),
  so the dashboard works offline and downloads nothing.
- Wordmark: weight 900, width 125%, `clamp(44px, 9.2vw, 138px)`.
- Panel titles: 22px, weight 900, width 122%, uppercase.
- Body text is 15px. Big counts are 30 to 56px, weight 900.
- Data (hashes, ids, versions, rule lines) uses `"Cascadia Mono", "SF Mono", ui-monospace`.
- Every count uses tabular figures.

## Components

- **Frame**: the hero card with a hard split, paper on the left and pink-soft on the right. The
  nav, the status pill and the pause button sit at its top.
- **Stack cards**: the event queue (queued, in progress, done, dead) and "Carried out" (fix
  PRs, tickets, alerts, logged), each a 2 by 2 grid of numbers.
- **Decisions box**: purple, giving the total decisions, findings and repositories.
- **Mascot and logo**: an original character drawn for SupplyGuard in inline SVG: a round, soft
  pink guard in a teal cap with a yellow shield badge. It has sleepy, half-closed eyes, a calm
  smile and a deep pink outline (`--mascot-skin`, `--mascot-lid`, `--mascot-line`), and it waves:
  a guard who has everything under control. The nav logo and `favicon.svg` use its
  face. It is decorative and `aria-hidden`.
- **Jump cards**: on the overview, four colored links to the other pages, each with a live number.
- **Current page**: the nav link of the open page is a yellow, bordered tab (`aria-current="page"`).
- **Buttons**: thick border with a 4px shadow; when pressed they move into the shadow.
- **Severity tag**: fixed width, uppercase, filled with its severity color.
- **Reachability mark**: a circle that is filled (reachable), half filled (unknown) or hollow
  (not reachable). It is always paired with a text label.
- **Chips**: pill shapes, purple for actions carried out and paper for "Logged only".
- **Policy list**: each numbered line of the active policy. Keywords are bold. Lines that fired
  are purple-soft and show ×N hits.
- **Tiles**: alerts delivered, waiting and retrying, plus the number of daily reports.
- **Audit table**: sticky teal header and a repository filter (`aria-pressed` buttons). Repeats
  are hidden by default and counted. New rows flash yellow.

## Motion

- One easing for everything that answers the pointer or arrives: `--ease-out`,
  `cubic-bezier(0.23, 1, 0.32, 1)`. Nothing is longer than 260 ms except the audit-row fade.
- Buttons and the page cards lift 2px on hover and press into their shadow on click (80 ms in,
  160 ms back). The card arrow slides 4px toward its page.
- Hover effects only apply where a real pointer hovers (`hover: hover` and `pointer: fine`),
  so a tap on a phone never leaves a card stuck lifted.
- Nav links draw their underline from the left in 200 ms.
- A page arrives in one short move: each block fades in and rises 8px in 260 ms, the later ones
  40 to 140 ms behind. It runs on load and on every page change, never on scroll.
- "What does this mean?" fades its text in when opened.
- A count that changes nudges up by 3px and settles in 240 ms; counts update every 2 s, so the
  nudge stays small.
- New audit rows fade from yellow over 1.6 s.
- The "being checked" dot pulses while work is leased, and stops while updates are paused.
- Under `prefers-reduced-motion` nothing moves: entrances become plain fades, and hover keeps
  its colour and shadow changes without the lift.
- Phones: links and buttons are at least 44px tall, no grey tap flash.

## Pages

One document with a page per hash route, so the server, its fixed asset list and the CSP stay
unchanged:

| Route | Page | Shows |
| --- | --- | --- |
| `#/` | Projects | the "Connect a project" form, then one card per project: Safe, Checking, Cannot read or its problems with a Review fix or Open issue link, and Scan now / Stop watching buttons; then the jump cards |
| `#/findings` | Problems | project cards with severity, risk score, "used by your code" and what was done |
| `#/policy` | Rules | the rules in use, line by line, with how often each was used |
| `#/actions` | Actions & alerts | what was done and how it went, the alert and report tiles, and the work queue numbers |
| `#/audit` | History | every decision, with its filters, at full height |
| `#/help` | Help | what SupplyGuard does, severity levels, actions and a glossary |

## Plain language

The page is written for someone who has never heard of supply-chain security.
- **Everyday words on screen:** problem (not finding), project (not repository), library (not
  dependency), rules (not policy), history (not audit trail), fix proposed (not fix PR), issue
  opened (not ticket), used by your code (not reachable), risk score out of 10 (not CVSS),
  skipped (not duplicate).
- **Explanations where they are needed:**
  - a short note under the counts that are easy to misread;
  - a tooltip on each footer count;
  - a "What does this mean?" box (a `<details>` element, no modal) on every panel with
    jargon.
- **The Help page** explains the six steps of a check, the four severity levels, the four
  actions and the words on the page.
- **Terms in the code, APIs and course documents are unchanged.** Only the text people read
  on screen changes.

Every page keeps the frame: the nav, the live status, the pause button and the policy line with
failed, blocked and repeat counts. Sub-pages swap the wordmark for a large page title and a
one-line description. A route change scrolls to the top and moves focus to the page title.
Hashes not starting with `#/` (the skip link) stay ordinary in-page jumps. Without script, no
page is hidden and every panel shows on one long page.

## Layout

- On the overview, the hero holds every key number, so the whole state of the agent is visible
  in the first view at 1440 by 900. The four jump cards sit below it.
- Sub-pages use one full-width column; Actions & alerts uses two.
- Under 1180px the hero has two columns, the jump cards form a 2 by 2 grid, and the frame is
  plain paper.
- Under 860px everything stacks into one column.
