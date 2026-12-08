package io.github.b077as.endpointstudio.cookies;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * Reads one Set-Cookie header the way RFC 6265 §5.2 and browsers do, and decides whether the cookie may be stored for the request it
 * came with (§5.3 plus the 6265bis rules: no Secure cookie from plain http except localhost, the {@code __Secure-}/{@code __Host-}
 * prefixes, no cookie for a public suffix).
 */
public final class SetCookieParser {

    private SetCookieParser() {}

    /** Either a cookie to store (possibly already expired, meaning "delete it") or the reason it was refused. */
    public record Outcome(Cookie cookie, String rejected) {
        static Outcome ok(Cookie c) {
            return new Outcome(c, null);
        }

        static Outcome no(String why) {
            return new Outcome(null, why);
        }
    }

    /**
     * @param header      the Set-Cookie value
     * @param secure      the request was https (or to localhost, which counts as secure)
     * @param host        the request host, ASCII lower case
     * @param requestPath the request path (for the default cookie path)
     */
    public static Outcome parse(String header, boolean secure, String host, String requestPath, long now) {
        String h = host.toLowerCase(Locale.ROOT);
        int semi = header.indexOf(';');
        String pair = semi < 0 ? header : header.substring(0, semi);
        String attributes = semi < 0 ? "" : header.substring(semi + 1);
        String name;
        String value;
        int eq = pair.indexOf('=');
        if (eq < 0) {
            name = "";
            value = pair.strip();
        } else {
            name = pair.substring(0, eq).strip();
            value = pair.substring(eq + 1).strip();
        }
        if (name.isEmpty() && value.isEmpty()) {
            return Outcome.no("The cookie has neither a name nor a value");
        }
        if (name.chars().anyMatch(c -> c < 0x20 || c == 0x7F) || value.chars().anyMatch(c -> c < 0x20 && c != '\t' || c == 0x7F)) {
            return Outcome.no("The cookie contains control characters");
        }

        Long expires = null;
        Long maxAge = null;
        String domain = null;
        String path = null;
        boolean isSecure = false;
        boolean httpOnly = false;
        String sameSite = null;
        for (String attribute : attributes.split(";")) {
            String a = attribute.strip();
            if (a.isEmpty()) {
                continue;
            }
            int aeq = a.indexOf('=');
            String key = (aeq < 0 ? a : a.substring(0, aeq)).strip().toLowerCase(Locale.ROOT);
            String val = aeq < 0 ? "" : a.substring(aeq + 1).strip();
            switch (key) {
                case "expires" -> {
                    Long t = parseDate(val);
                    if (t != null) {
                        expires = t;
                    }
                }
                case "max-age" -> {
                    if (val.matches("-?\\d+")) {
                        try {
                            long seconds = Long.parseLong(val);
                            maxAge = seconds <= 0 ? Long.MIN_VALUE : seconds;
                        } catch (NumberFormatException tooLarge) {
                            maxAge = val.startsWith("-") ? Long.MIN_VALUE : Long.MAX_VALUE;
                        }
                    }
                }
                case "domain" -> {
                    if (!val.isEmpty()) {
                        domain = (val.startsWith(".") ? val.substring(1) : val).toLowerCase(Locale.ROOT);
                    }
                }
                case "path" -> path = val.startsWith("/") ? val : null;
                case "secure" -> isSecure = true;
                case "httponly" -> httpOnly = true;
                case "samesite" -> sameSite = switch (val.toLowerCase(Locale.ROOT)) {
                    case "strict" -> "Strict";
                    case "lax" -> "Lax";
                    case "none" -> "None";
                    default -> null;
                };
                default -> { } // unknown attributes are ignored
            }
        }

        Long expiry;
        if (maxAge != null) {
            expiry = maxAge == Long.MIN_VALUE ? 0L : (maxAge > (Long.MAX_VALUE - now) / 1000 ? Long.MAX_VALUE : now + maxAge * 1000);
        } else {
            expiry = expires;
        }

        boolean hostOnly;
        if (domain != null) {
            if (domain.endsWith(".")) {
                return Outcome.no("The Domain attribute \"" + domain + "\" ends with a dot");
            }
            if (PublicSuffixes.get().isPublicSuffix(domain)) {
                if (domain.equals(h)) {
                    domain = null; // allowed for the host itself, as a host-only cookie
                } else {
                    return Outcome.no("The Domain attribute \"" + domain + "\" is a public suffix");
                }
            }
        }
        if (domain != null) {
            if (!CookieJar.domainMatches(h, domain)) {
                return Outcome.no("The Domain attribute \"" + domain + "\" does not match the host " + h);
            }
            hostOnly = false;
        } else {
            domain = h;
            hostOnly = true;
        }
        if (path == null) {
            path = defaultPath(requestPath);
        }
        if (isSecure && !secure) {
            return Outcome.no("A Secure cookie cannot be set over plain http");
        }
        if (name.startsWith("__Secure-") && !isSecure) {
            return Outcome.no("A __Secure- cookie must have the Secure attribute");
        }
        if (name.startsWith("__Host-") && (!isSecure || !hostOnly || !path.equals("/"))) {
            return Outcome.no("A __Host- cookie must be Secure, have no Domain and have Path=/");
        }
        return Outcome.ok(new Cookie(name, value, domain, hostOnly, path, expiry, isSecure, httpOnly, sameSite, now));
    }

