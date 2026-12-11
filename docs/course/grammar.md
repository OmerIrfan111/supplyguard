# The policy grammar

The grammar is in [src/main/antlr4/io/supplyguard/policy/Policy.g4](../../src/main/antlr4/io/supplyguard/policy/Policy.g4).
ANTLR 4.13.2 turns it into a lexer and a parser during the Maven `generate-sources`
phase. The tool and the runtime use the same version property, `antlr.version`, and the
plugin runs with `treatWarningsAsErrors`, so a grammar that ANTLR warns about fails the build.

## Terminals

Terminals are the tokens the lexer produces. Each is matched by a regular expression.

| Token | Matches | Meaning |
| --- | --- | --- |
| `IF`, `THEN`, `CONTINUE` | the words themselves | rule structure |
| `AND`, `OR`, `NOT` | the words themselves | logical operators |
| `PR`, `TICKET`, `ALERT`, `LOG` | `pr`, `ticket`, `alert`, `log` | actions |
| `SEVERITY` | `LOW`, `MEDIUM`, `HIGH`, `CRITICAL` | severity literal |
| `BOOL` | `true`, `false` | truth literal |
| `UNKNOWN` | `unknown` | reachability not known |
| `COMPARE` | `==` `!=` `>=` `<=` `>` `<` | comparison operator |
| `NUMBER` | `[0-9]+ ('.' [0-9]+)?` | score literal |
| `STRING` | `"` then any characters except a quote or line break, then `"` | text literal |
| `IDENT` | `[a-zA-Z_] [a-zA-Z0-9_]*` | field or channel name |
| `'('` `')'` `','` | themselves | grouping and lists |
| `COMMENT`, `WS` | `#` to end of line; spaces, tabs, line breaks | skipped |

Keywords are listed before `IDENT`, so `pr` is the action and not a name. When two
rules match the same text, ANTLR picks the one defined first.

## Nonterminals

| Nonterminal | Production |
| --- | --- |
| `policy` | `policyRule* EOF` |
| `policyRule` | `IF expr THEN action (',' action)* CONTINUE?` |
| `expr` | `NOT expr` \| `expr AND expr` \| `expr OR expr` \| `'(' expr ')'` \| `IDENT COMPARE literal` |
| `literal` | `SEVERITY` \| `BOOL` \| `UNKNOWN` \| `NUMBER` \| `STRING` |
| `action` | `PR` \| `TICKET` \| `ALERT '(' IDENT ')'` \| `LOG` |

The grammar uses these operators: `*` (zero or more), `?` (optional), `|` (alternatives),
and grouping with parentheses.

## Precedence and associativity

`expr` is left-recursive. ANTLR 4 rewrites it into a loop and gives earlier alternatives
higher precedence. So `NOT` binds tightest, then `AND`, then `OR`, and the binary
operators group from the left. The test `t43_notBindsTighterThanAndWhichBindsTighterThanOr`
checks this. The generated parser prints this tree for the rule from that test:

```
IF NOT direct == true OR fix_available == true AND cvss > 5 THEN log

(policy (policyRule IF
  (expr (expr NOT (expr direct == (literal true)))
        OR
        (expr (expr fix_available == (literal true)) AND (expr cvss > (literal 5))))
  THEN (action log)) <EOF>)
```

## Parse tree of the SRS example rule

The generated parser's `toStringTree` printed this tree. Only the line breaks were added.

```
IF severity >= HIGH AND reachable == true THEN pr, alert(slack)

(policy
  (policyRule IF
    (expr (expr severity >= (literal HIGH))
          AND
          (expr reachable == (literal true)))
    THEN (action pr) , (action alert ( slack )))
  <EOF>)
```

Drawn as a tree:

```
policy
├── policyRule
│   ├── IF
│   ├── expr  (andExpr)
│   │   ├── expr (compareExpr): severity  >=  literal(HIGH)
│   │   ├── AND
│   │   └── expr (compareExpr): reachable ==  literal(true)
│   ├── THEN
│   ├── action (prAction): pr
│   ├── ,
│   └── action (alertAction): alert ( slack )
└── <EOF>
```

## From parse tree to syntax tree

The parse tree keeps every token, including `IF`, `THEN`, commas and parentheses.
`AstBuilder`, an ANTLR **visitor**, turns it into the much smaller syntax tree:

```
Rule(line 1, condition = And(Compare(severity, >=, HIGH), Compare(reachable, ==, true)),
     actions = [pr, alert(slack)], continue = false)
```

A visitor suits this job because each node returns a value built from its children's values.
`ChannelCollector`, an ANTLR **listener**, walks the same parse tree and only notes the
channel of each `alertAction`. A listener suits this because it reacts to one kind of node
and returns nothing.

Only the policy package uses the generated classes. The public API (`PolicyCompiler`,
`ParseResult`, `Policy`, `Rule`, `Expr`, `PolicyError`) contains no ANTLR type.

## Errors

The default ANTLR listeners print to the console. They are removed from both the lexer and
the parser. A collecting listener turns each problem into a `PolicyError(line, column, message)`.
ANTLR recovers and keeps parsing, so one run reports errors on several lines (test `t44`).
Meaning checks (unknown field, wrong literal type, wrong operator, unknown channel) run only
on text without syntax errors, because they need a complete tree.

Policy text is untrusted, so the compiler enforces limits before it parses anything:

| Limit | Value | Why |
| --- | --- | --- |
| text length | 100 000 characters | bounds work and memory |
| parenthesis depth | 200 | the parser and the tree recursion are recursive |
| AND/OR/NOT per rule | 500 | the same, for long chains |

Inputs over a limit get one clear error instead of a stack overflow (test
`grammar_nestingHasADocumentedLimit`).
