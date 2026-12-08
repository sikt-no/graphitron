package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.completions.FieldCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coverage for {@code @field(name: "...")} column autocomplete. Two things meet at this arm: what the
 * site's members resolve against, which is one read of the store's own relations, and what that table
 * or class then offers, which is a read of the graph's {@code sql_column} or classpath census.
 *
 * <p>Each case reads a fact document whose graph declares the type and field the buffer names: the
 * arm keys its reads on those names, so the buffer only has to place the cursor. The census is the
 * fixture module's real generated jOOQ model, so the candidate set is the one a consumer would see.
 */
class FieldCompletionsTest {

    private static final LspVocabulary VOCAB = BundledVocabulary.get();

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Film bound to film with nothing but its own columns read, FilmCard, FilmBeanView and Contested
     * grounded by producers rather than bound, and Unbacked reached by nothing.
     */
    private static final String BACKING = "scenarios/producer-backing-shapes";
    /** MediaItem, an interface bound to film, and Film, a node over film. */
    private static final String POLYMORPHIC = "scenarios/node-id-instruction-polymorphic";
    /** Missing, bound to no table, and UpperFilm, spelling film in capitals. */
    private static final String SPELLING = "defects/entry-defect-table-spelling";
    /** Film's object fields with no written path, and a written path that arrives nowhere. */
    private static final String COLUMN_TABLE = "undecided/field-column-table";

    @Test
    void columnNameCompletionReturnsTableColumns() {
        String source = """
            type Film @table(name: "film") {
                title: String @field(name: "")
            }
            """;
        // Cursor inside the empty quoted argument value.
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .startsWith("FILM_ID", "TITLE", "DESCRIPTION")
            .contains("LANGUAGE_ID");
    }

    @Test
    void cursorOnFieldDirectiveWithoutEnclosingTableReturnsEmpty() {
        // The type binds no table and no producer grounds it, so the store scopes it to neither a
        // table nor a class and the arm has nothing to offer.
        String source = """
            type Unbacked {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).isEmpty();
    }

    @Test
    void unknownTableReturnsEmpty() {
        // The enclosing type points at a table the catalog does not know, so the binding resolves
        // to nothing and the type is scoped to nothing; an empty answer here is the store agreeing
        // there is nothing to say.
        String source = """
            type Missing @table(name: "no_such_table") {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(SPELLING, source, cursor);

        assertThat(items).isEmpty();
    }

    @Test
    void cursorOutsideNameArgReturnsEmpty() {
        String source = """
            type Film @table(name: "film") {
                title: String @field(name: "title")
            }
            """;
        // Cursor on the @field directive name, not inside the argument.
        int line = 1;
        int col = source.split("\n")[line].indexOf("@field") + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).isEmpty();
    }

