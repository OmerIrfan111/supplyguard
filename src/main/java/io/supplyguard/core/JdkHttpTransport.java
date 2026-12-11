package io.supplyguard.core;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;

/**
 * {@link HttpTransport} over the JDK HTTP client. Follows no redirects, so a request can never be
 * sent somewhere other than where the adapter meant.
 *
 * <p>Thread safety: the JDK client is thread-safe; this class has no other state.
 */
public final class JdkHttpTransport implements HttpTransport {
    private static final int MAX_BODY_CHARS = 5_000_000;

    private final HttpClient client;
    private final Duration timeout;

    /**
     * Creates a transport.
     *
     * @param timeout the longest wait for one request
     * @throws NullPointerException if timeout is null
     * @requires timeout is positive
     * @ensures nothing is sent yet
     */
    public JdkHttpTransport(Duration timeout) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.client =
                HttpClient.newBuilder()
                        .connectTimeout(timeout)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
    }

    /**
     * Sends a request.
     *
     * @param request what to send
     * @return the response
     * @throws ServiceException if the connection fails, times out, or the body is too large
     * @requires true
     * @ensures no header value appears in an exception message
     */
    @Override
    public Response send(Request request) {
        HttpRequest.Builder b = HttpRequest.newBuilder(request.uri()).timeout(timeout);
        request.headers().forEach(b::header);
        b.method(
                request.method(),
                request.body()
                        .map(HttpRequest.BodyPublishers::ofString)
                        .orElse(HttpRequest.BodyPublishers.noBody()));
        try {
            HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
            String body = r.body() == null ? "" : r.body();
            if (body.length() > MAX_BODY_CHARS) {
                throw new ServiceException("Response too large from " + request, null);
            }
            return new Response(r.statusCode(), r.headers().map(), body);
        } catch (IOException e) {
            throw new ServiceException(
                    "Request failed: " + request + " (" + e.getClass().getSimpleName() + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("Interrupted: " + request, e);
        }
    }
}
