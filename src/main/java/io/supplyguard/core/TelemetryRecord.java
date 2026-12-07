package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record TelemetryRecord(String id, EventType type, String repo, Map<String, String> attributes, Instant receivedAt) {}
