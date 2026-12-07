package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record Decision(String findingId, List<Command> commands, List<Integer> ruleLines, String policyHash) {}
