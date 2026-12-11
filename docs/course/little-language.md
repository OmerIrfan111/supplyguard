# The policy language: a little language

## Why it exists

SupplyGuard decides by itself what to do about each vulnerable dependency: open a fix pull
request, open a ticket, send an alert, or only log it. Teams disagree about where those lines
fall. One team opens a pull request for every reachable HIGH; another wants only a ticket
until a person looks.

Hard-coding the choice in Java would mean a rebuild and a redeploy for every change. A
YAML table cannot express "HIGH and reachable, or CRITICAL and unknown" without inventing
its own mini-language inside strings. So we made the language explicit, with a grammar, a
parser and a checker.

This is the **code as data** idea: the decision procedure is a value (a syntax tree) that the
running service loads, checks, stores and swaps, while it keeps working.

## Syntax

```
# Comments start with #
IF <condition> THEN <action>[, <action>...] [CONTINUE]
```

Conditions compare one field with a constant, and combine comparisons with `NOT`, `AND`,
`OR` and parentheses.

| Field | Constants | Operators |
| --- | --- | --- |
| `severity` | `LOW` `MEDIUM` `HIGH` `CRITICAL` | all six (ordered LOW < CRITICAL) |
| `cvss` | a number from 0 to 10 | all six |
| `reachable` | `true` `false` `unknown` | `==` `!=` |
| `package` | a string | `==` `!=` |
| `ecosystem` | `"pypi"` or `"npm"` | `==` `!=` |
| `direct` | `true` `false` | `==` `!=` |
| `fix_available` | `true` `false` | `==` `!=` |

The actions are `pr`, `ticket`, `alert(github)`, `alert(slack)` and `log`. There is no
Telegram channel, because Telegram is blocked in Pakistan. The checker names it
specifically when someone tries.

The full grammar and the parse trees are in [grammar.md](grammar.md).

## Meaning

For one finding:

1. Rules run from top to bottom.
2. The first rule whose condition holds decides. If that rule ends in `CONTINUE`, the later
   rules are tried too, and their actions are added.
3. An action that was already chosen is not added again.
4. If no rule matches, the only action is `log`. Every finding is recorded somewhere.
5. A comparison with a missing value is false. A finding without a CVSS score matches
   neither `cvss >= 0` nor `cvss <= 10`.

The decision records which rule lines matched and the SHA-256 hash of the policy text.
That way the audit log shows exactly which version of which rule caused each action (DSL-4).

The shipped default, [policies/default.policy](../../policies/default.policy):

```
IF severity >= HIGH AND reachable == true THEN pr, alert(github), alert(slack)
IF severity == CRITICAL AND reachable == unknown THEN pr, alert(github), alert(slack)
IF severity == HIGH AND reachable == unknown THEN ticket
IF severity == MEDIUM AND reachable != false THEN ticket
IF severity >= LOW THEN log
```

`DefaultPolicyTest` checks all 12 severity and reachability pairs against it.

## Static checking

`supplyguard policy validate FILE` prints every problem as `file:line:column: message`.
It exits with 0 for a valid file, 1 for an invalid file, and 2 if the file cannot be read.
The checker rejects:

- syntax errors (missing `THEN`, `=>`, stray characters)
- unknown fields, with the list of known ones
- a constant of the wrong kind (`severity == true`, `cvss == HIGH`, `cvss > 11`)
- an ordering operator on a field that only has equality (`reachable >= true`)
- unknown channels, and Telegram
- a file with no rules

## Safe reloading

`PolicyHolder` keeps the active policy in an `AtomicReference`. Reloading compiles the new
text first. If it is invalid, the errors are returned and the old policy stays active.
Only valid text is stored (table `policy_versions`), so a restart also comes back with the
last valid policy (test `t47`). Readers never lock, and they see either the old or the new
policy, never a mixture.

## Design choices we rejected

- **Java `if` statements.** Every policy change would need a release.
- **A general scripting language (JavaScript or Groovy).** Too powerful for untrusted
  policy files: it could loop forever, read files or open sockets. Our language has no loops
  and no input or output, and its size is limited, so evaluating it always terminates quickly.
- **Rules as YAML lists.** No precedence and no error positions. The checker would end up
  parsing condition strings anyway.
