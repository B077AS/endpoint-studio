package io.github.b077as.endpointstudio.cookies;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Mozilla's Public Suffix List (resources/data/public_suffix_list.dat, MPL 2.0), so a server cannot set a cookie for a whole suffix
 * such as {@code .com} or {@code .co.uk}. Both the ICANN and the private sections apply, as in browsers.
 */
public final class PublicSuffixes {

    private static volatile PublicSuffixes instance;

    private final Set<String> rules = new HashSet<>();
    private final Set<String> wildcards = new HashSet<>();
    private final Set<String> exceptions = new HashSet<>();

    private PublicSuffixes(InputStream in) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("//")) {
                    continue;
                }
                int space = line.indexOf(' ');
                if (space > 0) {
                    line = line.substring(0, space);
                }
                String rule = line.toLowerCase(Locale.ROOT);
                if (rule.startsWith("!")) {
                    exceptions.add(ascii(rule.substring(1)));
                } else if (rule.startsWith("*.")) {
                    wildcards.add(ascii(rule.substring(2)));
                } else {
                    rules.add(ascii(rule));
                }
            }
        }
    }

    private static String ascii(String name) {
        try {
            return IDN.toASCII(name, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return name;
        }
    }

    public static PublicSuffixes get() {
        PublicSuffixes p = instance;
        if (p == null) {
            synchronized (PublicSuffixes.class) {
                p = instance;
                if (p == null) {
                    try (InputStream in = PublicSuffixes.class.getResourceAsStream("/data/public_suffix_list.dat")) {
                        p = new PublicSuffixes(Objects.requireNonNull(in, "public_suffix_list.dat is missing from the resources"));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    instance = p;
                }
            }
        }
        return p;
    }

    /** Whether {@code domain} (ASCII, lower case, no leading dot) is a public suffix. An unlisted single label counts as one too. */
    public boolean isPublicSuffix(String domain) {
        String d = domain.toLowerCase(Locale.ROOT);
        if (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        if (exceptions.contains(d)) {
            return false;
        }
        if (rules.contains(d)) {
            return true;
        }
        int dot = d.indexOf('.');
        if (dot < 0) {
            return true; // the "*" default rule: every TLD is a suffix
        }
        return wildcards.contains(d.substring(dot + 1));
    }
}
