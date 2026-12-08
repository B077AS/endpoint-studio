package io.github.b077as.endpointstudio;

/**
 * A failure whose message was written for the user. It is the only kind of exception whose text reaches the page as it is (RPC error
 * code {@code problem}, see {@link StudioRpc}); anything else is reported as a generic error, because its message may name files, SQL or
 * classes.
 */
public final class UserFacingException extends RuntimeException {

    public UserFacingException(String message) {
        super(message);
    }

    public UserFacingException(String message, Throwable cause) {
        super(message, cause);
    }
}
