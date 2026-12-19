package io.github.b077as.endpointstudio.settings;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything in Settings, saved as {@code settings.json} (the window needs the theme before any page loads). Secrets (proxy password,
 * certificate passphrases) are not here: they live in the OS keystore.
 *
 * @param preference       system, light or dark
 * @param accent           none (pure black/white) or one of {@link #ACCENTS}
 * @param density          compact or comfortable
 * @param scheme           what the preference resolved to last time (light/dark), null before the first run
 * @param backgroundRgb    the window background as 0xRRGGBB, for the first frame
 * @param fontSize         interface text size in px (12–16)
 * @param codeFont         mono font family name
 * @param responsePosition auto, right or below
 * @param openRequests     sidebar (open requests listed above the collections, the default) or tabs (a tab strip above the request)
 * @param coloredMethods   colour HTTP methods and syntax (off = grey, the default look)
 * @param historyKeep      sends kept per workspace
 */
public record Settings(String preference, String accent, String density, String scheme, int backgroundRgb, int textRgb, int fontSize,
                       String codeFont, boolean wrap, String responsePosition, String openRequests, boolean coloredMethods, int historyKeep,
                       int sidebarWidth, int splitPercent, Requests requests, Network network, Certificates certificates,
                       Updates updates) {

    public static final Set<String> PREFERENCES = Set.of("system", "light", "dark");
    public static final Set<String> ACCENTS = Set.of("none", "blue", "teal", "green", "amber", "orange", "red", "pink", "violet");
    public static final Set<String> DENSITIES = Set.of("compact", "comfortable");
    public static final Set<String> POSITIONS = Set.of("auto", "right", "below");
    public static final Set<String> OPEN_MODES = Set.of("sidebar", "tabs");
    public static final Set<String> CODE_FONTS = Set.of("JetBrains Mono", "Cascadia Code", "Consolas", "Fira Code", "Source Code Pro",
            "Ubuntu Mono", "DejaVu Sans Mono", "monospace");

    /** Request defaults (Settings → Requests). */
    public record Requests(int timeoutMs, int connectTimeoutMs, boolean followRedirects, int maxRedirects, boolean keepMethodOnRedirect,
                           boolean forwardAuthOnRedirect, boolean verifyTls, String httpVersion, String userAgent, boolean cookieJar,
                           boolean encodeUrl, boolean reuseConnections, int maxBodyMb, String tlsMin, String tlsMax) {

        public static Requests defaults() {
            return new Requests(0, 30_000, true, 10, false, false, true, "1.1", null, true, true, true, 0, null, null);
        }
    }

    /**
     * Settings → Network.
     *
     * @param proxyMode none, system or manual
     * @param proxyType http, socks5 or socks4 (manual)
     * @param noProxy   hosts that never use the proxy
     * @param resolve   host → address overrides
     */
    public record Network(String proxyMode, String proxyType, String proxyHost, int proxyPort, String proxyUser, boolean proxyRemoteDns,
                          List<String> noProxy, Map<String, String> resolve) {

        public static Network defaults() {
            return new Network("none", "http", "", 8080, "", true, List.of("localhost", "127.0.0.1", "::1"), Map.of());
        }
    }

    /** Settings → Updates. A missing block (a settings file from before updates existed) means the defaults. */
    public record Updates(boolean checkAtStartup) {

        public static Updates defaults() {
            return new Updates(true);
        }
    }

    /** Settings → Certificates. Passphrases are in the keystore under {@code cert/<hostPattern>}. */
    public record Certificates(List<String> caFiles, List<ClientCert> clients, Map<String, String> caNames) {

        public record ClientCert(String host, String certFile, String keyFile, String name) {}

        public static Certificates defaults() {
            return new Certificates(List.of(), List.of(), Map.of());
        }
    }

    public static Settings defaults() {
        return new Settings("system", "none", "comfortable", null, 0, 0, 13, "JetBrains Mono", true, "auto", "sidebar", false, 500, 300, 50,
                Requests.defaults(), Network.defaults(), Certificates.defaults(), Updates.defaults());
    }

    public Settings withTheme(String newPreference, String newAccent, String newScheme, int background, int text) {
        return new Settings(newPreference, newAccent, density, newScheme, background, text, fontSize, codeFont, wrap, responsePosition,
                openRequests, coloredMethods, historyKeep, sidebarWidth, splitPercent, requests, network, certificates, updates);
    }

    public Settings withLayout(int newSidebarWidth, int newSplitPercent) {
        return new Settings(preference, accent, density, scheme, backgroundRgb, textRgb, fontSize, codeFont, wrap, responsePosition,
                openRequests, coloredMethods, historyKeep, newSidebarWidth, newSplitPercent, requests, network, certificates, updates);
    }
}
