package io.github.b077as.endpointstudio.vars;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Built-in variables whose value is made fresh on every use: {@code {{$guid}}}, {@code {{$timestamp}}}, {@code {{$randomEmail}}}…
 * The names are Postman's, so collections and scripts written for Postman work unchanged.
 */
public final class DynamicVariables {

    private static final String[] FIRST = {"Ana", "Ben", "Chloé", "David", "Elif", "Farah", "Giulia", "Hiro", "Ines", "Jonas", "Kofi",
            "Lena", "Mateo", "Nora", "Omar", "Priya", "Quentin", "Rosa", "Sven", "Tariq", "Uma", "Viktor", "Wen", "Yara", "Zoe"};
    private static final String[] LAST = {"Ferreira", "Okafor", "Rossi", "Nakamura", "Schmidt", "García", "Kowalski", "Haddad", "Nguyen",
            "Andersson", "Dubois", "Murphy", "Silva", "Novak", "Patel", "Costa", "Yilmaz", "Larsen", "Moreau", "Kim"};
    private static final String[] WORDS = {"alpha", "bridge", "cobalt", "delta", "ember", "falcon", "garnet", "harbor", "ivory", "jasper",
            "kernel", "lumen", "matrix", "nimbus", "orbit", "pixel", "quartz", "rivet", "signal", "tundra", "vector", "willow", "zephyr"};
    private static final String[] CITIES = {"Lisbon", "Lagos", "Milan", "Osaka", "Berlin", "Valencia", "Kraków", "Beirut", "Hanoi",
            "Stockholm", "Lyon", "Dublin", "São Paulo", "Prague", "Pune", "Porto", "Izmir", "Oslo", "Nantes", "Busan"};
    private static final String[][] COUNTRIES = {{"Portugal", "PT"}, {"Nigeria", "NG"}, {"Italy", "IT"}, {"Japan", "JP"}, {"Germany", "DE"},
            {"Spain", "ES"}, {"Poland", "PL"}, {"Lebanon", "LB"}, {"Vietnam", "VN"}, {"Sweden", "SE"}, {"France", "FR"}, {"Ireland", "IE"},
            {"Brazil", "BR"}, {"Czechia", "CZ"}, {"India", "IN"}, {"Turkey", "TR"}, {"Norway", "NO"}, {"South Korea", "KR"}};
    private static final String[] JOBS = {"Software Engineer", "Product Manager", "Data Analyst", "QA Engineer", "Designer",
            "Support Specialist", "DevOps Engineer", "Technical Writer", "Accountant", "Sales Lead"};
    private static final String[] COMPANIES = {"Acme", "Globex", "Initech", "Umbrella", "Hooli", "Vandelay", "Stark", "Wayne", "Tyrell",
            "Cyberdyne", "Soylent", "Wonka"};
    private static final String[] CURRENCIES = {"EUR", "USD", "GBP", "JPY", "CHF", "SEK", "BRL", "INR", "PLN", "TRY"};
    private static final String[] TLDS = {"com", "net", "org", "io", "dev", "app", "eu"};
    private static final String ALNUM = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final Random random;
    private final Map<String, Function<Random, String>> generators = new TreeMap<>();

    public DynamicVariables() {
        this(new SecureRandom());
    }

    /** With a seeded random, for tests. */
    public DynamicVariables(Random random) {
        this.random = random;
        register();
    }

    /** Every name without the {@code $}, for autocompletion. */
    public Set<String> names() {
        return generators.keySet();
    }

    /** The value for {@code $name}, or null when there is no such variable. */
    public String value(String name) {
        Function<Random, String> g = generators.get(name.startsWith("$") ? name.substring(1) : name);
        return g == null ? null : g.apply(random);
    }

