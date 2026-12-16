package io.github.b077as.endpointstudio.http.tls;

import io.github.b077as.endpointstudio.http.wire.TlsSetup;

import javax.crypto.Cipher;
import javax.crypto.EncryptedPrivateKeyInfo;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the {@link TlsSetup} for a {@link TlsConfig}: trust (the JDK's CAs plus extra PEM files, or nothing checked when verification
 * is off), the client certificate, and the TLS versions. Setups are cached per configuration and file modification time, because
 * building an SSLContext and reading key stores takes tens of milliseconds.
 */
public final class TlsFactory {

    /** A TLS configuration that cannot be used; the message is for the user. */
    public static final class TlsConfigException extends IllegalArgumentException {
        public TlsConfigException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final List<String> VERSIONS = List.of("TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3");
    private static final Pattern PEM = Pattern.compile("-----BEGIN ([A-Z0-9 ]+)-----([^-]+)-----END \\1-----");

    private final Map<String, TlsSetup> cache = new ConcurrentHashMap<>();

    public TlsSetup setup(TlsConfig config) {
        String key = cacheKey(config);
        return cache.computeIfAbsent(key, k -> build(config, k));
    }

    public void clear() {
        cache.clear();
    }

    private static String cacheKey(TlsConfig c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.verify()).append('|').append(c.minVersion()).append('|').append(c.maxVersion()).append('|').append(c.sni());
        for (String f : c.caFiles()) {
            sb.append("|ca:").append(f).append('@').append(modified(f));
        }
        if (c.clientCert() != null) {
            sb.append("|cert:").append(c.clientCert().certFile()).append('@').append(modified(c.clientCert().certFile()))
                    .append("|key:").append(c.clientCert().keyFile()).append('@').append(modified(c.clientCert().keyFile()))
                    .append("|pw:").append(java.util.Objects.hashCode(c.clientCert().passphrase()));
        }
        return sb.toString();
    }

    private static long modified(String file) {
        try {
            return file == null || file.isBlank() ? 0 : Files.getLastModifiedTime(Path.of(file)).toMillis();
        } catch (IOException e) {
            return -1;
        }
    }

