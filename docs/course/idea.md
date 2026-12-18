# Idea submission and brainstorming

Topic: SupplyGuard, domain Defense & Security (threat analysis pipeline).
Team: Omer Irfan (@OmerIrfan111), Musa Nadeem (@MusaNadeem), Ali Abdullah (@nowayitsme-eng).
Status: submitted.

- Date submitted: 27 October 2026.
- Brainstorming session: 27 October 2026. Attended: Omer Irfan, Musa Nadeem, Ali Abdullah.
- Problem: choose a Software Construction project, new or partly reused code, that uses the
  concepts of weeks 1 to 17, and document which concepts are covered, which are not, and why.
- Constraints we set: an agentic AI system for real-time problems that runs end to end with no
  human trigger; acts through tools and APIs (alerts, tickets, queries); free LLMs only; a team
  of three; Defence, Finance or EduTech at first, then Defence and security.
- How the options were found: an AI assistant (Claude) proposed three ideas from our constraints.
  - FinRule, a rule language for finance. Not chosen; we recorded no reason.
  - SentinelDoc, triage of uploaded security documents. Dropped because it depends on uploads,
    so it is only partly agentic.
  - SupplyGuard, a supply-chain security agent started by webhooks and advisory feeds.
- Decision: SupplyGuard. It acts without a human trigger, and its policy language gives the
  course's ANTLR grammar a real job. These reasons are from the assistant's proposal, which we
  accepted. We then wrote SRS 1.0 (`docs/SRS.pdf`).
- First plan: Python. Changed to Java 21 for the course's Javadoc, ADT and concurrency topics
  (`docs/srs-1.1-changes.md`, row C1).
- Note: SRS 1.0 is dated 27 November 2026 by mistake; it was written on 27 October. It is kept
  as submitted.