    private void register() {
        generators.put("guid", r -> uuid(r));
        generators.put("uuid", r -> uuid(r));
        generators.put("randomUUID", r -> uuid(r));
        generators.put("timestamp", r -> String.valueOf(Instant.now().getEpochSecond()));
        generators.put("isoTimestamp", r -> DateTimeFormatter.ISO_INSTANT.format(Instant.now()));
        generators.put("isoDate", r -> LocalDate.now(ZoneOffset.UTC).toString());
        generators.put("unixMillis", r -> String.valueOf(System.currentTimeMillis()));
        generators.put("randomInt", r -> String.valueOf(r.nextInt(1001)));
        generators.put("randomBoolean", r -> String.valueOf(r.nextBoolean()));
        generators.put("randomFirstName", r -> pick(r, FIRST));
        generators.put("randomLastName", r -> pick(r, LAST));
        generators.put("randomFullName", r -> pick(r, FIRST) + " " + pick(r, LAST));
        generators.put("randomUserName", r -> ascii(pick(r, FIRST)).toLowerCase(Locale.ROOT) + "." + ascii(pick(r, LAST)).toLowerCase(Locale.ROOT)
                + r.nextInt(100));
        generators.put("randomEmail", r -> ascii(pick(r, FIRST)).toLowerCase(Locale.ROOT) + "." + ascii(pick(r, LAST)).toLowerCase(Locale.ROOT)
                + r.nextInt(1000) + "@example." + pick(r, new String[] {"com", "org", "net"}));
        generators.put("randomPassword", r -> alnum(r, 15) + "!" + r.nextInt(10));
        generators.put("randomAlphaNumeric", r -> String.valueOf(ALNUM.charAt(r.nextInt(ALNUM.length()))));
        generators.put("randomColor", r -> pick(r, new String[] {"red", "orange", "yellow", "green", "teal", "blue", "indigo", "violet",
                "black", "white", "gray"}));
        generators.put("randomHexColor", r -> String.format("#%06x", r.nextInt(0x1000000)));
        generators.put("randomIP", r -> (1 + r.nextInt(223)) + "." + r.nextInt(256) + "." + r.nextInt(256) + "." + (1 + r.nextInt(254)));
        generators.put("randomIPV6", r -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                if (i > 0) {
                    sb.append(':');
                }
                sb.append(Integer.toHexString(r.nextInt(0x10000)));
            }
            return sb.toString();
        });
        generators.put("randomMACAddress", r -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                if (i > 0) {
                    sb.append(':');
                }
                sb.append(String.format("%02x", r.nextInt(256)));
            }
            return sb.toString();
        });
        generators.put("randomCity", r -> pick(r, CITIES));
        generators.put("randomCountry", r -> COUNTRIES[r.nextInt(COUNTRIES.length)][0]);
        generators.put("randomCountryCode", r -> COUNTRIES[r.nextInt(COUNTRIES.length)][1]);
        generators.put("randomPhoneNumber", r -> String.format("%03d-%03d-%04d", 200 + r.nextInt(800), r.nextInt(1000), r.nextInt(10000)));
        generators.put("randomWord", r -> pick(r, WORDS));
        generators.put("randomWords", r -> pick(r, WORDS) + " " + pick(r, WORDS) + " " + pick(r, WORDS));
        generators.put("randomLoremSentence", r -> capitalize(pick(r, WORDS)) + " " + pick(r, WORDS) + " " + pick(r, WORDS) + " "
                + pick(r, WORDS) + " " + pick(r, WORDS) + ".");
        generators.put("randomDomainName", r -> pick(r, WORDS) + "-" + pick(r, WORDS) + "." + pick(r, TLDS));
        generators.put("randomUrl", r -> "https://" + pick(r, WORDS) + "-" + pick(r, WORDS) + "." + pick(r, TLDS));
        generators.put("randomJobTitle", r -> pick(r, JOBS));
        generators.put("randomCompanyName", r -> pick(r, COMPANIES) + " " + pick(r, new String[] {"Inc", "Ltd", "GmbH", "LLC", "Group"}));
        generators.put("randomPrice", r -> String.format(Locale.ROOT, "%.2f", r.nextInt(100000) / 100.0));
        generators.put("randomCurrencyCode", r -> pick(r, CURRENCIES));
        generators.put("randomDateFuture", r -> DateTimeFormatter.RFC_1123_DATE_TIME.format(
                Instant.now().plusSeconds(86_400L + r.nextInt(365 * 86_400)).atOffset(ZoneOffset.UTC)));
        generators.put("randomDatePast", r -> DateTimeFormatter.RFC_1123_DATE_TIME.format(
                Instant.now().minusSeconds(86_400L + r.nextInt(365 * 86_400)).atOffset(ZoneOffset.UTC)));
        generators.put("randomDateRecent", r -> DateTimeFormatter.RFC_1123_DATE_TIME.format(
                Instant.now().minusSeconds(r.nextInt(86_400)).atOffset(ZoneOffset.UTC)));
    }

    private static String uuid(Random r) {
        if (r instanceof SecureRandom) {
            return UUID.randomUUID().toString();
        }
        return new UUID((r.nextLong() & ~0xF000L) | 0x4000L, (r.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L).toString();
    }

    private static String pick(Random r, String[] list) {
        return list[r.nextInt(list.length)];
    }

    private static String alnum(Random r, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            char c = ALNUM.charAt(r.nextInt(ALNUM.length()));
            sb.append(i % 3 == 0 ? Character.toUpperCase(c) : c);
        }
        return sb.toString();
    }

    private static String ascii(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
