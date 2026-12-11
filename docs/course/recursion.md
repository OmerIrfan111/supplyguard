# Recursion (draft: the team should review and edit this)

## Dependency path search: `DependencyGraph.findPath`
- **Problem:** find a chain from a direct dependency to a package that matches a test.
- **Subproblem:** the same search starting from one child, with the visited set shared.
- **Helper parameters:** the visited set and the current path are passed down, because the
  top-level question (a predicate) has no place to keep them.
- **Base cases:** the vertex matches (success); the vertex was visited (skipped before the
  call); it has no unvisited children (fail and remove it from the path).
- **Termination:** every call marks one new vertex visited and only recurses into vertices
  not yet visited. The graph is finite, so the count of unvisited vertices strictly
  decreases and the recursion ends. Cycles therefore cannot loop.
- **Depth limit:** a chain of more than 1000 vertices raises `GraphTooDeepException`
  instead of overflowing the stack (test with a chain of 5000).
- **Common mistakes avoided:** marking visited after the recursive call (loops on cycles),
  forgetting to pop the path on failure, and recursing on a shared mutable list without
  copying the final answer.

## Nested requirement files: `RequirementsParser`
- **Subproblem:** the dependencies of one included file.
- **Base case:** a file with no include lines, or a file already finished.
- **Termination:** a file already on the current include chain raises a cycle error;
  otherwise each call goes one level deeper into a finite set of files, and a depth over 20
  is refused. A file included twice by different parents is not a cycle and is read once.
- **Safety:** includes that are absolute, contain a drive or URL, or leave the repository
  are rejected, because the file content is untrusted.

## Tests
Empty graph, direct, transitive, diamond, cycle, unreachable node, chains of 999 and 5000;
include chains of 20 and 21 files, self-include and two-file cycle.
