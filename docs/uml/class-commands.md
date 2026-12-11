# Class diagram: command hierarchy

There is no merge or push command (NFR-3).

```mermaid
classDiagram
  class Command {
    <<sealed interface>>
    +findingId() String
    +type() ActionType
    +actionKey() String
  }
  class OpenFixPr { findingId }
  class OpenTicket { findingId }
  class SendAlert { findingId; channel: Channel }
  class WriteLog { findingId }
  Command <|.. OpenFixPr
  Command <|.. OpenTicket
  Command <|.. SendAlert
  Command <|.. WriteLog
```
