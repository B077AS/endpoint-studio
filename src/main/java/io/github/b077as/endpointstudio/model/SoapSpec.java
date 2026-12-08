package io.github.b077as.endpointstudio.model;

/**
 * The SOAP part of a request (protocol {@code soap}). The envelope is the request's body text.
 *
 * @param version   "1.1" or "1.2"
 * @param action    the SOAPAction (1.1 header) / action parameter (1.2 Content-Type)
 * @param wsdlId    the imported WSDL this operation came from, or null for a hand-written request
 */
public record SoapSpec(String version, String action, String wsdlId, String service, String port, String operation) {

    public SoapSpec {
        version = version == null ? "1.1" : version;
        action = action == null ? "" : action;
    }

    public boolean is12() {
        return "1.2".equals(version);
    }
}
