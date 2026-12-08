package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.completions.NodeTypeCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage for {@code @nodeId(typeName: "...")} GraphQL-type-name
 * completion. The candidate set is two populations: the {@code @node} applications, every type whose
 * SDL carries {@code @node} regardless of whether the author filled in {@code typeId} or
 * {@code keyColumns}, and the polymorphic containers {@code graphql_poly_member} holds at least one
 * table-bound node-type member for, which a {@code @service} slot may name to take the id
 * of any implementation.
 *
 * <p>The container half is offered wherever the directive is written, including at a read-side
 * coordinate the polymorphic rule does not reach; the keyset answers what the value may name and the
 * store's {@code CONTAINER_NOT_AT_A_SLOT} verdict answers what happened where it was named, which is
 * the division the incumbent family already runs.
 */
class NodeTypeCompletionsTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Five {@code @node} types, among them FilmListing over a table with no primary key and
     * CustomerAlias sharing Customer's table, beside Rental and Inventory bound to tables with no
     * {@code @node}, and containers over them: AddressOccupant, SoleOccupant, WithRental,
     * MixedOccupant, KeylessOccupant, SharedOccupant and the interface Occupant have node members,
     * Anything and MediaItem none.
     */
    private static final String CONTAINERS = "defects/polymorphic-node-id-decode-containers";

    @Test
    void typeNameCompletionReturnsNodeBearingTypes() {
        String source = """
            type Query {
                x(id: ID @nodeId(typeName: "")): Int
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("\"\"") + 1;
        Point cursor = new Point(line, col);

        var items = run(CONTAINERS, source, cursor);

        // Every @node, whether or not it fills in keyColumns:, and no table type without one.
        assertThat(items).filteredOn(item -> item.getKind() == CompletionItemKind.Class)
            .extracting(CompletionItem::getLabel)
            .containsExactlyInAnyOrder("Customer", "Staff", "FilmListing", "CustomerAlias", "Film");
    }

    @Test
    void aNodeIsOfferedWhetherOrNotItWritesItsTypeId() {
        String source = """
            type Query {
                x(id: ID @nodeId(typeName: "")): Int
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("\"\"") + 1;

        // Film writes typeId: and Customer does not, and Pairing writes no @node at all but
        // implements Node over its table: all three are nodes.
        var items = run("scenarios/node-type-directive", source, new Point(line, col));

        assertThat(items).filteredOn(item -> item.getKind() == CompletionItemKind.Class)
            .extracting(CompletionItem::getLabel)
            .containsExactlyInAnyOrder("Film", "Customer", "Pairing");
    }

    @Test
    void cursorOutsideTypeNameArgReturnsEmpty() {
        String source = """
            type Query {
                x(id: ID @nodeId(typeName: "Film")): Int
            }
            """;
        // Cursor on the directive name token, not inside the arg value.
        int line = 1;
        int col = source.split("\n")[line].indexOf("@nodeId") + 1;
        Point cursor = new Point(line, col);

        var items = run(CONTAINERS, source, cursor);

        assertThat(items).isEmpty();
    }

    @Test
    void noNodeDeclarationsReturnsEmptyList() {
        // A graph whose SDL declares no @node at all, its types bound to tables. The provider offers no candidates rather than
        // failing, which is also what a graph captured before the author wrote one looks like.
        String source = """
            type Query {
                x(id: ID @nodeId(typeName: "")): Int
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("\"\"") + 1;
        Point cursor = new Point(line, col);

        var items = run("scenarios/table-type-binding", source, cursor);

        assertThat(items).isEmpty();
    }

    @Test
    void typeNameCompletionAlsoOffersContainersWithNodeMembers() {
        // A container is a candidate beside its own members, and one with no node members is not
        // (Anything, and MediaItem, which nothing implements here): a value the build would refuse
        // is a value completion must not offer. A member that is no node type is left out of the
        // detail rather than the container dropped (WithRental).
        String source = """
            type Query {
                x(id: ID @nodeId(typeName: "")): Int
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("\"\"") + 1;
        Point cursor = new Point(line, col);

        var items = run(CONTAINERS, source, cursor);

        assertThat(items).filteredOn(item -> item.getKind() == CompletionItemKind.Interface)
            .extracting(CompletionItem::getLabel)
            .containsExactlyInAnyOrder("AddressOccupant", "SoleOccupant", "WithRental", "MixedOccupant",
                "KeylessOccupant", "SharedOccupant", "Occupant");
        assertThat(detailOf(items, "AddressOccupant")).isEqualTo("any of: Customer, Staff");
    }

    @Test
    void aContainerCompletesAtAReadSideCoordinateToo() {
        // The keyset is keyed on the type name and not on the coordinate, so it says the same thing
        // at a filter argument as at a @service input. Whether the rule reaches this coordinate is
        // the store's own verdict's answer and arrives as a diagnostic, not as a withheld completion.
        String source = """
            type Query {
                occupants(occupantId: ID @nodeId(typeName: "")): [Customer!]!
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("\"\"") + 1;
        Point cursor = new Point(line, col);

        assertThat(run(CONTAINERS, source, cursor))
            .extracting(CompletionItem::getLabel)
            .contains("AddressOccupant");
    }

    private static String detailOf(List<CompletionItem> items, String label) {
        return items.stream().filter(item -> label.equals(item.getLabel())).findFirst()
            .orElseThrow(() -> new AssertionError("no candidate labelled " + label)).getDetail();
    }

    private static List<CompletionItem> run(String path, String source, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        var locOpt = vocab().locateAt(directive, cursor, bytes);
        if (locOpt.isEmpty()) return List.of();
        var context = no.sikt.graphitron.lsp.completions.CompletionContext.from(locOpt.get(), bytes);
        return FACTS.read(path, graph -> NodeTypeCompletions.generate(vocab(), graph.handle(), context));
    }
}
