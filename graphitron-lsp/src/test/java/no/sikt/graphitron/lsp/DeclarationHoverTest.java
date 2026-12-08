package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.hover.DeclarationHovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A declaration's hover, over fact documents: what the store states about the type or field the
 * cursor names, a line per fact, with no classification in it. For a type, the lines a node type
 * and an error type add, and an extension reading what its base does; where a type is read from is
 * {@code OccurrenceSourceReadersTest}'s. For a field, the shapes its value takes, a column, a column
 * matched by its generated name, no column, a type reached through a path, and the code it calls,
 * and where its query starts, from its own type's table or one it inherits.
 */
class DeclarationHoverTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A described field binding a column by {@code @field(name:)}. */
    private static final String BINDINGS = "scenarios/binding-claim";
    /** The column a scalar field reads at each occurrence, and the defects where it reads none. */
    private static final String COLUMNS = "defects/field-target-column";
    /** Split paths onto a table, and a node type over film. */
    private static final String KEYS = StoreFixture.CENSUS;
    /** A root field returning a union of table types. */
    private static final String UNION_ROOT = "scenarios/condition-participant";
    /** A path composing references around a routine. */
    private static final String ROUTINE_PATH = "scenarios/field-path-routine-step";
    /** Root fields a scanned producer serves. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";
    /** A file a configured tag is put on, and a table type a file extension adds a field to. */
    private static final String TAGGED = "scenarios/configured-tag";
    /** A described node type over film. */
    private static final String DESCRIBED_NODE = "scenarios/generated-scalar-call";
    /** An error type with a handler of each kind, written out of kind order. */
    private static final String HANDLERS = "undecided/error-handlers";

    // ===== type declarations =====

    @Test
    void aNodeTypeNamesItsIdAndKeys() {
        var file = file("""
            type Film implements Node @table(name: "film") @node {
                id: ID!
            }
            """);
        assertThat(hoverAt(DESCRIBED_NODE, file, 0, "type Fi".length()))
            .contains("A film, read from the film table.")
            .contains("**Is read from** a row of `public.film`")
            .contains("**Node** id `Film` · keys `film_id`");
    }

    @Test
    void anErrorTypeListsItsHandlersInWrittenOrderAndAClassOnlyWhereOneIsWritten() {
        var file = file("""
            type Mixed @error(handlers: [{handler: DATABASE, sqlState: "23503"}]) {
                message: String
            }
            """);
        var hover = hoverAt(HANDLERS, file, 0, "type Mix".length());
        assertThat(hover)
            .contains("**Handles** `DATABASE`")
            .contains("**Handles** `VALIDATION`")
            .contains("**Handles** `GENERIC java.lang.IllegalArgumentException`");
        assertThat(hover.indexOf("`DATABASE`"))
            .as("the handlers in the order the author wrote them")
            .isLessThan(hover.indexOf("`VALIDATION`"));
        assertThat(hover.indexOf("`VALIDATION`"))
            .isLessThan(hover.indexOf("`GENERIC java.lang.IllegalArgumentException`"));
    }

    @Test
    void noBlockWithoutAStore() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(DeclarationHovers.compute(
            file, Optional.empty(), new Point(0, "type Fi".length())))
            .isEmpty();
    }

    @Test
    void anExtensionSiteReadsTheTypeItExtends() {
        // Both grains are name-keyed on the type, so an extension whose base declaration lives in
        // another file reads what the base does.
        var file = file("""
            extend type Film {
                length: Int
            }
            """);
        assertThat(hoverAt(TAGGED, file, 0, "extend type Fi".length()))
            .contains("**Is read from** a row of `public.film`");
        assertThat(hoverAt(TAGGED, file, 1, "    leng".length())).contains("**Column** `film.length`");
    }

    // ===== field declarations =====

    @Test
    void aColumnFieldNamesItsColumnAndWhereItsQueryStarts() {
        var file = file("""
            type Film @table(name: "film") {
                name: String @field(name: "title")
            }
            """);
        assertThat(hoverAt(BINDINGS, file, 1, "    nam".length()))
            .contains("`Film.name: String`")
            .contains("A column written: a claim naming it.")
            .contains("**Fetch** reads a column of its parent's row")
            .contains("**Column** `film.title` varchar")
            .contains("not null")
            .contains("**Source** `film`")
            .doesNotContain("TABLE_COLUMN")
            .doesNotContain("**Defects**");
    }

    @Test
    void aColumnMatchedByItsGeneratedNameSaysSo() {
        var file = file("""
            type Twins @table(name: "case_twins") {
                capital: String @field(name: "CAPITAL_CODE")
            }
            """);
        assertThat(hoverAt(COLUMNS, file, 1, "    capi".length()))
            .contains("**Column** `case_twins.Code`")
            .contains("matched by jOOQ name");
    }

    @Test
    void aSpellingNamingNoColumnSaysSoAndCarriesTheDefect() {
        var file = file("""
            type Film @table(name: "film") {
                titel: String
            }
            """);
        assertThat(hoverAt(COLUMNS, file, 1, "    tite".length()))
            .contains("**Column** no column")
            .contains("**Defects** `COLUMN_UNRESOLVED`");
    }

    @Test
    void aFieldThroughAPathNamesItsTargetItsNodeAndItsPath() {
        var split = file("""
            type Film @table(name: "film") {
                languageSplit: Language @splitQuery @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        assertThat(hoverAt(KEYS, split, 1, "    langu".length()))
            .contains("`Film.languageSplit: Language`")
            .contains("**Target** `Language` → `public.language`")
            .contains("**Path** 1 element")
            .doesNotContain("**Column**");
        // The node line belongs to the target, and KEYS' node type is reached from the root.
        var nodes = file("""
            type Query {
                filmNodes: [FilmNode!]!
            }
            """);
        assertThat(hoverAt(KEYS, nodes, 1, "    filmN".length()))
            .contains("**Node** `FilmNode` · id `FilmNode` · keys `film_id`");
    }

    @Test
    void aRootFieldReturningAUnionNamesItsMembersTables() {
        // The producer lifts records of several tables, so the members binding one answer.
        var file = file("""
            type Query {
                stockByLanguage(filter: LanguageStockFilter): [LanguageStock!]!
            }
            """);
        assertThat(hoverAt(UNION_ROOT, file, 1, "    stockBy".length()))
            .contains("**Target** `LanguageStock` → `StockFilm` `public.film`, `StockInventory` `public.inventory`");
    }

    @Test
    void aRoutineAndTheElementsAroundItAreElementsOfThePath() {
        var file = file("""
            type Film @table(name: "film") {
                castRecentFilms(minLength: Int!): [Film!]
                    @reference(path: [{table: "film_actor"}])
                    @routine(name: "films_for_actor", argMapping: "pActorId: $source.actor_id, pMinLength: minLength")
                    @reference(path: [{table: "film"}])
            }
            """);
        assertThat(hoverAt(ROUTINE_PATH, file, 1, "    castR".length()))
            .contains("**Path** 3 elements");
    }

    @Test
    void aDefectAtAPathElementIsTheFields() {
        var file = file("""
            type Film @table(name: "film") {
                wrongSide: String @field(name: "first_name") @reference(path: [{key: "film_actor_actor_id_fkey"}])
            }
            """);
        // Reported at the element, which departs film_actor rather than film.
        assertThat(hoverAt(COLUMNS, file, 1, "    wrong".length()))
            .contains("**Path** 1 element")
            .contains("**Defects** `NO_ROUTE_FROM_DEPARTURE`");
    }

    @Test
    void aNestingTypesFieldReadsTheTableItsParentIsReachedFrom() {
        var file = file("""
            type Details {
                title: String
            }
            """);
        assertThat(hoverAt(COLUMNS, file, 1, "    titl".length()))
            .contains("**Column** `film.title`")
            .contains("**Source** `film`");
    }

    @Test
    void aServiceFieldNamesTheMethodItCalls() {
        var file = file("""
            type Query {
                card: FilmCard @service(service: {className: "no.sikt.graphitron.rewrite.test.backing.FilmService", method: "titleRecord"})
            }
            """);
        assertThat(hoverAt(BACKINGS, file, 1, "    car".length()))
            .contains("**Calls** `@service` `FilmService.titleRecord(")
            .contains("**Fetch** calls a Java method")
            .doesNotContain("**Source**");
    }

    @Test
    void aScalarWithNoSourceTableNamesNoColumn() {
        // Read off the object its producer returns, which is no column to report missing.
        var file = file("""
            type SharedTranslations {
                nb: String
            }
            """);
        assertThat(hoverAt(COLUMNS, file, 1, "    n".length()))
            .contains("`SharedTranslations.nb: String`")
            .doesNotContain("**Column**");
    }

    @Test
    void aConfiguredTagIsWhatGraphitronAdds() {
        var file = file("""
            type Film {
                title: String
            }
            """);
        assertThat(hoverAt(TAGGED, file, 1, "    titl".length()))
            .contains("**Added** `@tag(name: \"catalog\")` (configured)");
    }

    @Test
    void aFieldTheStoreDoesNotKnowGetsNoHover() {
        var file = file("""
            type Unknown {
                mystery: String
            }
            """);
        assertThat(hover(KEYS, file, 1, "    myster".length())).isEmpty();
    }

    // ===== Helpers =====

    private static String hoverAt(String document, FileSnapshot file, int line, int column) {
        return hover(document, file, line, column).orElseThrow();
    }

    private static Optional<String> hover(String document, FileSnapshot file, int line, int column) {
        return FACTS.read(document, graph -> DeclarationHovers.compute(
                file, Optional.of(graph.handle()), new Point(line, column))
            .map(h -> h.getContents().getRight().getValue()));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
