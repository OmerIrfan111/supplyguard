package io.supplyguard.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.supplyguard.core.ServiceException;
import io.supplyguard.store.Database;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A small read-only web dashboard over the database (FR-20): queue state, actions, findings and the
 * audit trail.
 *
 * <p>Security: it listens on the loopback interface only, answers GET only, serves a fixed list of
 * files from the jar (no file system paths, so no path traversal), and sends a strict Content
 * Security Policy. The page inserts all data as text, never as HTML, because repository names and
 * advisory facts are untrusted.
 *
 * <p>Thread safety: requests run on virtual threads; the only shared state is the database, which
 * serializes access with its own lock, and immutable fields.
 */
public final class DashboardServer implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DashboardServer.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CSP =
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:;"
                    + " connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    private static final Map<String, String[]> ASSETS =
            Map.of(
                    "/", new String[] {"index.html", "text/html; charset=utf-8"},
                    "/index.html", new String[] {"index.html", "text/html; charset=utf-8"},
                    "/app.css", new String[] {"app.css", "text/css; charset=utf-8"},
                    "/app.js", new String[] {"app.js", "text/javascript; charset=utf-8"},
                    "/favicon.svg", new String[] {"favicon.svg", "image/svg+xml"},
                    "/fonts/archivo.ttf", new String[] {"fonts/archivo.ttf", "font/ttf"},
                    "/fonts/OFL.txt", new String[] {"fonts/OFL.txt", "text/plain; charset=utf-8"});

    private final HttpServer server;
    private final ExecutorService executor;
    private final DashboardData data;

    private DashboardServer(HttpServer server, ExecutorService executor, DashboardData data) {
        this.server = server;
        this.executor = executor;
        this.data = data;
    }

    /**
     * Starts serving.
     *
     * @param db the database to read
     * @param address where to listen; port 0 picks a free port
     * @return the running server
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if address is not a loopback address
     * @throws ServiceException if the port cannot be opened
     * @requires db stays open while the server runs
     * @ensures the server answers on {@link #port} until {@link #close}
     */
    public static DashboardServer start(Database db, InetSocketAddress address) {
        Objects.requireNonNull(db, "db");
        Objects.requireNonNull(address, "address");
        if (address.getAddress() == null || !address.getAddress().isLoopbackAddress()) {
            throw new IllegalArgumentException(
                    "The dashboard listens on the loopback address only");
        }
        HttpServer http;
        try {
            http = HttpServer.create(address, 0);
        } catch (IOException e) {
            throw new ServiceException("Cannot open the dashboard port: " + e.getMessage(), e);
        }
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        DashboardServer server = new DashboardServer(http, executor, new DashboardData(db));
        http.createContext("/", server::handle);
        http.setExecutor(executor);
        http.start();
        return server;
    }

    /**
     * Tells the port in use.
     *
     * @return the port number
     * @requires the server is running
     * @ensures nothing is mutated
     */
    public int port() {
        return server.getAddress().getPort();
    }

    /**
     * Stops serving and ends the request threads.
     *
     * @requires true
     * @ensures the port is closed
     */
    @Override
    public void close() {
        server.stop(0);
        executor.close();
    }

    private void handle(HttpExchange exchange) {
        try (exchange) {
            Headers h = exchange.getResponseHeaders();
            h.set("Content-Security-Policy", CSP);
            h.set("X-Content-Type-Options", "nosniff");
            h.set("Referrer-Policy", "no-referrer");
            h.set(
                    "Cache-Control",
                    exchange.getRequestURI().getPath().startsWith("/fonts/")
                            ? "public, max-age=86400"
                            : "no-store");
            if (!"GET".equals(exchange.getRequestMethod())) {
                h.set("Allow", "GET");
                send(exchange, 405, "text/plain; charset=utf-8", bytes("Only GET is allowed"));
                return;
            }
            String path = exchange.getRequestURI().getPath();
            try {
                switch (path) {
                    case "/api/summary" -> json(exchange, data.summary());
                    case "/api/findings" -> json(exchange, data.findings());
                    case "/api/policy" -> json(exchange, data.policy());
                    case "/api/audit" -> json(exchange, data.audit(query(exchange)));
                    default -> asset(exchange, path);
                }
            } catch (IllegalArgumentException e) {
                send(exchange, 400, "text/plain; charset=utf-8", bytes(e.getMessage()));
            } catch (RuntimeException e) {
                LOG.warn("Dashboard request {} failed: {}", path, e.toString());
                send(exchange, 500, "text/plain; charset=utf-8", bytes("Internal error"));
            }
        } catch (IOException | UncheckedIOException e) {
            LOG.debug("Dashboard client went away: {}", e.toString());
        }
    }

    private static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> out = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key =
                    URLDecoder.decode(
                            eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String value =
                    eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            out.put(key, value);
        }
        return out;
    }

    private static void json(HttpExchange exchange, Object body) throws IOException {
        send(exchange, 200, "application/json; charset=utf-8", JSON.writeValueAsBytes(body));
    }

    private static void asset(HttpExchange exchange, String path) throws IOException {
        String[] asset = ASSETS.get(path);
        if (asset == null) {
            send(exchange, 404, "text/plain; charset=utf-8", bytes("Not found"));
            return;
        }
        try (InputStream in = DashboardServer.class.getResourceAsStream("/dashboard/" + asset[0])) {
            if (in == null) {
                send(exchange, 404, "text/plain; charset=utf-8", bytes("Not found"));
                return;
            }
            send(exchange, 200, asset[1], in.readAllBytes());
        }
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
