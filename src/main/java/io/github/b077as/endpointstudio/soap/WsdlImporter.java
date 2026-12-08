package io.github.b077as.endpointstudio.soap;

import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.SoapSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.model.WsSecurity;
import io.github.b077as.endpointstudio.transfer.Imported;

import java.util.ArrayList;
import java.util.List;

/**
 * A WSDL as a collection: one folder per port (SOAP 1.1 and 1.2 ports of a service are separate folders), one request per operation
 * with a sample envelope, the SOAP version and the action. The endpoint address of each port becomes a collection variable, so it can be
 * pointed at another server per environment.
 */
public final class WsdlImporter {

    private WsdlImporter() {}

    public static boolean looksLikeWsdl(String text) {
        String t = text == null ? "" : text.stripLeading();
        return t.startsWith("<") && (t.contains("definitions") || t.contains(":description")) && t.contains("http://schemas.xmlsoap.org/wsdl/");
    }

    public static Imported.Result importWsdl(String text, String location, WsdlParser.Fetcher fetcher) {
        Wsdl wsdl = WsdlParser.parse(text, location, fetcher);
        Imported.Result result = new Imported.Result("WSDL 1.1");
        result.warnings.addAll(wsdl.warnings());
        List<Variable> vars = new ArrayList<>();
        List<Imported.Node> folders = new ArrayList<>();
        int portCount = wsdl.services().stream().mapToInt(s -> s.ports().size()).sum();
        for (Wsdl.Service service : wsdl.services()) {
            for (Wsdl.Port port : service.ports()) {
                String var = portCount == 1 ? "endpoint" : port.name() + "Url";
                vars.add(new Variable(var, port.address(), true, false, service.name() + " › " + port.name() + (port.soap12() ? " (SOAP 1.2)" : " (SOAP 1.1)")));
                List<Imported.Node> requests = new ArrayList<>();
                for (Wsdl.Operation op : port.operations()) {
                    String envelope;
                    try {
                        envelope = SampleGenerator.envelope(wsdl, port, op);
                    } catch (RuntimeException e) {
                        envelope = "<!-- a sample could not be generated: " + e.getMessage() + " -->";
                        result.warnings.add("No sample for " + op.name() + ": " + e.getMessage());
                    }
                    RequestSpec spec = new RequestSpec(RequestSpec.VERSION, "POST", "{{" + var + "}}", null, null, null,
                            Body.raw("xml", envelope), Auth.INHERIT, null, null, null, null, op.documentation(),
                            new SoapSpec(port.soap12() ? "1.2" : "1.1", op.soapAction(), null, service.name(), port.name(), op.name()),
                            WsSecurity.NONE);
                    requests.add(Imported.Node.request(op.name(), spec));
                }
                if (!requests.isEmpty()) {
                    folders.add(Imported.Node.folder(port.name() + (port.soap12() ? " (SOAP 1.2)" : " (SOAP 1.1)"), ContainerSpec.EMPTY, requests));
                }
            }
        }
        if (folders.isEmpty()) {
            throw new IllegalArgumentException("The WSDL has no SOAP operations");
        }
        // a single port: its operations sit directly in the collection
        List<Imported.Node> items = folders.size() == 1 ? folders.getFirst().children() : folders;
        result.collections.add(new Imported.Collection(wsdl.name(), new ContainerSpec(Auth.NONE, null, vars, null,
                "Imported from " + (location == null ? "a WSDL" : location)), items));
        return result;
    }

}
