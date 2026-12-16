package no.sikt.graphitron.rewrite.maven;

import com.apollographql.federation.graphqljava.Federation;
import graphql.GraphQL;
import graphql.scalars.ExtendedScalars;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The published {@code graphitron-bom} manages exactly what a consumer needs from one release and
 * nothing else: the Graphitron artifacts the reactor deploys, at the release's version, and the
 * graphql-java, federation-graphql-java-support and graphql-java-extended-scalars versions this
 * reactor is built and tested against.
 *
 * <p>Read from the pom the BOM's flatten step writes, the one that is installed and deployed, so
 * what is asserted is what a consumer imports, not the module's source pom with its properties and
 * its parent. The graphql versions are compared with the jars this module's own tests run on, so a
 * later bump that leaves the BOM behind fails here. The Graphitron entries are compared with the
 * root pom's modules less those that set {@code maven.deploy.skip}, so a module added to the
 * published reactor is added to the BOM too, or the build says so.
 */
class BomContentTest {

    private static final String GROUP = "no.sikt";

    @Test
    void managesTheDeployedReactorAndTheGraphqlVersionsItIsBuiltAgainst() throws Exception {
        Document bom = parse(publishedBom());
        Element project = bom.getDocumentElement();

        Map<String, String> expected = new TreeMap<>();
        String version = text(project, "version");
        for (String module : deployedModules()) {
            expected.put(GROUP + ":" + module, version);
        }
        expected.put("com.graphql-java:graphql-java", versionOf(GraphQL.class));
        expected.put("com.apollographql.federation:federation-graphql-java-support", versionOf(Federation.class));
        expected.put("com.graphql-java:graphql-java-extended-scalars", versionOf(ExtendedScalars.class));

        assertThat(managed(project)).isEqualTo(expected);
    }

    @Test
    void carriesNoParentPropertiesDependenciesOrUnresolvedReferences() throws Exception {
        Path published = publishedBom();
        Element project = parse(published).getDocumentElement();
        assertThat(children(project, "parent")).as("parent").isEmpty();
        assertThat(children(project, "properties")).as("properties").isEmpty();
        assertThat(children(project, "dependencies")).as("dependencies").isEmpty();
        assertThat(text(project, "packaging")).isEqualTo("pom");
        assertThat(Files.readString(published)).doesNotContain("${");
    }

    /** groupId:artifactId to version, for every entry of the BOM's dependencyManagement. */
    private static Map<String, String> managed(Element project) {
        Map<String, String> entries = new TreeMap<>();
        for (Element management : children(project, "dependencyManagement")) {
            for (Element dependencies : children(management, "dependencies")) {
                for (Element dependency : children(dependencies, "dependency")) {
                    String key = text(dependency, "groupId") + ":" + text(dependency, "artifactId");
                    assertThat(entries.put(key, text(dependency, "version"))).as("managed twice: " + key).isNull();
                }
            }
        }
        return entries;
    }

    /** The root pom's modules whose pom does not set {@code maven.deploy.skip}, the BOM itself aside. */
    private static List<String> deployedModules() throws Exception {
        Path root = Path.of("").toAbsolutePath().getParent();
        Element rootProject = parse(root.resolve("pom.xml")).getDocumentElement();
        List<String> deployed = new ArrayList<>();
        for (Element modules : children(rootProject, "modules")) {
            for (Element module : children(modules, "module")) {
                String name = module.getTextContent().trim();
                Element pom = parse(root.resolve(name).resolve("pom.xml")).getDocumentElement();
                boolean skipped = children(pom, "properties").stream()
                    .flatMap(properties -> children(properties, "maven.deploy.skip").stream())
                    .anyMatch(skip -> skip.getTextContent().trim().equals("true"));
                if (!skipped && !name.equals("graphitron-bom")) {
                    deployed.add(text(pom, "artifactId"));
                }
            }
        }
        assertThat(deployed).as("deployed reactor modules").isNotEmpty();
        return deployed;
    }

    /** The version a jar on this test's classpath was resolved at: its directory in the repository layout. */
    private static String versionOf(Class<?> type) throws URISyntaxException {
        Path jar = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        String version = jar.getParent().getFileName().toString();
        assertThat(jar.getFileName().toString()).as("jar of " + type.getName()).endsWith("-" + version + ".jar");
        return version;
    }

    private static Path publishedBom() {
        String location = System.getProperty("graphitron.bom.pom");
        assertThat(location).as("graphitron.bom.pom, set by this module's surefire configuration").isNotNull();
        Path pom = Path.of(location);
        assertThat(pom).as("the BOM's flattened pom; graphitron-bom builds before this module").exists();
        return pom;
    }

    private static Document parse(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder().parse(file.toFile());
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int at = 0; at < nodes.getLength(); at++) {
            Node node = nodes.item(at);
            if (node instanceof Element element && element.getTagName().equals(name)) {
                found.add(element);
            }
        }
        return found;
    }

    private static String text(Element parent, String name) {
        List<Element> found = children(parent, name);
        assertThat(found).as(parent.getTagName() + "/" + name).hasSize(1);
        return found.get(0).getTextContent().trim();
    }
}
