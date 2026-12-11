# Design

The visual system of the read-only dashboard (`src/main/resources/dashboard/`). Strategy and
audience are in [PRODUCT.md](PRODUCT.md).

## Visual theme

A well-kept ledger on cool paper. Scene: a grader watching a live demonstration projected in a
lit lab, so the theme is light with strong text contrast. Color strategy: **restrained**. One
deep teal ink accent marks live state, selection and focus. Warm severity colors appear only on
severity tags and failures.

## Color (OKLCH)

| Token | Value | Use |
| --- | --- | --- |
| `--paper` | `oklch(0.972 0.006 200)` | page |
| `--surface` | `oklch(0.992 0.003 200)` | tables, repository blocks, top bar |
| `--band` | `oklch(0.948 0.009 200)` | pipeline strip, hover |
| `--line` / `--line-soft` | `oklch(0.875 0.01 200)` / `oklch(0.92 0.008 200)` | borders, row rules |
| `--ink` / `--ink-2` / `--ink-3` | `oklch(0.25 …)` / `0.42` / `0.5` | text, secondary text, captions |
| `--accent` / `--accent-soft` | `oklch(0.45 0.075 200)` / `oklch(0.93 0.03 200)` | selection, chips, new rows |
| `--crit`, `--high`, `--med`, `--low` | hues 27, 50, 85, 240 | severity text and border, each with a pale `-bg` |
| `--ok` | `oklch(0.46 0.1 158)` | live dot, "Done" outcome |

Neutrals are tinted toward the accent hue. Pure black and pure white are never used.

## Typography

Native system fonts only, because the dashboard must work offline and download nothing.
- UI: `"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif`. Body 15px.
- Data (hashes, ids, versions, counts): `"Cascadia Mono", "SF Mono", ui-monospace, Consolas`.
  Counts use tabular figures.
- Scale: 11 (captions, uppercase, spaced), 12, 13, 14, 15, 16 (section titles), 28 (pipeline counts).

## Components

- **Pipeline strip**: one connected row (queue, then policy, then actions) on the band
  background, joined by thin arrows. A pulsing dot appears beside "In progress" only while
  something is leased.
- **Severity tag**: fixed width, uppercase, 1px border in the severity color on its pale tint.
- **Reachability mark**: a 10px circle. Filled means reachable, half-filled unknown, hollow not
  reachable. Always paired with a text label.
- **Chips**: rounded pills. Teal for actions carried out, neutral for "Logged only" or "Pending".
- **Segmented control**: the repository filter, with `aria-pressed` buttons.
- **Audit table**: sticky header. New rows flash teal briefly. Repeats are hidden by default and
  their count is shown.

## Motion

150 ms for hover color. 600 ms ease-out-quart for a count changing back from accent to ink.
1.6 s fade on new audit rows. Motion only marks a change of state. All of it is turned off
under `prefers-reduced-motion`.

## Layout

Top bar, then the full-width pipeline strip, then two columns: findings (flexible) and a 340px
side column (outcome matrix and legend). The audit trail is full width below. Under 1100px the
columns stack. Under 760px finding rows fold to two columns, and the strip scrolls sideways.
