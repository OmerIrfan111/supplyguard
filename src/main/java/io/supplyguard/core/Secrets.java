package io.supplyguard.core;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The SupplyGuard secrets taken from the environment. Immutable; its text form shows names only.
 *
 * @param values secret values by variable name
 */
public record Secrets(Map<String, String> values) {
    /** Prefix shared by every SupplyGuard variable. */
    public static final String PREFIX = "SUPPLYGUARD_";

    /** Token used to call GitHub. */
    public static final String GITHUB_TOKEN = PREFIX + "GITHUB_TOKEN";

    /** Shared secret that signs webhooks. */
    public static final String WEBHOOK_SECRET = PREFIX + "WEBHOOK_SECRET";

    /** Optional key that raises the NVD rate limit. */
    public static final String NVD_API_KEY = PREFIX + "NVD_API_KEY";

    /** Key for the Gemini model. */
    public static final String GEMINI_API_KEY = PREFIX + "GEMINI_API_KEY";

    /** Slack incoming webhook address. */
    public static final String SLACK_WEBHOOK_URL = PREFIX + "SLACK_WEBHOOK_URL";

    /**
     * Copies the values.
     *
     * @param values secret values by variable name
     * @requires values, its keys and its values are not null
     * @ensures later changes to values do not affect this object
     */
    public Secrets {
        values = Map.copyOf(values);
    }

    /**
     * Lists every variable SupplyGuard reads.
     *
     * @return the variable names in a fixed order
     * @requires true
     * @ensures the result cannot be modified
     */
    public static List<String> names() {
        return List.of(
                GITHUB_TOKEN, WEBHOOK_SECRET, NVD_API_KEY, GEMINI_API_KEY, SLACK_WEBHOOK_URL);
    }

    /**
     * Reads the secrets from an environment.
     *
     * @param env environment variables by name
     * @param required names that must be present and not blank
     * @return the non-blank SupplyGuard variables of env
     * @throws ConfigException if a required variable is missing or blank; the message names all
     *     such variables
     * @requires env and required are not null
     * @ensures env is not modified
     */
    public static Secrets load(Map<String, String> env, Collection<String> required) {
        Map<String, String> found =
                env.entrySet().stream()
                        .filter(e -> e.getKey().startsWith(PREFIX) && !e.getValue().isBlank())
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        List<String> missing =
                required.stream().filter(n -> !found.containsKey(n)).sorted().toList();
        if (!missing.isEmpty()) {
            throw new ConfigException(
                    "Set these environment variables: " + String.join(", ", missing));
        }
        return new Secrets(found);
    }

    /**
     * Looks up one secret.
     *
     * @param name variable name
     * @return the value, or empty if the variable was not set
     * @requires name is not null
     * @ensures nothing is mutated
     */
    public Optional<String> get(String name) {
        return Optional.ofNullable(values.get(name));
    }

    /**
     * Describes the object without revealing secrets.
     *
     * @return the variable names only
     * @requires true
     * @ensures the result contains no secret value
     */
    @Override
    public String toString() {
        return "Secrets" + values.keySet().stream().sorted().toList();
    }
}
