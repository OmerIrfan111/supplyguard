package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record EventLog(String eventId, Instant time, String message, Map<String, String> details) {}