    @Test
    void interfaceTypeWithTableDirectiveAlsoResolvesColumns() {
        // @table binds an interface as it binds an object, so the same read answers both.
        String source = """
            interface MediaItem @table(name: "film") {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(POLYMORPHIC, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .contains("FILM_ID", "TITLE");
    }

    /**
     * {@code @node(keyColumns:)} reuses
     * {@link no.sikt.graphitron.lsp.parsing.Behavior.CatalogColumnBinding}
     * via an overlay-delta entry. The candidate set is the columns of the
     * enclosing type's {@code @table}; cursor inside a list-element string
     * literal completes the same way a flat string-valued column slot does.
     */
    @Test
    void nodeKeyColumnsCompletionInsideListLiteralReturnsTableColumns() {
        String source = """
            type Film implements Node @table(name: "film") @node(keyColumns: [""]) {
                id: ID!
            }
            """;
        // Cursor inside the empty quoted element of the list.
        int line = 0;
        int col = source.split("\n")[line].indexOf("[\"") + 2;
        Point cursor = new Point(line, col);

        var items = read(POLYMORPHIC, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .startsWith("FILM_ID", "TITLE", "DESCRIPTION")
            .contains("LANGUAGE_ID");
    }

    /**
     * The store says the parent resolves against a class and which class, and the census says what
     * that class offers: the class is the store's answer for a type a producer of its own grounds,
     * and the candidates are the components a compiler recorded for it.
     */
    @Test
    void recordBackingCompletionReturnsRecordComponents() {
        String source = """
            type FilmCard {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .containsExactly("filmId", "title");
    }

    @Test
    void pojoBackingCompletionReturnsBeanAccessors() {
        String source = """
            type FilmBeanView {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .containsExactly("filmId", "title");
    }

    /**
     * A type the store reaches no single class for offers nothing, which is the reading a contested
     * binding gets everywhere: two producers naming different classes leave a surface with no basis
     * for offering one class's members over the other's.
     */
    @Test
    void contestedBackingCompletionReturnsEmpty() {
        String source = """
            type Contested {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf('"') + 1;
        Point cursor = new Point(line, col);

        var items = read(BACKING, source, cursor);

        assertThat(items).isEmpty();
    }

    // ===== @field(name:) on @reference path field completes terminal-table columns =====

    @Test
    void outputTableWithReferencePathCompletesTerminalTableColumns() {
        // The path's terminal table is where the named column lives, so the dropdown offers its
        // columns and not the enclosing @table's.
        String source = """
            type Film @table(name: "film") {
                languageName: String @field(name: "") @reference(path: [{key: "film_language_id_fkey"}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("@field(name: \"") + "@field(name: \"".length();
        Point cursor = new Point(line, col);

        var items = read("scenarios/projection-unit", source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .contains("LANGUAGE_ID", "NAME")
            .doesNotContain("FILM_ID", "TITLE");
    }

    @Test
    void unresolvedReferencePathCompletionSilentOnLspSide() {
        // The path names a table the catalog does not have, so it reaches nothing. Suggestions from
        // the enclosing type's own table would point the author at the wrong end of the join they
        // are still writing, so the arm offers nothing at all.
        String source = """
            type Film @table(name: "film") {
                nowhere: String @field(name: "") @reference(path: [{table: "no_such_table"}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("@field(name: \"") + "@field(name: \"".length();
        Point cursor = new Point(line, col);

        var items = read("defects/field-target-column", source, cursor);

        assertThat(items).isEmpty();
    }

    // ===== @field(name:) on a @table-interface participant cross-table reference =====
    //              completes the @reference terminal-table columns, not the participant's @table

    @Test
    void participantCrossTableReferenceCompletesTerminalTableColumns() {
        // The enclosing @table is "content" (the participant table) and the field reaches "film"
        // across a single-hop path. A participant is a table like any other here: the path decides,
        // so the dropdown lists FILM's columns rather than CONTENT's.
        String source = """
            type FilmContent implements Content @table(name: "content") @discriminator(value: "FILM") {
                rating: MpaaRating @field(name: "") @reference(path: [{key: "content_film_id_fkey"}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("@field(name: \"") + "@field(name: \"".length();
        Point cursor = new Point(line, col);

        var items = read("scenarios/participant-fields", source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .contains("FILM_ID", "RATING")
            .doesNotContain("CONTENT_ID", "CONTENT_TYPE");
    }

    // ===== @defaultOrder(fields: [{name:}]) completes the element-table columns =====
    //              (the list/connection field's target table), not the enclosing type's @table.

    @Test
    void defaultOrderFieldsCompletesElementTableColumns() {
        // The enclosing @table is "film"; the list field navigates to LANGUAGE. The ordering
        // column named in @defaultOrder lives on LANGUAGE, so the dropdown must list LANGUAGE's
        // columns, never FILM's: the field's named type is bound to a table of its own.
        String source = """
            type Film @table(name: "film") {
                languages: [Language] @defaultOrder(fields: [{name: ""}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("{name: \"") + "{name: \"".length();
        Point cursor = new Point(line, col);

        var items = read(COLUMN_TABLE, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .contains("LANGUAGE_ID", "NAME")
            .doesNotContain("FILM_ID", "TITLE");
    }

    @Test
    void defaultOrderFieldsOnConnectionCompletesElementTableColumns() {
        // @asConnection does not change the element table; the cursor walk still keys the
        // @defaultOrder(fields: [{name:}]) site to FieldSort.name through the stacked directives.
        String source = """
            type Film @table(name: "film") {
                pagedLanguages: [Language] @asConnection @defaultOrder(fields: [{name: ""}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("{name: \"") + "{name: \"".length();
        Point cursor = new Point(line, col);

        var items = read(COLUMN_TABLE, source, cursor);

        assertThat(items).extracting(c -> c.getLabel())
            .contains("LANGUAGE_ID", "NAME")
            .doesNotContain("FILM_ID", "TITLE");
    }

    @Test
    void defaultOrderFieldsOnReferenceSplitQueryCompletesElementTableColumns() {
        // The motivating shape: a @reference + @splitQuery list field. The authored path's terminal
        // element is FILM and so is the named type's own table, so both rules agree; the extra
        // directives must not derail the cursor walk to FieldSort.name.
        String source = """
            type Language @table(name: "language") {
                films: [Film!]! @splitQuery @reference(path: [{key: "film_language_id_fkey"}]) @defaultOrder(fields: [{name: ""}])
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("@defaultOrder(fields: [{name: \"")
            + "@defaultOrder(fields: [{name: \"".length();
        Point cursor = new Point(line, col);

        var items = read(StoreFixture.CENSUS, source, cursor);

        // film carries language_id too, so only language's own NAME tells the two tables apart.
        assertThat(items).extracting(c -> c.getLabel())
            .contains("FILM_ID", "TITLE")
            .doesNotContain("NAME");
    }

    @Test
    void defaultOrderPrimaryKeySiteOffersNoColumns() {
        // Negative: @defaultOrder(primaryKey: true) has no fields object and no name coordinate,
        // so FieldSort.name is never reached; the boolean-arg site must not leak column candidates.
        String source = """
            type Film @table(name: "film") {
                languages: [Language] @defaultOrder(primaryKey: )
            }
            """;
        int line = 1;
        int col = source.split("\n")[line].indexOf("primaryKey: ") + "primaryKey: ".length();
        Point cursor = new Point(line, col);

        var items = read(COLUMN_TABLE, source, cursor);

        assertThat(items).isEmpty();
    }

    /**
     * The name a directive spells and the name the database declares need not agree on case, so the
     * census is matched case-insensitively, as the incumbent projection's lookup was.
     */
    @Test
    void theTableNameMatchesCaseInsensitively() {
        String source = """
            type UpperFilm @table(name: "FILM") {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        Point cursor = new Point(line, source.split("\n")[line].indexOf('"') + 1);

        var items = read(SPELLING, source, cursor);

        assertThat(items).extracting(CompletionItem::getLabel).contains("FILM_ID", "TITLE");
    }

    /**
     * The detail line is the Java type jOOQ binds the column to, which is the fact hover wanted and
     * the projection dropped, plus the column's nullability. Both are read off the census rather
     * than off any live handle, which is what makes them available at all outside a codegen scope.
     */
    @Test
    void theDetailIsTheBindingTypeAndNullability() {
        String source = """
            type Film @table(name: "film") {
                title: String @field(name: "")
            }
            """;
        int line = 1;
        Point cursor = new Point(line, source.split("\n")[line].indexOf('"') + 1);

        var items = read(BACKING, source, cursor);

        assertThat(detailOf(items, "FILM_ID")).isEqualTo("java.lang.Integer");
        assertThat(detailOf(items, "DESCRIPTION")).isEqualTo("java.lang.String (nullable)");
    }

    /**
     * The generated field's Javadoc documents the candidate, joined by the table class FQN the
     * catalog walk captured. This is the arm the FQN capture exists for: the generated package is
     * outside the class census by design, so nothing else in the store reaches these declarations.
     *
     * <p>Its own store, because it parses sources into the family the other cases leave empty.
     *
     * <p>Both halves of the column grain's precedence land here, and it inverts the table grain's:
     * the database comment is the fallback and the generated field's Javadoc displaces it once
     * parsed. That ordering is deliberate, because a generated field's Javadoc carries the qualified
     * column name <em>and</em> the database comment where one exists, so it is the richer of the two;
     * jOOQ writes {@code film_id}'s as "The column public.film.film_id. Surrogate key, stable across
     * catalogue imports." The fixture's hand-written stand-in below carries only the first sentence,
     * which is what makes the displacement observable at all.
     */
    @Test
    void theGeneratedFieldJavadocDocumentsTheColumn(@TempDir Path tmp) {
        String source = """
            type Foo @table(name: "film") {
                bar: Int @field(name: "")
            }
            """;
        int line = 1;
        Point cursor = new Point(line, source.split("\n")[line].indexOf('"') + 1);

        try (var fixture = StoreFixture.held().ofCatalog(tmp, source)) {
            assertThat(documentationOf(
                run(fixture.handle(), source, cursor), "FILM_ID"))
                .as("nothing parsed yet, so the database comment is what documents the column")
                .isEqualTo("Surrogate key, stable across catalogue imports.");

            fixture.withJavaSource(tmp.resolve("generated"), fixture.tableClassFqn("film"), """
                public class Film {
                    /** The column <code>public.film.film_id</code>. */
                    public final Object FILM_ID = null;
                }
                """);

            assertThat(documentationOf(
                run(fixture.handle(), source, cursor), "FILM_ID"))
                .as("the generated field's Javadoc displaces the comment, inverting the table grain")
                .isEqualTo("The column <code>public.film.film_id</code>.");
        }
    }

    /**
     * A column the database declares no comment on documents nothing until its generated field is
     * parsed. The counterpart to the case above, and the reason absence is still meaningful at this
     * grain: {@code film.release_year} carries no comment, so an empty popup here is the fallback
     * being genuinely empty rather than a precedence quietly answering.
     */
    @Test
    void aCommentlessColumnDocumentsNothingUntilItsFieldIsParsed(@TempDir Path tmp) {
        String source = """
            type Foo @table(name: "film") {
                bar: Int @field(name: "")
            }
            """;
        int line = 1;
        Point cursor = new Point(line, source.split("\n")[line].indexOf('"') + 1);

        try (var fixture = StoreFixture.held().ofCatalog(tmp, source)) {
            assertThat(documentationOf(
                run(fixture.handle(), source, cursor), "RELEASE_YEAR"))
                .isEmpty();
        }
    }

    private static String detailOf(List<CompletionItem> items, String label) {
        return itemNamed(items, label).getDetail();
    }

    private static String documentationOf(List<CompletionItem> items, String label) {
        var documentation = itemNamed(items, label).getDocumentation();
        return documentation == null ? "" : documentation.getRight().getValue();
    }

    private static CompletionItem itemNamed(List<CompletionItem> items, String label) {
        return items.stream().filter(i -> label.equals(i.getLabel())).findFirst()
            .orElseThrow(() -> new AssertionError("no candidate labelled " + label));
    }

    /** Runs the arm over {@code path}'s graph, the buffer naming a type and field it declares. */
    private static List<CompletionItem> read(String path, String source, Point cursor) {
        return FACTS.read(path, graph -> run(graph.handle(), source, cursor));
    }

    private static List<CompletionItem> run(StoreHandle store, String source, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        var locOpt = VOCAB.locateAt(directive, cursor, bytes);
        if (locOpt.isEmpty()) return List.of();
        var context = CompletionContext.from(locOpt.get(), bytes);
        return FieldCompletions.generate(VOCAB, store, context, directive, cursor, bytes);
    }

}
