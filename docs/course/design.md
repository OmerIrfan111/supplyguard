# Design note (draft: the team should review and edit this)

## Why the design was modelled first
SupplyGuard acts on repositories without a person starting it. Mistakes such as a
duplicate pull request or an unwanted change are visible to others, so the rules
(never merge, only the policy chooses actions, no duplicate action) were fixed in
diagrams and specifications before any code that acts was written.

## Chosen architecture
One Java service with one SQLite file. Event sources put records on a durable
queue; worker threads analyse each record, ask the policy for commands, execute
them and write an audit row. External systems sit behind interfaces so tests use
mocks. See `../uml/components.md`.

## Rejected alternative: separate services with a message broker
Intake, analysis and actions could be separate processes joined by a broker such
as RabbitMQ. Rejected because it adds a server to install and run on an 8 GB PC,
makes the crash-recovery and duplicate rules harder to test, and the expected load
(a few repositories) does not need it. A queue inside SQLite keeps events after a
crash (NFR-2) with no extra server.

## Language
The SRS (version 1.0) says Python. The project brief asks for Javadoc contracts
and Java concurrency tools, so the service is written in Java 21.
