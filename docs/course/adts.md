# Abstract data types (draft: the team should review and edit this)

An abstract data type is defined by its operations, not by how it stores data. Clients use
only the operations, so the representation can change without breaking them.

| ADT | Creators | Producers | Observers | Mutators |
| --- | --- | --- | --- | --- |
| Version | parse | | ecosystem, release, compareTo, equals, toString | none |
| VersionRange | parse | | contains, ecosystem, toString | none |
| DependencyGraph | constructor | | nodes, roots, children, size, findPath | add, link |
| RepoState | constructor | snapshot | name, inventory, openFindings, lastAnalysedSha | setInventory, openFinding, closeFinding, recordAnalysed |
| RepoGrid | constructor | snapshot | names, contains, size | register, setInventory, openFinding, closeFinding, recordAnalysed |
| EventQueue | constructor | claim (produces a Lease) | count, knows | enqueue, claim, renew, complete, fail |
| ActionLedger | constructor | | state, url, unfinished | tryRecord, markDone |
| AuditStore | constructor | | get, list | append (append-only) |

Each class documents its abstraction function (AF), representation invariant (RI), safety
from rep exposure and thread safety in its Javadoc, and calls `assert checkRep()` at the start
and end of every public method (end only in constructors; `quality/CheckRepTest` enforces it for
`adt/`). Static methods such as `parse` have no object to check; the constructor they call checks it.

Why each hides its representation:
- Version, VersionRange: PyPI and npm order versions differently; callers just compare.
- DependencyGraph: the key scheme and edge maps may change; callers get lists and paths.
- RepoState, RepoGrid: callers cannot corrupt the invariant (a finding for a package that is
  not in the inventory) because they only use the operations.
- EventQueue, ActionLedger, AuditStore: the representation is rows in SQLite; the invariant is
  checked with queries. The audit table refuses UPDATE and DELETE with triggers.

An invariant replacing a precondition: an invalid VersionRange (lower bound above upper bound)
cannot be built, so `contains` needs no precondition about validity.
