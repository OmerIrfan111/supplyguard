# Version control: SVN compared with Git

We use Git with GitHub. This note compares it with Subversion (SVN), the main centralized
alternative, and explains why Git suits a three-person team building in parallel phases.

| Question | SVN (centralized) | Git (distributed) |
| --- | --- | --- |
| Where is the history? | Only on the central server | Every clone has the full history |
| Commit without the network? | No: a commit goes straight to the server | Yes: commit locally, push later |
| What is a commit id? | A global revision number (r1234) | A SHA-1 hash of the content and its parents |
| Branches | A copy of a directory (`/branches/x`); cheap on the server but heavy to work with | A movable pointer to a commit; created and switched in milliseconds |
| Merging | Tracked with `svn:mergeinfo`; historically painful | Three-way merge from the common ancestor; routine |
| Partial checkout | Yes: check out one subdirectory | Whole repository (sparse checkout exists but is rarer) |
| Locking binary files | Built in (`svn lock`) | Not built in (Git LFS adds it) |
| Access control | Per path on the server | Per repository (plus branch protection on GitHub) |
| Review workflow | Usually outside the tool | Pull requests on the hosting service |

## What this meant for SupplyGuard

- **Feature branches per phase.** We kept a branch per phase (`feature/phase-N-...`). In Git that
  costs nothing; phases 1 to 4 were even stacked on each other while earlier pull requests waited.
  In SVN each branch is a server-side copy, and switching and merging them back is slower and
  riskier, so teams tend to branch less.
- **Test-first visible in history.** Committing the failing tests locally, then the code, gives two
  atomic commits per phase. With SVN every commit is immediately public, which discourages
  committing a red test suite.
- **Pull requests and CI.** GitHub runs the full build on Linux and Windows, CodeQL and a secret
  scan on every pull request before it can be merged. That workflow is built on Git branches.
- **Working offline.** Members could keep working and committing without a connection and push
  later.
- **Where SVN would be better:** if we stored large binary assets that must not be edited by two
  people at once (locking), or needed per-folder permissions. We do not.

## Commands we used and their SVN counterparts

| Task | Git | SVN |
| --- | --- | --- |
| Get the code | `git clone URL` | `svn checkout URL` |
| New branch | `git checkout -b feature/x` | `svn copy trunk branches/x` |
| Record work | `git commit` (local) then `git push` | `svn commit` (server) |
| Update | `git pull` | `svn update` |
| Who changed this line | `git blame` | `svn blame` |
| History graph | `git log --graph` | `svn log` (no graph of merges) |
