package io.github.b077as.endpointstudio.model;

/**
 * WS-Security for a SOAP request.
 *
 * @param type          none or usernameToken
 * @param digest        PasswordDigest (true) or PasswordText (false)
 * @param nonce         add a Nonce (always with digest)
 * @param created       add a Created timestamp (always with digest)
 * @param timestampTtl  seconds for a wsu:Timestamp, 0 for none
 * @param mustUnderstand mark the Security header mustUnderstand
 */
public record WsSecurity(String type, String username, String password, Boolean digest, Boolean nonce, Boolean created,
                         Integer timestampTtl, Boolean mustUnderstand) {

    public static final WsSecurity NONE = new WsSecurity("none", "", "", false, true, true, 0, true);

    public boolean enabled() {
        return type != null && !type.equals("none");
    }
}
