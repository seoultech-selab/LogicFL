package sample.probefix2;

import javax.xml.XMLConstants;
import javax.xml.stream.*;

/**
 * Uses javax.xml types while the class path has a jar with classes in javax.xml packages (Woodstox-5: stax-api,
 * xml-apis). JDT could not resolve the split packages, and the probes got the class package
 * as the package of XMLReporter, and type Object for the field initializer.
 */
public class XmlConfig {
    XMLReporter reporter;
    XMLResolver resolver;

    public static String NS = "uri '"
        + XMLConstants.XML_NS_URI
        + "'";

    public XmlConfig copy() {
        XmlConfig c = new XmlConfig();
        c.reporter = reporter;
        c.resolver = resolver;
        return c;
    }

    public int nsLength() {
        return NS.length();
    }
}
