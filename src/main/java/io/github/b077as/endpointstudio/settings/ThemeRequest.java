package io.github.b077as.endpointstudio.settings;

import io.github.b077as.jolt.ColorScheme;
import io.github.b077as.jolt.RpcException;

import java.util.regex.Pattern;

/**
 * What the page sends to restyle the native window: {@code {preference, accent, scheme, background, text}}. The page is untrusted input:
 * every field is checked, and a bad value fails the request instead of reaching the operating system or the settings file.
 */
public record ThemeRequest(String preference, String accent, ColorScheme scheme, int background, int text) {

    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    public record Wire(String preference, String accent, String scheme, String background, String text) {}

    public static ThemeRequest parse(Wire wire) {
        if (wire.preference() == null || !Settings.PREFERENCES.contains(wire.preference())) {
            throw RpcException.badParams("preference must be system, light or dark");
        }
        if (wire.accent() == null || !Settings.ACCENTS.contains(wire.accent())) {
            throw RpcException.badParams("unknown accent: " + wire.accent());
        }
        ColorScheme scheme = switch (wire.scheme() == null ? "" : wire.scheme()) {
            case "light" -> ColorScheme.LIGHT;
            case "dark" -> ColorScheme.DARK;
            default -> throw RpcException.badParams("scheme must be light or dark");
        };
        return new ThemeRequest(wire.preference(), wire.accent(), scheme, color(wire.background(), "background"), color(wire.text(), "text"));
    }

    private static int color(String value, String key) {
        if (value == null || !HEX_COLOR.matcher(value).matches()) {
            throw RpcException.badParams(key + " must look like #1a2b3c");
        }
        return Integer.parseInt(value.substring(1), 16);
    }
}
