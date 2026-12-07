package io.supplyguard.llm;

import io.supplyguard.core.*;
import java.time.Instant;
import java.util.*;
public record Assessment(Reachability reachability, Optional<Evidence> evidence, Set<ActionType> proposedActions, String explanation) {}
