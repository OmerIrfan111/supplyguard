package io.supplyguard.llm;

import java.time.Instant;
import java.util.*;
public record AssessmentRequest(String findingId, String packageName, String advisorySummary, Set<String> vulnerableFunctions, Map<String, String> snippets) {}
