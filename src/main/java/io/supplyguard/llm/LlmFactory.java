package io.supplyguard.llm;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.Secrets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Builds the model client from the settings, so switching provider is a configuration change only
 * (NFR-8, T6.9).
 */
public final class LlmFactory {
    /** Model used for gemini when the settings name none. */
    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";

    /** Model used for ollama when the settings name none. */
    public static final String DEFAULT_OLLAMA_MODEL = "llama3.2";

    private LlmFactory() {}

    /**
     * Builds the guarded client.
     *
     * @param settings the llm section of the settings; its model applies to the primary provider
     * @param secrets holds the Gemini key when gemini is used
     * @param transport sends HTTP requests
     * @param clock source of the day for the budget
     * @return the primary client, with the fallback when it differs from the primary
     * @throws ConfigException if a provider is unknown or gemini is used without a key
     * @requires no argument is null
     * @ensures nothing is sent until the client is used
     */
    public static GuardedLlmClient create(
            AppConfig.Llm settings, Secrets secrets, HttpTransport transport, Clock clock) {
        LlmClient primary = client(settings.provider(), settings.model(), secrets, transport);
        String fb = settings.fallback();
        Optional<LlmClient> fallback =
                fb.isBlank() || fb.equals(settings.provider())
                        ? Optional.empty()
                        : Optional.of(client(fb, "", secrets, transport));
        return new GuardedLlmClient(
                primary,
                fallback,
                Math.max(1, settings.dailyBudget()),
                Duration.ofSeconds(Math.max(1, settings.timeoutSeconds())),
                clock);
    }

    private static LlmClient client(
            String provider, String model, Secrets secrets, HttpTransport transport) {
        return switch (provider) {
            case "mock" -> new MockLlmClient();
            case "gemini" -> {
                String key =
                        secrets.get(Secrets.GEMINI_API_KEY)
                                .orElseThrow(
                                        () ->
                                                new ConfigException(
                                                        "Set "
                                                                + Secrets.GEMINI_API_KEY
                                                                + " to use gemini"));
                yield new GeminiClient(
                        transport, key, model.isBlank() ? DEFAULT_GEMINI_MODEL : model);
            }
            case "ollama" ->
                    new OllamaClient(
                            transport,
                            OllamaClient.DEFAULT_URL,
                            model.isBlank() ? DEFAULT_OLLAMA_MODEL : model);
            default -> throw new ConfigException("llm provider must be gemini, ollama or mock");
        };
    }
}
