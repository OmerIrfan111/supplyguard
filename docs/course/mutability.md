# Mutability (draft: the team should review and edit this)

Immutable by design: all records in `core` (copies of inputs, unmodifiable outputs), Version,
VersionRange, RepoSnapshot, Lease.

Mutable on purpose, with a contract:
- DependencyGraph: built with `add` and `link`; every method is synchronized; returns copies.
- RepoState: changed only through its operations; confined to RepoGrid, which holds a lock and
  never returns it (callers get RepoSnapshot copies).
- RepoGrid: the shared map of repositories, guarded by one fair lock.
- EventQueue, ActionLedger, AuditStore: state lives in SQLite; changed only through their
  operations under the database lock; AuditStore is append-only.

Aliasing risk: `AliasingTest` shows a holder that returns its own list (the caller can empty
it) and then RepoState, which returns copies, so the same attempt fails.
