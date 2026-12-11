# Code review checklist

- **Naming:** names say what a thing is or does; no unexplained abbreviations.
- **Duplication:** the same logic does not appear twice.
- **Magic numbers:** literals with meaning are named constants or configuration.
- **Failing fast:** bad external input raises an exception at the boundary, with a
  useful message; assertions check internal invariants only and have no side effects.
- **Contracts:** public methods have @param, @return, @throws, @requires and
  @ensures, and the code does what they say. Specs state what, not how.
- **Immutability:** data objects copy mutable inputs and never expose internals.
- **ADTs:** AF, rep invariant, rep exposure and thread safety are documented;
  checkRep is asserted at the start and end of public methods.
- **Tests:** written first, tagged blackbox or whitebox, partitions and boundaries
  listed, no real network calls, requirement ID in the test name.
- **Safety:** no secrets in code or logs; repository, advisory and model text is
  treated as untrusted; nothing can merge or push to the default branch.
