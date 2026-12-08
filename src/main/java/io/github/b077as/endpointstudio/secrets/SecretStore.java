package io.github.b077as.endpointstudio.secrets;

import io.github.b077as.jolt.credentials.CredentialStore;
import io.github.b077as.jolt.credentials.CredentialStoreException;
import io.github.b077as.jolt.credentials.CredentialStoreUnavailableException;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Secret values (secret variables, OAuth tokens, certificate passphrases): in the OS keystore (Windows Credential Manager, the Secret
 * Service on Linux) through jolt-credentials, under the service {@code io.github.b077as.endpointstudio}. Never in the database or exports.
 *
 * <p>When there is no keystore (a Linux desktop without a Secret Service), secrets are kept in memory for this run only and
 * {@link #persistent()} is false, so the UI can say that they will be gone after a restart.
 *
 * <p>Calls may block (Linux may ask the user to unlock the keyring): never call them on the UI thread. RPC handlers run on virtual threads.
 * Windows limits one secret to 2560 bytes; longer values are refused with a message.
 */
public final class SecretStore {

    public static final String SERVICE = "io.github.b077as.endpointstudio";
    private static final int WINDOWS_LIMIT = 2560;

    private final CredentialStore os;
    private final Map<String, String> memory = new ConcurrentHashMap<>();
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final String unavailableReason;

    private SecretStore(CredentialStore os, String unavailableReason) {
        this.os = os;
        this.unavailableReason = unavailableReason;
    }

    public static SecretStore open(String service) {
        try {
            return new SecretStore(CredentialStore.open(service), null);
        } catch (CredentialStoreUnavailableException | UnsatisfiedLinkError e) {
            return new SecretStore(null, e.getMessage());
        } catch (RuntimeException e) {
            return new SecretStore(null, String.valueOf(e.getMessage()));
        }
    }

    /** Memory only (demo mode and tests). */
    public static SecretStore inMemory() {
        return new SecretStore(null, "memory only");
    }

    public boolean persistent() {
        return os != null;
    }

    /** Why secrets are not persistent, or null when they are. */
    public String unavailableReason() {
        return unavailableReason;
    }

    public Optional<String> get(String key) {
        if (os == null) {
            return Optional.ofNullable(memory.get(key));
        }
        String cached = cache.get(key);
        if (cached != null) {
            return Optional.of(cached);
        }
        try {
            Optional<String> v = os.get(key);
            v.ifPresent(value -> cache.put(key, value));
            return v;
        } catch (CredentialStoreException e) {
            return Optional.empty();
        }
    }

    public void put(String key, String value) {
        if (value == null || value.isEmpty()) {
            delete(key);
            return;
        }
        if (os == null) {
            memory.put(key, value);
            return;
        }
        if (value.getBytes(java.nio.charset.StandardCharsets.UTF_16LE).length > WINDOWS_LIMIT
                && System.getProperty("os.name", "").toLowerCase().contains("win")) {
            throw new IllegalArgumentException("This secret is too long for the Windows credential store (at most 1280 characters)");
        }
        os.put(key, value);
        cache.put(key, value);
    }

    public void delete(String key) {
        memory.remove(key);
        cache.remove(key);
        if (os != null) {
            try {
                os.delete(key);
            } catch (CredentialStoreException ignored) {
                // nothing stored
            }
        }
    }

    public static String envKey(String environmentId, String variable) {
        return "env/" + environmentId + "/" + variable;
    }

    public static String collectionKey(String collectionId, String variable) {
        return "collection/" + collectionId + "/" + variable;
    }

    public static String globalKey(String workspaceId, String variable) {
        return "globals/" + workspaceId + "/" + variable;
    }
}