    /** RFC 6265 §5.1.4: the request path up to (not including) its last slash, or "/". */
    static String defaultPath(String requestPath) {
        if (requestPath == null || !requestPath.startsWith("/")) {
            return "/";
        }
        int q = requestPath.indexOf('?');
        String p = q >= 0 ? requestPath.substring(0, q) : requestPath;
        int last = p.lastIndexOf('/');
        return last <= 0 ? "/" : p.substring(0, last);
    }

    /**
     * RFC 6265 §5.1.1: finds a time, a day, a month and a year among the tokens, in any order and with any delimiters, which is how
     * browsers read {@code Wed, 21 Oct 2015 07:28:00 GMT}, {@code Wednesday, 21-Oct-15 07:28:00 GMT} and the odd formats seen in the wild.
     */
    static Long parseDate(String text) {
        Integer hour = null;
        Integer minute = null;
        Integer second = null;
        Integer day = null;
        Integer month = null;
        Integer year = null;
        for (String token : text.split("[\\x09\\x20-\\x2F\\x3B-\\x40\\x5B-\\x60\\x7B-\\x7E]+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (hour == null && token.matches("\\d{1,2}:\\d{1,2}:\\d{1,2}.*")) {
                String[] t = token.replaceAll("[^0-9:].*$", "").split(":");
                hour = Integer.parseInt(t[0]);
                minute = Integer.parseInt(t[1]);
                second = Integer.parseInt(t[2]);
            } else if (day == null && token.matches("\\d{1,2}(\\D.*)?")) {
                day = Integer.parseInt(token.replaceAll("\\D.*$", ""));
            } else if (month == null && token.length() >= 3 && monthOf(token) > 0) {
                month = monthOf(token);
            } else if (year == null && token.matches("\\d{2,4}(\\D.*)?")) {
                year = Integer.parseInt(token.replaceAll("\\D.*$", ""));
            }
        }
        if (hour == null || day == null || month == null || year == null) {
            return null;
        }
        if (year >= 70 && year <= 99) {
            year += 1900;
        } else if (year < 70) {
            year += 2000;
        }
        if (day < 1 || day > 31 || year < 1601 || hour > 23 || minute > 59 || second > 59) {
            return null;
        }
        try {
            return LocalDateTime.of(year, month, day, hour, minute, second).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (java.time.DateTimeException invalidDay) {
            return null; // e.g. 31 Feb
        }
    }

    private static int monthOf(String token) {
        return switch (token.substring(0, 3).toLowerCase(Locale.ROOT)) {
            case "jan" -> 1;
            case "feb" -> 2;
            case "mar" -> 3;
            case "apr" -> 4;
            case "may" -> 5;
            case "jun" -> 6;
            case "jul" -> 7;
            case "aug" -> 8;
            case "sep" -> 9;
            case "oct" -> 10;
            case "nov" -> 11;
            case "dec" -> 12;
            default -> 0;
        };
    }
}
