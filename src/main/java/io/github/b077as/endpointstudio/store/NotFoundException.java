package io.github.b077as.endpointstudio.store;

/** Something the page refers to is gone (deleted in another window, or by an import); the message is for the user. */
public final class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
