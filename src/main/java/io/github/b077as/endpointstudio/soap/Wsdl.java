package io.github.b077as.endpointstudio.soap;

import javax.xml.namespace.QName;
import java.util.List;

/** What a WSDL 1.1 describes: services with ports, each port's binding and its operations, and the schemas. */
public record Wsdl(String name, String targetNamespace, List<Service> services, SchemaSet schemas, List<String> warnings) {

    public record Service(String name, List<Port> ports) {}

    /**
     * @param soap12 the binding is SOAP 1.2
     * @param style  document or rpc (the binding's default; an operation may override it)
     */
    public record Port(String name, String address, String bindingName, boolean soap12, String style, List<Operation> operations) {}

    /**
     * @param inputElement for document style: the element of the input message's part ({@code element=}), or null
     * @param inputParts   for rpc style (or document parts with {@code type=}): part name → type
     * @param rpcNamespace the soap:body namespace of an rpc operation
     * @param encoded      soap:body use="encoded" (legacy rpc/encoded)
     * @param headerElements soap:header parts of the input (rare but real)
     */
    public record Operation(String name, String soapAction, String style, QName inputElement, List<Part> inputParts, String rpcNamespace,
                            boolean encoded, List<QName> headerElements, String documentation) {}

    public record Part(String name, QName element, QName type) {}
}
