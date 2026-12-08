package io.github.b077as.endpointstudio.launcher;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * The theme and accent Endpoint Studio saved last ({@code settings.json} in its data folder, written by {@code SettingsStore}), so
 * the launcher opens in the same colours and never looks like a different app. Anything missing or odd falls back to the defaults.
 *
 * @param scheme     "light", "dark", or "system" when Endpoint Studio has never run (the page then follows {@code prefers-color-scheme})
 * @param accentKey  one of the accents ({@code frontend/src/accents.ts}); "none" is the default black/white look
 * @param background the window background as {@code 0xRRGGBB} (the side-bar colour), shown before the page paints
 */
public record Appearance(String scheme, String accentKey, int background) {

    private static final String DEFAULT_ACCENT = "none";
    /** {@code --bg-side} of frontend/src/styles/tokens.css (Paper and Graphite). */
    static final int LIGHT_BACKGROUND = 0xFAFAF9;
    static final int DARK_BACKGROUND = 0x131313;

    /**
     * The accents: light, dark, text on light, text on dark. Copied from {@code frontend/src/accents.ts}: keep in sync (and with
     * {@code Settings.ACCENTS}).
     */
    static final Map<String, String[]> ACCENTS = Map.of(
            "none", new String[]{"#1c1917", "#ededed", "#ffffff", "#161616"},
            "blue", new String[]{"#2a62d9", "#6d9eff", "#ffffff", "#0b1424"},
            "teal", new String[]{"#0b7f70", "#3cc2ad", "#ffffff", "#04201b"},
            "green", new String[]{"#2f7d3f", "#6cc17e", "#ffffff", "#0a1f0e"},
            "amber", new String[]{"#9a6516", "#e0a63a", "#ffffff", "#1d1405"},
            "orange", new String[]{"#c2501a", "#f08a55", "#ffffff", "#2a1004"},
            "red", new String[]{"#c8302a", "#ff6b61", "#ffffff", "#2a0710"},
            "pink", new String[]{"#b8387b", "#ec7fb4", "#ffffff", "#2b0a1c"},
            "violet", new String[]{"#6a4bc4", "#a58cf0", "#ffffff", "#150c33"});

    public static Appearance defaults() {
        return new Appearance("system", DEFAULT_ACCENT, LIGHT_BACKGROUND);
    }

    /** The four accent colours for the page: {@code {light, dark, onLight, onDark}}. */
    public String[] accentColours() {
        return ACCENTS.getOrDefault(accentKey, ACCENTS.get(DEFAULT_ACCENT));
    }

    public static Appearance read(Path settingsFile) {
        if (!Files.isRegularFile(settingsFile)) {
            return defaults();
        }
        try (Reader in = Files.newBufferedReader(settingsFile)) {
            JsonElement root = JsonParser.parseReader(in);
            if (!root.isJsonObject()) {
                return defaults();
            }
            JsonObject o = root.getAsJsonObject();
            String accent = string(o, "accent");
            if (accent == null || !ACCENTS.containsKey(accent)) {
                accent = DEFAULT_ACCENT;
            }
            // "scheme" is what the theme resolved to when Endpoint Studio last ran; "preference" may be "system".
            String scheme = string(o, "scheme");
            if (!"light".equals(scheme) && !"dark".equals(scheme)) {
                String preference = string(o, "preference");
                scheme = "light".equals(preference) || "dark".equals(preference) ? preference : "system";
            }
            int fallback = "dark".equals(scheme) ? DARK_BACKGROUND : LIGHT_BACKGROUND;
            int background = o.has("backgroundRgb") && o.get("backgroundRgb").isJsonPrimitive()
                    ? o.get("backgroundRgb").getAsInt() & 0xFFFFFF : 0;
            // 0 means "never saved" (SettingsStore's default), not black.
            return new Appearance(scheme, accent, background == 0 ? fallback : background);
        } catch (IOException | RuntimeException e) {
            return defaults();
        }
    }

    private static String string(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : null;
    }
}
