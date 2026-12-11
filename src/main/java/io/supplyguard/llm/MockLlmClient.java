package io.supplyguard.llm;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * A deterministic stand-in for a model, used by tests, the simulator and the "mock" provider. It
 * reports REACHABLE when a line contains a vulnerable function followed by "(", otherwise UNKNOWN.
 * Stateless, so safe for many threads.
 */
public final class MockLlmClient implements LlmClient {
    /**
     * Creates the mock.
     *
     * @requires true
     * @ensures the mock calls no service
     */
    public MockLlmClient() {
        // stateless
    }

    /**
     * Gives a deterministic opinion.
     *
     * @param request the finding and code
     * @return REACHABLE citing the first matching line, otherwise UNKNOWN
     * @requires request is not null
     * @ensures the same request always gives the same answer
     */
    @Override
    public Assessment assess(AssessmentRequest request) {
        for (var file : new TreeMap<>(request.snippets()).entrySet()) {
            String[] lines = file.getValue().split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                for (String f : new TreeSet<>(request.vulnerableFunctions())) {
                    if (Pattern.compile("\\b" + Pattern.quote(f) + "\\s*\\(")
                            .matcher(lines[i])
                            .find()) {
                        return new Assessment(
                                Reachability.REACHABLE,
                                Optional.of(new Evidence(file.getKey(), i + 1)),
                                Set.of(ActionType.OPEN_FIX_PR, ActionType.OPEN_TICKET),
                                "Mock: line " + (i + 1) + " calls " + f);
                    }
                }
            }
        }
        return new Assessment(
                Reachability.UNKNOWN,
                Optional.empty(),
                Set.of(ActionType.WRITE_LOG),
                "Mock: no call found");
    }
}
