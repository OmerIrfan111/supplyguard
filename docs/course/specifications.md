# Specifications (draft: the team should review and edit this)

A specification is the contract between a method and its caller: what the caller
must guarantee (@requires) and what the method then guarantees (@return, @throws,
@ensures). Examples below are from this code.

## Declarative and operational
- **Operational** describes steps: "loop over the known secrets and replace each,
  then apply a regular expression."
- **Declarative** describes the result. `Redactor.redact`: "the result contains no
  known secret value; nothing is mutated."

We use declarative specs, so the implementation can change (for example to one
combined pattern) without changing any caller.

## Stronger and weaker
A spec is stronger if its precondition is no stricter and its postcondition is no
looser.
- `Command.actionKey` first required identifiers without a colon. The key is unique
  for any identifier, so the precondition was removed. The new spec is stronger:
  every old caller is still correct and more callers are allowed.
- `AdvisorySource.query` returns advisories for the package names "whether or not
  the version is affected". A promise to return only affected versions would be
  stronger, but every source would then have to compare versions. We chose the
  weaker spec and let the matcher compare.

## Deterministic and underdetermined
- **Deterministic:** one allowed result per input. `TestResult.passed` is "true
  exactly when the command finished in time with status 0".
- **Underdetermined:** several results are allowed. `AdvisorySource.fetchChanges`
  returns advisories "in no particular order"; `Command.actionKey` promises equal
  keys for equal commands but not the key's text.

Underdetermined does not mean random: an implementation may always answer the same
way. Callers must not rely on the part left open, and neither should tests of the
interface.

## Preconditions or exceptions
Data from outside (configuration, advisories, model answers) is checked and
rejected with exceptions, which are part of the spec. `@requires` is used only for
what our own code can guarantee, such as arguments not being null.
