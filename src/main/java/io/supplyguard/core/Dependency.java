package io.supplyguard.core;

import java.time.Instant;
import java.util.*;
public record Dependency(Ecosystem ecosystem, String name, String version, boolean direct, Optional<String> parent) {}
