package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.completions.ReferenceCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage for {@code @reference(path: [{key: "..."}, {table: "..."}])}. The candidates are the
 * {@code sql_referential_constraint} rows touching the enclosing type's table, in either direction,
 * and both halves of that are store reads: the tables the enclosing type's fields read, or an
 * ambiguous {@code @table}'s candidates under its defect, and the keys through the catalog census.
 *
 * <p>Both halves are captured, so the binding is one a build would produce. Each case reads a fact
 * document whose graph declares the type the buffer names: the arm keys its reads on that name, so
 * the buffer only has to place the cursor.
 *
 * <p>The census comes from the fixture modules' real generated jOOQ models, so a constraint name here
 * is one an author could actually have typed, and its {@code multischema_a} and {@code multischema_b}
 * schemas supply the two shapes in question: a name declared in two schemas, and a name declared
 * twice inside one.
 */
class ReferenceCompletionsTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Film bound to film, its fields reading nothing but its own row: a type whose
     * fields read other tables too would be offered their keys as well.
     */
    private static final String FILM = "scenarios/producer-backing-shapes";
    /** Missing bound to a name no table carries, reached from the root alone. */
    private static final String TABLE_SPELLING = "defects/entry-defect-table-spelling";
    /** Venue bound to a name two schemas declare, Note to nothing at all. */
    private static final String COLUMN_TABLE = "undecided/field-column-table";

    @Test
    void keyCompletionReturnsForeignKeysTouchingTheEnclosingTable() {
        var items = items(FILM, keySite("Film"));

        assertThat(labels(items))
            // The keys film declares...
            .contains("film_language_id_fkey", "film_original_language_id_fkey")
            // ...and the keys other tables declare against it.
            .contains("film_actor_film_id_fkey", "inventory_film_id_fkey")
            // Ordered by declaring schema then constraint name, which is stateable where the
            // projection's order was the generated Tables class's field order.
            .containsSubsequence("film_actor_film_id_fkey", "film_language_id_fkey",
                "inventory_film_id_fkey");
        assertThat(detailOf(items, "film_language_id_fkey")).isEqualTo("→ language");
        assertThat(detailOf(items, "film_actor_film_id_fkey")).isEqualTo("← film_actor");
    }

    /**
     * A field whose return type is bound to its parent's own table is offered that table's primary
     * key, the identity join that reads the parent's own row. Only there: a field returning anything
     * else, or a list, is not, since the build admits the primary key nowhere else.
     */
    @Test
    void theTablesOwnPrimaryKeyIsOfferedOnASameTableField() {
        String single = """
            type Film {
                bar: Film @reference(path: [{key: ""}])
            }
            """;
        String list = """
            type Film {
                bar: [Film] @reference(path: [{key: ""}])
            }
            """;
        var items = items(FILM, single);
        assertThat(labels(items)).contains("film_pkey", "film_language_id_fkey");
        assertThat(detailOf(items, "film_pkey")).isEqualTo("↺ film (primary key: the parent's own row)");
        assertThat(labels(items(FILM, list))).doesNotContain("film_pkey");
        assertThat(labels(items(FILM, keySite("Film")))).doesNotContain("film_pkey");
    }

    /**
     * The generated {@code Keys} constant is documented rather than offered: {@code key:} resolves
     * both namespaces, but only one of them is what the manual teaches and what every constraint has.
     */
    @Test
    void theGeneratedConstantIsDocumented() {
        assertThat(documentationOf(items(FILM, keySite("Film")), "film_language_id_fkey"))
            .isEqualTo(
                "Also resolves under the generated constant FILM__FILM_LANGUAGE_ID_FKEY.");
    }

    /**
     * A self-referencing key satisfies both halves of the direction predicate, and is one row of the
     * relation, so it is offered once. Outbound is what it says, which is also what the projection
     * said: its inbound pass skipped the table's own name.
     */
    @Test
    void aSelfReferencingKeyIsOfferedOnce() {
        // Category's fields read its own row only, each hop starting from it.
        var items = items(StoreFixture.CENSUS, keySite("Category"));

        assertThat(labels(items))
            .filteredOn("category_parent_category_id_fkey"::equals).hasSize(1);
        assertThat(detailOf(items, "category_parent_category_id_fkey")).isEqualTo("→ category");
    }

    /**
     * An unqualified reference two schemas both answer binds to both tables, and each contributes its
     * own keys. A constraint name they both declare is then offered once per schema, qualified: the
     * qualifier is grammar {@code key:} accepts and treats as stated intent, so each label resolves to
     * exactly the key it came from, while a name only one schema declares stays bare as the manual
     * writes it.
     */
    @Test
    void anAmbiguousBindingOffersEachCandidatesKeys() {
        assertThat(labels(items(COLUMN_TABLE, keySite("Venue"))))
            .contains("multischema_a.note_event_fk", "multischema_b.note_event_fk")
            .doesNotContain("note_event_fk")
            .contains("event_log_event_id_fkey");
    }

    /**
     * Two keys of one name inside one schema, which PostgreSQL permits because constraint names are
     * table-scoped, share every spelling an author has. One candidate then, naming both joins rather
     * than picking one: which key the value resolves to is the resolver's own table-scoping, not
     * something the popup can settle.
     */
    @Test
    void oneSpellingCoveringTwoKeysNamesBothJoins() {
        var items = items("scenarios/constraint-name-twice", keySite("Gizmo"));

        assertThat(labels(items)).containsExactly("dup_gizmo_fk");
        assertThat(detailOf(items, "dup_gizmo_fk")).isEqualTo("← dup_one, ← dup_two");
    }

    /**
     * The binding is keyed on the declared type name, so an {@code extend type} site resolves through
     * the base declaration's {@code @table} in another file. That is what the incumbent's name-keyed
     * projection existed for, and it survives the move to a name-keyed relation.
     */
    @Test
    void anExtensionSiteResolvesThroughTheTypesBinding() {
        String buffer = """
            extend type Film {
                extra: Int @reference(path: [{key: ""}])
            }
            """;

        assertThat(labels(items(FILM, buffer)))
            .contains("film_language_id_fkey", "film_actor_film_id_fkey");
    }

    @Test
    void tableCompletionRoutesThroughTableCompletionsNotHere() {
        // ReferenceCompletions narrows to the FK (CatalogFkBinding) arm. Table completion at
        // @reference(path: [{table:}]) is the ReferenceElement.table coordinate's
        // CatalogTableBinding, served by TableCompletions. ReferenceCompletions returns empty here.
        String buffer = """
            type Film @table(name: "film") {
                bar: Int @reference(path: [{table: ""}])
            }
            """;

        assertThat(items(FILM, buffer)).isEmpty();
    }

    @Test
    void cursorOutsideNestedValueReturnsEmpty() {
        // Cursor on the nested field's key name, not on its value.
        String buffer = """
            type Film @table(name: "film") {
                bar: Int @reference(path: [{key: "film_language_id_fkey"}])
            }
            """;
        var cursor = new Point(1, buffer.split("\n")[1].indexOf("key:") + 1);

        List<CompletionItem> items = FACTS.read(FILM, graph -> items(graph.handle(), buffer, cursor));
        assertThat(items).isEmpty();
    }

    /**
     * A reference the census cannot answer is a binding with no candidates, which the view reports by
     * holding no rows for the type rather than by any lookup the arm has to make first.
     */
    @Test
    void aReferenceNoTableAnswersOffersNothing() {
        assertThat(items(TABLE_SPELLING, keySite("Missing"))).isEmpty();
    }

    /** A type carrying no {@code @table} at all has no binding to read keys around. */
    @Test
    void aTypeWithNoTableDirectiveOffersNothing() {
        assertThat(items(COLUMN_TABLE, keySite("Note"))).isEmpty();
    }

    /**
     * The binding is one graph's, and the rows are there to be missed: the same store holds
     * {@code Film}'s binding under the document's graph, and a handle scoped to another graph reads
     * none of it.
     */
    @Test
    void aSiblingGraphReadsNoneOfTheBinding() {
        String buffer = keySite("Film");
        List<CompletionItem> own = FACTS.read(FILM,
            graph -> items(graph.handle(), buffer, keyCursor(buffer)));
        List<CompletionItem> sibling = FACTS.read(FILM,
            graph -> items(new StoreHandle(graph.handle().dsl(), "no-such-graph"), buffer, keyCursor(buffer)));
        assertThat(own).isNotEmpty();
        assertThat(sibling).isEmpty();
    }

    @Test
    void unknownNestedFieldReturnsEmpty() {
        // 'condition' is a real field on ReferenceElement but autocomplete for it is not plugged in;
        // the dispatcher returns empty.
        String buffer = """
            type Film @table(name: "film") {
                bar: Int @reference(path: [{condition: ""}])
            }
            """;

        assertThat(items(FILM, buffer)).isEmpty();
    }

    /** A key site inside {@code typeName}, cursor going in the empty value. */
    private static String keySite(String typeName) {
        return """
            type %s {
                bar: Int @reference(path: [{key: ""}])
            }
            """.formatted(typeName);
    }

    private static Point keyCursor(String buffer) {
        return new Point(1, buffer.split("\n")[1].indexOf("\"\"") + 1);
    }

    /** The arm's answer at {@code buffer}'s empty value, over {@code path}'s graph. */
    private static List<CompletionItem> items(String path, String buffer) {
        return FACTS.read(path, graph -> items(graph.handle(), buffer, keyCursor(buffer)));
    }

    private static List<String> labels(List<CompletionItem> items) {
        return items.stream().map(CompletionItem::getLabel).toList();
    }

    private static String detailOf(List<CompletionItem> items, String label) {
        return itemAt(items, label).getDetail();
    }

    private static String documentationOf(List<CompletionItem> items, String label) {
        var documentation = itemAt(items, label).getDocumentation();
        return documentation == null ? "" : documentation.getRight().getValue();
    }

    private static CompletionItem itemAt(List<CompletionItem> items, String label) {
        return items.stream().filter(i -> label.equals(i.getLabel())).findFirst()
            .orElseThrow(() -> new AssertionError("no candidate labelled " + label));
    }

    private static List<CompletionItem> items(StoreHandle handle, String buffer, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = buffer.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(buffer).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        return vocab().locateAt(directive, cursor, bytes)
            .map(location -> ReferenceCompletions.generate(vocab(), handle,
                CompletionContext.from(location, bytes), directive, bytes))
            .orElseGet(List::of);
    }
}
