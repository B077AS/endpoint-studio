package io.github.b077as.endpointstudio.auth;

/** Authentication could not be applied (missing field, token request failed…); the message is for the user. */
public final class AuthException extends RuntimeException {

    public AuthException(String message) {
        super(message);
    }

    public AuthException(String message, Throwable cause) {
        super(message, cause);
    }
}
