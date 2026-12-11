package io.supplyguard.core;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Sends one HTTP request. Every adapter that talks to an outside service goes through this, so
 * tests replace it with recorded responses and never touch the network (NFR-8).
 */
@FunctionalInterface
public interface HttpTransport {
    /**
     * An HTTP request.
     *
     * @param method GET, POST, PUT, PATCH or DELETE
     * @param uri the full address, HTTPS except for a local Ollama server
     * @param headers request headers; may contain secrets, so never log them
     * @param body the body, for POST
     */
    record Request(String method, URI uri, Map<String, String> headers, Optional<String> body) {
        private static final java.util.Set<String> METHODS =
                java.util.Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

        /**
         * Validates and copies.
         *
         * @param method GET, POST, PUT, PATCH or DELETE
         * @param uri the address
         * @param headers request headers
         * @param body the body
         * @throws NullPointerException if an argument is null
         * @throws IllegalArgumentException if method is not one of those
         * @requires true
         * @ensures headers() is an unmodifiable copy
         */
        public Request {
            if (!METHODS.contains(method)) {
                throw new IllegalArgumentException(
                        "method must be GET, POST, PUT, PATCH or DELETE");
            }
            Objects.requireNonNull(uri, "uri");
            headers = Map.copyOf(headers);
            Objects.requireNonNull(body, "body");
        }

        /**
         * Prints the request without headers or body, which may hold secrets. The path is left out
         * of chat webhook addresses, where the path itself is the secret.
         *
         * @return method and address
         * @requires true
         * @ensures the result contains no header value and no webhook path
         */
        @Override
        public String toString() {
            String path = "hooks.slack.com".equals(uri.getHost()) ? "/..." : uri.getPath();
            return method + " " + uri.getScheme() + "://" + uri.getHost() + path;
        }
    }

    /**
     * An HTTP response.
     *
     * @param status the status code
     * @param headers response headers, names in lower case
     * @param body the body as text
     */
    record Response(int status, Map<String, List<String>> headers, String body) {
        /**
         * Copies, lower-casing header names.
         *
         * @param status the status code
         * @param headers response headers
         * @param body the body
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures header names are lower case
         */
        public Response {
            Map<String, List<String>> lower = new java.util.HashMap<>();
            headers.forEach(
                    (k, v) -> {
                        if (k != null) {
                            lower.put(k.toLowerCase(Locale.ROOT), List.copyOf(v));
                        }
                    });
            headers = Map.copyOf(lower);
            Objects.requireNonNull(body, "body");
        }

        /**
         * Reads one header.
         *
         * @param name header name, any case
         * @return its first value, if present
         * @requires true
         * @ensures nothing is mutated
         */
        public Optional<String> header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null || values.isEmpty()
                    ? Optional.empty()
                    : Optional.of(values.get(0));
        }

        /**
         * Tells whether the status is 2xx.
         *
         * @return true for 200 to 299
         * @requires true
         * @ensures nothing is mutated
         */
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    /**
     * Sends a request and waits for the answer.
     *
     * @param request what to send
     * @return the response, whatever its status
     * @throws ServiceException if the connection fails or times out
     * @requires true
     * @ensures no header value is logged
     */
    Response send(Request request);
}
