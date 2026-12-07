package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record ActionResult(Command command, Outcome outcome, Optional<String> url, String detail) {}
