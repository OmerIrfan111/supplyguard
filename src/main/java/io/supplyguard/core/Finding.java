package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record Finding(String id, String repo, String advisoryId, Dependency dependency, Reachability reachability, Severity severity, OptionalDouble cvss, Optional<String> fixedVersion, List<Evidence> evidence) {}