    private static TlsSetup build(TlsConfig config, String key) {
        try {
            TrustManager[] trust = config.verify() ? trustManagers(config.caFiles()) : new TrustManager[] {TrustAll.INSTANCE};
            KeyManager[] keys = config.clientCert() == null ? null : keyManagers(config.clientCert());
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys, trust, null);
            return new TlsSetup(context, context.getSocketFactory(), config.verify(), config.sni(), protocols(config), key);
        } catch (GeneralSecurityException e) {
            throw new TlsConfigException("TLS could not be set up: " + e.getMessage(), e);
        }
    }

    /** The versions between min and max, or null for the JDK's defaults. Old versions need the JDK's own block lifted too. */
    static List<String> protocols(TlsConfig config) {
        if (config.minVersion() == null && config.maxVersion() == null) {
            return null;
        }
        int lo = config.minVersion() == null ? VERSIONS.indexOf("TLSv1.2") : VERSIONS.indexOf(config.minVersion());
        int hi = config.maxVersion() == null ? VERSIONS.size() - 1 : VERSIONS.indexOf(config.maxVersion());
        if (lo < 0 || hi < 0 || lo > hi) {
            throw new TlsConfigException("Invalid TLS version range " + config.minVersion() + " – " + config.maxVersion(), null);
        }
        return VERSIONS.subList(lo, hi + 1);
    }

    // ------------------------------------------------------------------------------------------------------------ trust

    private static TrustManager[] trustManagers(List<String> caFiles) throws GeneralSecurityException {
        TrustManagerFactory defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        defaults.init((KeyStore) null);
        if (caFiles.isEmpty()) {
            return defaults.getTrustManagers();
        }
        // a store with the JDK's CAs plus the user's
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        try {
            store.load(null, null);
        } catch (IOException e) {
            throw new GeneralSecurityException(e);
        }
        int n = 0;
        for (TrustManager tm : defaults.getTrustManagers()) {
            if (tm instanceof X509TrustManager x) {
                for (X509Certificate ca : x.getAcceptedIssuers()) {
                    store.setCertificateEntry("jdk-" + n++, ca);
                }
            }
        }
        for (String file : caFiles) {
            List<X509Certificate> certs = readCertificates(Path.of(file));
            if (certs.isEmpty()) {
                throw new TlsConfigException("No certificate found in " + file + " (expected PEM or DER)", null);
            }
            for (X509Certificate c : certs) {
                store.setCertificateEntry("user-" + n++, c);
            }
        }
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(store);
        return tmf.getTrustManagers();
    }

    static List<X509Certificate> readCertificates(Path file) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            List<X509Certificate> list = new ArrayList<>();
            Collection<? extends Certificate> certs = cf.generateCertificates(new ByteArrayInputStream(bytes));
            for (Certificate c : certs) {
                list.add((X509Certificate) c);
            }
            return list;
        } catch (IOException e) {
            throw new TlsConfigException("Cannot read " + file + ": " + e.getMessage(), e);
        } catch (GeneralSecurityException e) {
            throw new TlsConfigException(file + " does not contain a readable certificate: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------------------------------------------------ client certificates

    private static KeyManager[] keyManagers(TlsConfig.ClientCert cert) throws GeneralSecurityException {
        char[] password = cert.passphrase() == null ? new char[0] : cert.passphrase().toCharArray();
        KeyStore store;
        if (cert.keyFile() == null || cert.keyFile().isBlank()) {
            store = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(Path.of(cert.certFile()))) {
                store.load(in, password);
            } catch (IOException e) {
                String why = e.getCause() instanceof javax.crypto.BadPaddingException || String.valueOf(e.getMessage()).contains("password")
                        ? "the passphrase is wrong" : e.getMessage();
                throw new TlsConfigException("The client certificate " + cert.certFile() + " could not be opened: " + why, e);
            }
        } else {
            List<X509Certificate> chain = readCertificates(Path.of(cert.certFile()));
            if (chain.isEmpty()) {
                throw new TlsConfigException("No certificate found in " + cert.certFile(), null);
            }
            PrivateKey key = readPrivateKey(Path.of(cert.keyFile()), password);
            store = KeyStore.getInstance("PKCS12");
            try {
                store.load(null, null);
            } catch (IOException e) {
                throw new GeneralSecurityException(e);
            }
            store.setKeyEntry("client", key, password, chain.toArray(Certificate[]::new));
        }
        // without this a file whose key Java cannot read would silently send no certificate
        boolean hasKey = false;
        for (String alias : Collections.list(store.aliases())) {
            hasKey |= store.isKeyEntry(alias);
        }
        if (!hasKey) {
            throw new TlsConfigException("No private key could be read from " + cert.certFile()
                    + " (Java cannot read an unencrypted key in a .p12 file: export it with a passphrase, or use a PEM certificate and key)", null);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        try {
            kmf.init(store, password);
        } catch (UnrecoverableKeyException e) {
            // the file opened, but its key did not: a file without an integrity check, or a key with its own password
            throw new TlsConfigException("The private key in " + cert.certFile() + " could not be decrypted: the passphrase is wrong, "
                    + "or the key has a different password than the file", e);
        }
        return kmf.getKeyManagers();
    }

    /** Opens a client certificate the way a request would; throws a {@link TlsConfigException} saying why it cannot be used. */
    public static void check(TlsConfig.ClientCert cert) {
        try {
            keyManagers(cert);
        } catch (GeneralSecurityException e) {
            throw new TlsConfigException("The client certificate could not be used: " + e.getMessage(), e);
        }
    }

    /** A PEM private key: PKCS#8 ({@code PRIVATE KEY}) or encrypted PKCS#8 ({@code ENCRYPTED PRIVATE KEY}), RSA, EC or EdDSA. */
    public static PrivateKey readPrivateKey(Path file, char[] password) {
        String pem;
        try {
            pem = Files.readString(file, StandardCharsets.US_ASCII);
        } catch (IOException e) {
            throw new TlsConfigException("Cannot read the key " + file + ": " + e.getMessage(), e);
        }
        Matcher m = PEM.matcher(pem);
        while (m.find()) {
            String type = m.group(1);
            byte[] der = Base64.getMimeDecoder().decode(m.group(2));
            try {
                byte[] pkcs8;
                if (type.equals("PRIVATE KEY")) {
                    pkcs8 = der;
                } else if (type.equals("ENCRYPTED PRIVATE KEY")) {
                    EncryptedPrivateKeyInfo info = new EncryptedPrivateKeyInfo(der);
                    SecretKeyFactory skf = SecretKeyFactory.getInstance(info.getAlgName());
                    Cipher cipher = Cipher.getInstance(info.getAlgName());
                    cipher.init(Cipher.DECRYPT_MODE, skf.generateSecret(new PBEKeySpec(password)), info.getAlgParameters());
                    pkcs8 = info.getKeySpec(cipher).getEncoded();
                } else if (type.equals("RSA PRIVATE KEY") || type.equals("EC PRIVATE KEY")) {
                    throw new TlsConfigException("The key in " + file + " is in the old " + type + " format; convert it to PKCS#8 with: "
                            + "openssl pkcs8 -topk8 -nocrypt -in key.pem -out key-pkcs8.pem", null);
                } else {
                    continue;
                }
                for (String algorithm : List.of("RSA", "EC", "Ed25519", "Ed448", "RSASSA-PSS", "DSA")) {
                    try {
                        return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
                    } catch (GeneralSecurityException ignored) {
                        // try the next algorithm
                    }
                }
                throw new TlsConfigException("The key in " + file + " uses an algorithm Java does not support", null);
            } catch (TlsConfigException e) {
                throw e;
            } catch (GeneralSecurityException | IOException e) {
                throw new TlsConfigException("The key in " + file + " could not be decrypted (wrong passphrase?): " + e.getMessage(), e);
            }
        }
        throw new TlsConfigException("No private key found in " + file, null);
    }

    /**
     * Accepts every certificate: used only when the user turned verification off for a request. Extended, so the JDK does not wrap it in
     * a manager that checks the host name anyway.
     */
    static final class TrustAll extends X509ExtendedTrustManager {
        static final TrustAll INSTANCE = new TrustAll();

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {}

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {}

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
