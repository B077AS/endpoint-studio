package io.github.b077as.endpointstudio.http.tls;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** What the UI shows about one certificate of the server's chain. Dates are epoch milliseconds. */
public record CertificateInfo(String subject, String issuer, long notBefore, long notAfter, List<String> names, String serial,
                              String sha256, String keyAlgorithm, String signatureAlgorithm) {

    public static CertificateInfo of(X509Certificate c) {
        List<String> names = new ArrayList<>();
        try {
            if (c.getSubjectAlternativeNames() != null) {
                for (List<?> san : c.getSubjectAlternativeNames()) {
                    Object type = san.get(0);
                    if (type instanceof Integer t && (t == 2 || t == 7)) { // DNS name, IP address
                        names.add(String.valueOf(san.get(1)));
                    }
                }
            }
        } catch (CertificateParsingException ignored) {
            // no names to show
        }
        String fingerprint;
        try {
            fingerprint = HexFormat.ofDelimiter(":").withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(c.getEncoded()));
        } catch (NoSuchAlgorithmException | CertificateEncodingException e) {
            fingerprint = "";
        }
        return new CertificateInfo(c.getSubjectX500Principal().getName(), c.getIssuerX500Principal().getName(),
                c.getNotBefore().getTime(), c.getNotAfter().getTime(), List.copyOf(names), c.getSerialNumber().toString(16),
                fingerprint, c.getPublicKey().getAlgorithm(), c.getSigAlgName());
    }
}
