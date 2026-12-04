package com.jyothi.orchestrator.policy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * New dependencies: {@code groupId:artifactId}s under {@code <dependencies>} (not {@code dependencyManagement}) in the
 * module pom at head but not at base. Undeclared ones need human approval at {@code policy-scan}.
 */
public final class NewDependencies {

    private NewDependencies() {}

    public static List<String> added(PolicyInput input) {
        Set<String> before = input.baseFile().apply(input.pomPath()).map(NewDependencies::parse).orElse(Set.of());
        Set<String> after = input.headFile().apply(input.pomPath()).map(NewDependencies::parse).orElse(Set.of());
        Set<String> added = new TreeSet<>(after);
        added.removeAll(before);
        return List.copyOf(added);
    }

    public static List<String> undeclared(PolicyInput input) {
        return added(input).stream().filter(d -> !input.declaredDependencies().contains(d)).toList();
    }

    static Set<String> parse(String pom) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            NodeList deps = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(pom.getBytes(StandardCharsets.UTF_8)))
                    .getElementsByTagName("dependency");
            Set<String> out = new LinkedHashSet<>();
            for (int i = 0; i < deps.getLength(); i++) {
                Element dep = (Element) deps.item(i);
                Node container = dep.getParentNode() == null ? null : dep.getParentNode().getParentNode();
                if (container != null && "dependencyManagement".equals(container.getNodeName())) {
                    continue;
                }
                out.add(text(dep, "groupId") + ":" + text(dep, "artifactId"));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalArgumentException("unparseable pom: " + e.getMessage(), e);
        }
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? "?" : nodes.item(0).getTextContent().strip();
    }
}
