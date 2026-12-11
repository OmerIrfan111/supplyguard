# Class diagram: core entities

All are immutable records in `io.supplyguard.core`, except where noted.

```mermaid
classDiagram
  class TelemetryRecord { id; type: EventType; repo; attributes; receivedAt }
  class EventLog { eventId; time; message; details }
  class Dependency { ecosystem: Ecosystem; name; version; direct; parent }
  class Advisory { id; aliases; packageName; affectedRanges; fixedVersions; vulnerableFunctions; cvss; label; summary; updated }
  class Finding { id; repo; advisoryId; reachability: Reachability; severity: Severity; cvss; fixedVersion }
  class Evidence { file; line }
  class Decision { findingId; ruleLines; policyHash }
  class ActionResult { outcome: Outcome; url; detail }
  class AuditRecord { time; eventId; repo; findingId; inputJson; policyHash; ruleLines; llmProposal; action: ActionType; outcome: Outcome; detail }
  class Command { <<sealed interface>> }

  Finding --> Dependency
  Finding "1" --> "*" Evidence
  Finding ..> Advisory : advisoryId
  Decision "1" --> "1..*" Command
  Decision ..> Finding : findingId
  ActionResult --> Command
  AuditRecord ..> Finding : findingId
  EventLog ..> TelemetryRecord : eventId
```
