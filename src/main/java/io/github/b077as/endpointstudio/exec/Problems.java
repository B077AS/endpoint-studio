package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.http.wire.WireException;

import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.util.Locale;

/** Turns a failed exchange into a sentence and a hint for the user. */
public final class Problems {

    private Problems() {}

    public static ExecutionResult.Problem of(WireException e) {
        String message = e.getMessage();
        String hint = switch (e.phase()) {
            case DNS -> "Check the host name for typos, and whether you need a VPN or a different environment.";
            case CONNECT -> message.contains("refused")
                    ? "Nothing is listening on that port. Is the server running, and is the port right?"
                    : "The server did not answer. Check the host, the port, a firewall or a proxy.";
            case PROXY -> "Check the proxy in Settings → Network, or turn it off for this host.";
            case TLS -> tlsHint(e);
            case SEND -> "The server closed the connection while the request was being sent.";
            case RECEIVE -> "The server closed the connection or sent something that is not HTTP.";
            case TIMEOUT -> "Raise the timeout in this request's settings or in Settings → Requests.";
            case CANCELLED -> null;
        };
        return new ExecutionResult.Problem(e.phase().name().toLowerCase(Locale.ROOT), message, hint);
    }

    private static String tlsHint(WireException e) {
        Throwable t = e.getCause();
        while (t != null) {
            if (t instanceof CertificateExpiredException) {
                return "The server's certificate has expired. Send without verifying (this request only) if you trust the server.";
            }
            if (t instanceof CertificateNotYetValidException) {
                return "The server's certificate is not valid yet (or this computer's clock is wrong).";
            }
            if (t instanceof CertPathValidatorException || String.valueOf(t.getMessage()).contains("unable to find valid certification path")) {
                return "The certificate is not signed by a trusted authority (self-signed or a company CA). Add the CA in Settings → "
                        + "Certificates, or send without verifying.";
            }
            String m = String.valueOf(t.getMessage());
            if (m.contains("No subject alternative") || m.contains("doesn't match") || m.contains("No name matching")) {
                return "The certificate was issued for a different host name than the one in the URL.";
            }
            if (m.contains("protocol_version") || m.contains("No appropriate protocol")) {
                return "The server only speaks an old TLS version. Allow it under the request's settings (TLS minimum).";
            }
            if (m.contains("bad_certificate") || m.contains("certificate_required")) {
                return "The server wants a client certificate. Add one for this host in Settings → Certificates.";
            }
            if (m.contains("Unrecognized SSL message") || m.contains("plaintext connection")) {
                return "The server does not speak TLS on this port: try http:// instead of https://.";
            }
            t = t.getCause();
        }
        return "Check the certificate, or send without verifying if you trust the server.";
    }
}
