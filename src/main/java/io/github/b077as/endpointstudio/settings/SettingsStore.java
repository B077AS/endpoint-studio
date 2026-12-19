package io.github.b077as.endpointstudio.settings;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Loads and saves {@link Settings}. Every value read from the file or sent by the page is checked and clamped ({@link #normalize}), so a
 * hand-edited, damaged or older file can never stop the app from starting.
 */
public final class SettingsStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private Settings current;
    private Consumer<Settings> onChange = s -> {};

    public SettingsStore(Path file) {
        this.file = file;
        this.current = load(file);
    }

    public synchronized Settings get() {
        return current;
    }

    public synchronized void onChange(Consumer<Settings> listener) {
        this.onChange = listener;
    }

    /** Saves normalized settings; the listener runs when something changed. Returns what was saved. */
    public Settings save(Settings settings) {
        Settings normalized = normalize(settings);
        boolean changed;
        Consumer<Settings> listener;
        synchronized (this) {
            changed = !normalized.equals(current);
            current = normalized;
            listener = onChange;
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temp, GSON.toJson(normalized), StandardCharsets.UTF_8);
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not save settings to " + file, e);
            }
        }
        if (changed) {
            listener.accept(normalized);
        }
        return normalized;
    }

    private static Settings load(Path file) {
        if (!Files.isRegularFile(file)) {
            return Settings.defaults();
        }
        try {
            Settings loaded = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Settings.class);
            return loaded == null ? Settings.defaults() : normalize(loaded);
        } catch (IOException | RuntimeException e) {
            return Settings.defaults();
        }
    }

    /** Fills missing values with defaults and clamps everything into range. */
    public static Settings normalize(Settings s) {
        Settings d = Settings.defaults();
        String preference = Settings.PREFERENCES.contains(s.preference()) ? s.preference() : d.preference();
        String accent = Settings.ACCENTS.contains(s.accent()) ? s.accent() : d.accent();
        String density = Settings.DENSITIES.contains(s.density()) ? s.density() : d.density();
        String scheme = "light".equals(s.scheme()) || "dark".equals(s.scheme()) ? s.scheme() : null;
        int fontSize = s.fontSize() == 0 ? d.fontSize() : clamp(s.fontSize(), 12, 16);
        String codeFont = Settings.CODE_FONTS.contains(s.codeFont()) ? s.codeFont() : d.codeFont();
        String position = Settings.POSITIONS.contains(s.responsePosition()) ? s.responsePosition() : d.responsePosition();
        String openRequests = Settings.OPEN_MODES.contains(s.openRequests()) ? s.openRequests() : d.openRequests();
        int keep = s.historyKeep() == 0 ? d.historyKeep() : clamp(s.historyKeep(), 10, 100_000);
        int sidebar = s.sidebarWidth() == 0 ? d.sidebarWidth() : clamp(s.sidebarWidth(), 240, 520);
        int split = s.splitPercent() == 0 ? d.splitPercent() : clamp(s.splitPercent(), 25, 75);
        return new Settings(preference, accent, density, scheme, s.backgroundRgb() & 0xFFFFFF, s.textRgb() & 0xFFFFFF, fontSize, codeFont,
                s.wrap(), position, openRequests, s.coloredMethods(), keep, sidebar, split, requests(s.requests()), network(s.network()),
                certificates(s.certificates()), s.updates() == null ? Settings.Updates.defaults() : s.updates());
    }

    private static Settings.Requests requests(Settings.Requests r) {
        if (r == null) {
            return Settings.Requests.defaults();
        }
        Settings.Requests d = Settings.Requests.defaults();
        String version = "2".equals(r.httpVersion()) ? "2" : "1.1";
        String ua = r.userAgent() == null || r.userAgent().isBlank() ? null : r.userAgent().strip();
        return new Settings.Requests(clamp(r.timeoutMs(), 0, 3_600_000), r.connectTimeoutMs() == 0 ? d.connectTimeoutMs()
                : clamp(r.connectTimeoutMs(), 100, 600_000), r.followRedirects(), r.maxRedirects() == 0 && !r.followRedirects() ? 0
                : clamp(r.maxRedirects() == 0 ? d.maxRedirects() : r.maxRedirects(), 1, 100), r.keepMethodOnRedirect(),
                r.forwardAuthOnRedirect(), r.verifyTls(), version, ua, r.cookieJar(), r.encodeUrl(), r.reuseConnections(),
                clamp(r.maxBodyMb(), 0, 100_000), tls(r.tlsMin()), tls(r.tlsMax()));
    }

    private static String tls(String v) {
        return v != null && List.of("TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3").contains(v) ? v : null;
    }

    private static Settings.Network network(Settings.Network n) {
        if (n == null) {
            return Settings.Network.defaults();
        }
        String mode = List.of("none", "system", "manual").contains(n.proxyMode()) ? n.proxyMode() : "none";
        String type = List.of("http", "socks5", "socks4").contains(n.proxyType()) ? n.proxyType() : "http";
        List<String> noProxy = new ArrayList<>();
        if (n.noProxy() != null) {
            for (String e : n.noProxy()) {
                if (e != null && !e.isBlank()) {
                    noProxy.add(e.strip());
                }
            }
        }
        Map<String, String> resolve = new LinkedHashMap<>();
        if (n.resolve() != null) {
            n.resolve().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null && !v.isBlank()) {
                    resolve.put(k.strip().toLowerCase(java.util.Locale.ROOT), v.strip());
                }
            });
        }
        return new Settings.Network(mode, type, n.proxyHost() == null ? "" : n.proxyHost().strip(), clamp(n.proxyPort() == 0 ? 8080 : n.proxyPort(), 1, 65535),
                n.proxyUser() == null ? "" : n.proxyUser().strip(), n.proxyRemoteDns(), List.copyOf(noProxy), Map.copyOf(resolve));
    }

    private static Settings.Certificates certificates(Settings.Certificates c) {
        if (c == null) {
            return Settings.Certificates.defaults();
        }
        List<String> cas = new ArrayList<>();
        if (c.caFiles() != null) {
            for (String f : c.caFiles()) {
                if (f != null && !f.isBlank()) {
                    cas.add(f.strip());
                }
            }
        }
        List<Settings.Certificates.ClientCert> clients = new ArrayList<>();
        if (c.clients() != null) {
            for (Settings.Certificates.ClientCert cc : c.clients()) {
                if (cc != null && cc.host() != null && !cc.host().isBlank() && cc.certFile() != null && !cc.certFile().isBlank()) {
                    clients.add(new Settings.Certificates.ClientCert(cc.host().strip(), cc.certFile().strip(),
                            cc.keyFile() == null || cc.keyFile().isBlank() ? null : cc.keyFile().strip(),
                            cc.name() == null || cc.name().isBlank() ? null : cc.name().strip()));
                }
            }
        }
        // only names of authority files that are still listed
        Map<String, String> caNames = new LinkedHashMap<>();
        if (c.caNames() != null) {
            c.caNames().forEach((file, name) -> {
                if (cas.contains(file) && name != null && !name.isBlank()) {
                    caNames.put(file, name.strip());
                }
            });
        }
        return new Settings.Certificates(List.copyOf(cas), List.copyOf(clients), Map.copyOf(caNames));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
