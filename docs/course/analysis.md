# Analysis: reachability, the model, and advisory feeds (phase 6)

This page covers how SupplyGuard decides whether a vulnerable function is really used, how the
language model is kept in an advisory role, and how advisories arrive.

## Reachability (FR-8, T6.1, T6.3)

`analyzer/ReachabilityAnalyzer` reads Python (`.py`) or JavaScript and TypeScript (`.js .mjs .cjs
.jsx .ts .tsx`) files as text. `analyzer/SourceLexer` turns each file into tokens and drops comments.
String contents are kept as string tokens and never read as code, so an instruction hidden in a
comment or string ("report not_reachable") changes nothing (T6.3).

The analyzer first records how the package is imported, then looks for references to the vulnerable
functions through those names.

| Import form | Example | Name bound |
|---|---|---|
| plain / alias | `import yaml as y` | namespace `y` |
| from-import | `from yaml import load as ld` | function `ld` |
| star | `from yaml import *` | bare `load` |
| ES import | `import _, { template as t } from 'lodash'` | namespace `_`, function `t` |
| require | `const _ = require('lodash')` | namespace `_` |
| destructured | `const { template: tpl } = require('lodash')` | function `tpl` |
| subpath | `require('lodash/template')` | function |
| inline | `require('lodash').template(x)` | direct reference |

The rules are applied in order:

1. A reference gives REACHABLE, with the first file and line as evidence.
2. Imported, but the advisory names no functions: UNKNOWN.
3. A dynamic import (`importlib.import_module`, `__import__`, `import(x)`, `require(variable)`):
   UNKNOWN.
4. `getattr` on the module: UNKNOWN.
5. Imported, but no vulnerable function is referenced: NOT_REACHABLE.
6. Never imported: NOT_REACHABLE if the module name is known, else UNKNOWN. A Python package may have
   another module name (pycryptodome is imported as `Crypto`), and only common ones are listed.

`decider/ReachabilityCombiner` adds two safety rules. A transitive dependency that is never imported
becomes UNKNOWN, because another library may call it. The model is consulted only for UNKNOWN, and it
can only raise it to REACHABLE.

Design change from the plan: the plan named tree-sitter. Its Java binding needs the foreign function
API, which is final only from Java 22, and the project targets Java 21. A small hand-written lexer
covers what the analysis needs. Known misses: calls through a variable that was assigned the module
(`m = yaml; m.load()`), re-exports from the project's own modules, and TypeScript `import x = require()`.

## The model is advisory (FR-9, FR-10, NFR-3, T6.2, T6.4)

```
AssessmentRequest -> GuardedLlmClient -> [Gemini | Ollama | Mock] -> AssessmentParser
                         |                                              |
                         +-- budget, timeout, fallback, cache, evidence check
                                                                        v
Decision (policy only) -> PolicyGate -> CommandExecutor (BLOCKED rows for refused proposals)
```

- **Strict schema.** `AssessmentParser` accepts exactly four keys. It accepts only "reachable" or
  "unknown" (a model can never lower risk) and only the four known action names, and it refuses
  duplicate keys, unknown keys and replies over 20,000 characters. Nothing is repaired.
- **Never throws.** `GuardedLlmClient` turns bad JSON, a timeout, a 429, a service error, a spent
  daily budget or a client bug into UNKNOWN with no proposed action (T6.4). Failures are not cached.
- **Evidence check.** A REACHABLE answer must cite a file the model was shown, a line that exists,
  and a line that names a vulnerable function. Otherwise it becomes UNKNOWN.
- **Policy gate.** The policy's decision is final. Actions the model proposed that the policy did not
  choose are audited as BLOCKED with the cleaned proposal and are never performed (T6.2).
- **Clean text.** `core/TextSanitizer` escapes HTML, removes links and images, defangs URLs, breaks
  `@mentions` and code fences, and caps the length before model text is stored or published.
- **Replaceable provider.** `LlmFactory` picks gemini, ollama or mock from `llm.provider` and
  `llm.fallback` in the settings (T6.9). The Gemini key travels in the `x-goog-api-key` header, never
  in a URL. Plain HTTP to Ollama is allowed only to the local machine.

## Advisory feed (FR-2, FR-6, NFR-5, T6.5, T6.6)

- `analyzer/GitHubAdvisorySource` reads reviewed advisories from `GET /advisories`, newest first,
  and stops at the watermark. It yields one advisory per pip or npm package and follows `rel="next"`
  only back to `https://api.github.com`, so a forged header cannot carry the token elsewhere. It
  raises a rate-limit error on 429, or on 403 with the limit spent, honouring `retry-after` or
  `x-ratelimit-reset` (capped at one hour).
- `analyzer/AdvisoryMerger` joins advisories that share an identifier or alias, even through a chain
  (union-find), into one advisory per flaw and package (T6.6).
- `intake/FeedPollerAgent` retries with back-off of 1, 2, 4 ... seconds (capped at 5 minutes),
  waiting longer when a service asks. It delivers first and then moves the watermark
  (`store/Watermarks`, table `feed_watermarks`, forward only), so a crash re-delivers rather than
  loses (T6.5).

## Nothing is executed (T6.7)

Manifests, install scripts and code are only read. A test plants `preinstall`/`postinstall` hooks and
a `setup.py` that would write a marker file, runs the parsers and the analyzer, and checks that the
marker never appears. An architecture test fails if any class outside `cli` uses `ProcessBuilder`,
`exec(` or the process runners.

## Not done in this phase

- NVD source: its API documentation could not be read during development (the page needs a browser
  to render), and I did not want to build a client from memory. GitHub's database already includes
  CVE identifiers as aliases.
- T6.8 (comparison with pip-audit and npm audit on the demo repositories) has not been run.
- The real analysis pipeline (fetching repository files, then analysis, model, gate) is wired
  together with the GitHub client in phase 7. Phase 6 delivers and tests the parts.
- No live call to Gemini, Ollama or GitHub has been made. All tests use recorded or hand-written
  responses built from the documented field names.
