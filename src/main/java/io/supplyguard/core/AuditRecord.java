package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record AuditRecord(Instant time, String eventId, String repo, String findingId, String inputJson, String policyHash, List<Integer> ruleLines, Optional<String> llmProposal, ActionType action, Outcome outcome, String detail) {}
