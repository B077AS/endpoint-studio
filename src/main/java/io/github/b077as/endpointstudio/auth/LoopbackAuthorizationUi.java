package io.github.b077as.endpointstudio.auth;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The OAuth 2 sign-in for native apps (RFC 8252): the provider's page opens in the user's own browser, and a one-shot HTTP listener on
 * 127.0.0.1 at the redirect URI's port and path catches the redirect with the code. Works with every provider that accepts a loopback
 * redirect URI ({@code http://127.0.0.1:<port>/callback} or {@code http://localhost:<port>/…}).
 */
public final class LoopbackAuthorizationUi implements OAuth2.AuthorizationUi {

    private final Consumer<URI> openBrowser;
    private final Duration timeout;

    public LoopbackAuthorizationUi(Consumer<URI> openBrowser, Duration timeout) {
        this.openBrowser = openBrowser;
        this.timeout = timeout;
    }

    @Override
    public String authorize(String authorizationUrl, String redirectUri) throws Exception {
        URI redirect = URI.create(redirectUri);
        String host = redirect.getHost() == null ? "" : redirect.getHost().toLowerCase(Locale.ROOT);
        boolean loopback = host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]") || host.equals("::1");
        if (!"http".equalsIgnoreCase(redirect.getScheme()) || !loopback || redirect.getPort() <= 0) {
            throw new AuthException("Sign-in needs a loopback redirect URI with a port, such as http://127.0.0.1:53682/callback "
                    + "(register the same URI with the provider). \"" + redirectUri + "\" cannot be caught by this app.");
        }
        String path = redirect.getPath() == null || redirect.getPath().isEmpty() ? "/" : redirect.getPath();
        CompletableFuture<String> received = new CompletableFuture<>();
        HttpServer server;
        try {
            InetAddress bind = host.contains(":") ? InetAddress.getByName("::1") : InetAddress.getLoopbackAddress();
            server = HttpServer.create(new InetSocketAddress(bind, redirect.getPort()), 0);
        } catch (IOException e) {
            throw new AuthException("Port " + redirect.getPort() + " is in use, so the sign-in answer cannot be received; close the program "
                    + "using it or choose another redirect port", e);
        }
        server.createContext(path, exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String full = redirectUri + (query == null ? "" : (redirectUri.contains("?") ? "&" : "?") + query);
            boolean error = query != null && query.contains("error=");
            byte[] page = ("<!doctype html><meta charset=utf-8><title>Endpoint Studio</title><body style=\"font:15px system-ui;padding:40px\">"
                    + (error ? "<h2>Sign-in was not completed</h2><p>Return to Endpoint Studio for details.</p>"
                    : "<h2>Signed in</h2><p>You can close this tab and return to Endpoint Studio.</p>") + "</body>")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, page.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(page);
            }
            received.complete(full);
        });
        server.start();
        try {
            openBrowser.accept(URI.create(authorizationUrl));
            return received.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new AuthException("No answer from the sign-in page within " + timeout.toMinutes() + " minutes", e);
        } catch (ExecutionException e) {
            throw new AuthException("The sign-in failed: " + e.getCause().getMessage(), e.getCause());
        } finally {
            server.stop(0);
        }
    }
}
