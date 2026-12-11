package io.supplyguard.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.ServiceException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Asks a local Ollama server through {@code POST /api/chat} with {@code format: "json"}. Code is
 * sent to the server, so plain HTTP is allowed only to the local machine. Immutable and safe for
 * many threads if the transport is.
 */
public final class OllamaClient implements LlmClient {
    /** Where Ollama listens by default. */
    public static final URI DEFAULT_URL = URI.create("http://localhost:11434");

    private static final Set<String> LOCAL = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpTransport transport;
    private final URI endpoint;
    private final String model;

    /**
     * Creates the client.
     *
     * @param transport sends requests
     * @param base server address, such as http://localhost:11434
     * @param model model name, such as llama3.2
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if base is not HTTPS and not a local address, or model is
     *     blank
     * @requires true
     * @ensures nothing is sent until assess is called
     */
    public OllamaClient(HttpTransport transport, URI base, String model) {
        this.transport = Objects.requireNonNull(transport, "transport");
        String scheme = Objects.requireNonNull(base.getScheme(), "scheme").toLowerCase(Locale.ROOT);
        String host = base.getHost() == null ? "" : base.getHost().toLowerCase(Locale.ROOT);
        boolean ok = scheme.equals("https") || (scheme.equals("http") && LOCAL.contains(host));
        if (!ok) {
            throw new IllegalArgumentException("Ollama must be local or reached over HTTPS");
        }
        if (model.isBlank()) {
            throw new IllegalArgumentException("model must not be blank");
        }
        String root = base.toString().replaceAll("/+$", "");
        this.endpoint = URI.create(root + "/api/chat");
        this.model = model;
    }

    /**
     * Asks the model.
     *
     * @param request the finding and code
     * @return the parsed assessment
     * @throws LlmFormatException if the reply breaks the schema
     * @throws ServiceException on any other failure
     * @requires request is not null
     * @ensures only the configured server is contacted
     */
    @Override
    public Assessment assess(AssessmentRequest request) {
        Map<String, Object> body =
                Map.of(
                        "model",
                        model,
                        "stream",
                        false,
                        "format",
                        "json",
                        "options",
                        Map.of("temperature", 0),
                        "messages",
                        List.of(
                                Map.of("role", "system", "content", Prompts.SYSTEM),
                                Map.of("role", "user", "content", Prompts.user(request))));
        HttpTransport.Response response;
        try {
            response =
                    transport.send(
                            new HttpTransport.Request(
                                    "POST",
                                    endpoint,
                                    Map.of("Content-Type", "application/json"),
                                    Optional.of(JSON.writeValueAsString(body))));
        } catch (JsonProcessingException e) {
            throw new ServiceException("Cannot encode the Ollama request", e);
        }
        if (!response.ok()) {
            throw new ServiceException("Ollama returned status " + response.status(), null);
        }
        JsonNode text;
        try {
            text = JSON.readTree(response.body()).at("/message/content");
        } catch (JsonProcessingException e) {
            throw new LlmFormatException("Ollama returned invalid JSON");
        }
        if (!text.isTextual()) {
            throw new LlmFormatException("Ollama returned no message");
        }
        return AssessmentParser.parse(text.asText());
    }
}
