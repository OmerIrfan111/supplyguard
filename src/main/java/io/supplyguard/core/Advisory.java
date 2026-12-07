package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record Advisory(String id, Set<String> aliases, Ecosystem ecosystem, String packageName, List<String> affectedRanges, List<String> fixedVersions, Set<String> vulnerableFunctions, OptionalDouble cvss, Optional<Severity> label, String summary, Instant updated) {}
