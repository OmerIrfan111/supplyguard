// SupplyGuard policy language (DSL-1 to DSL-4).
// Rules run top to bottom; the first match wins unless it ends in CONTINUE.
grammar Policy;

policy     : policyRule* EOF ;
policyRule : IF expr THEN action (',' action)* CONTINUE? ;

// Earlier alternatives bind tighter: NOT, then AND, then OR.
expr
    : NOT expr                         # notExpr
    | expr AND expr                    # andExpr
    | expr OR expr                     # orExpr
    | '(' expr ')'                     # parenExpr
    | field=IDENT op=COMPARE literal   # compareExpr
    ;

literal : SEVERITY | BOOL | UNKNOWN | NUMBER | STRING ;

action
    : PR                               # prAction
    | TICKET                           # ticketAction
    | ALERT '(' channel=IDENT ')'      # alertAction
    | LOG                              # logAction
    ;

IF       : 'IF' ;
THEN     : 'THEN' ;
AND      : 'AND' ;
OR       : 'OR' ;
NOT      : 'NOT' ;
CONTINUE : 'CONTINUE' ;
PR       : 'pr' ;
TICKET   : 'ticket' ;
ALERT    : 'alert' ;
LOG      : 'log' ;
SEVERITY : 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL' ;
BOOL     : 'true' | 'false' ;
UNKNOWN  : 'unknown' ;
COMPARE  : '==' | '!=' | '>=' | '<=' | '>' | '<' ;
NUMBER   : [0-9]+ ('.' [0-9]+)? ;
STRING   : '"' ~["\r\n]* '"' ;
IDENT    : [a-zA-Z_] [a-zA-Z0-9_]* ;
COMMENT  : '#' ~[\r\n]* -> skip ;
WS       : [ \t\r\n]+ -> skip ;
