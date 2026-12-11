package io.supplyguard.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.Checks;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Asks Google Gemini through its {@code generateContent} endpoint. The key travels in the {@code
 * x-goog-api-key} header, never in the address, so it cannot leak through a logged URL. Immutable
 * and safe for many threads if the transport is.
 */
public final class GeminiClient implements LlmClient {
    private static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpTransport transport;
    private final String apiKey;
    private final URI endpoint;

    /**
     * Creates the client.
     *
     * @param transport sends requests
     * @param apiKey the Gemini key; never logged
     * @param model model identifier, such as gemini-3.5-flash-lite
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if apiKey is blank or model has characters other than
     *     letters, digits, dot, dash and underscore
     * @requires true
     * @ensures nothing is sent until assess is called
     */
    public GeminiClient(HttpTransport transport, String apiKey, String model) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.apiKey = Checks.text(apiKey, "apiKey");
        if (!MODEL.matcher(model).matches()) {
            throw new IllegalArgumentException("Invalid model name");
        }
        this.endpoint = URI.create(BASE + model + ":generateContent");
    }

    /**
     * Asks the model.
     *
     * @param request the finding and code
     * @return the parsed assessment
     * @throws RateLimitedException on status 429
     * @throws LlmFormatException if the reply breaks the schema
     * @throws ServiceException on any other failure
     * @requires request is not null
     * @ensures the key is sent only in a header
     */
    @Override
    public Assessment assess(AssessmentRequest request) {
        Map<String, Object> body =
                Map.of(
                        "systemInstruction",
                                Map.of("parts", List.of(Map.of("text", Prompts.SYSTEM))),
                        "contents",
                                List.of(
                                        Map.of(
                                                "role",
                                                "user",
                                                "parts",
                                                List.of(Map.of("text", Prompts.user(request))))),
                        "generationConfig",
                                Map.of("responseMimeType", "application/json", "temperature", 0));
        HttpTransport.Response response;
        try {
            response =
                    transport.send(
                            new HttpTransport.Request(
                                    "POST",
                                    endpoint,
                                    Map.of(
                                            "x-goog-api-key",
                                            apiKey,
                                            "Content-Type",
                                            "application/json"),
                                    Optional.of(JSON.writeValueAsString(body))));
        } catch (JsonProcessingException e) {
            throw new ServiceException("Cannot encode the Gemini request", e);
        }
        if (response.status() == 429) {
            throw RateLimitedException.from("Gemini rate limit reached", response, Instant.now());
        }
        if (!response.ok()) {
            throw new ServiceException("Gemini returned status " + response.status(), null);
        }
        JsonNode text;
        try {
            text = JSON.readTree(response.body()).at("/candidates/0/content/parts/0/text");
        } catch (JsonProcessingException e) {
            throw new LlmFormatException("Gemini returned invalid JSON");
        }
        if (!text.isTextual()) {
            throw new LlmFormatException("Gemini returned no text");
        }
        return AssessmentParser.parse(text.asText());
    }

    /**
     * Describes the client without its key.
     *
     * @return the endpoint only
     * @requires true
     * @ensures the result contains no secret
     */
    @Override
    public String toString() {
        return "GeminiClient[" + endpoint + "]";
    }
}
