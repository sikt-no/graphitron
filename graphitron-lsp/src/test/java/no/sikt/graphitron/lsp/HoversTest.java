package no.sikt.graphitron.lsp;

import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.lsp.hover.Hovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.MarkupKind;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import io.github.treesitter.jtreesitter.Point;

import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Per-directive hover content. Cursor inside a known argument value surfaces catalog metadata as
 * Markdown; a name token or a value nothing resolves falls back to the captured SDL's docstring for
 * the coordinate, and a coordinate nothing describes produces no hover at all.
 *
 * <p>Every case reads a fact document but the four whose subject is a doc comment: those join to the
 * {@code java_} family, which a document's graph does not carry, so they read a store of their own
 * with the sources parsed into it.
 */
class HoversTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The class the Java-side arms hover on, present in the census and declared in a source file. */
    private static final String SERVICE = "no.sikt.graphitron.rewrite.test.services.FilmCatalogService";
    /** A service compiled without {@code -parameters}, whose {@code list} carries no parameter name. */
    private static final String NAMELESS = "no.sikt.graphitron.rewrite.test.nameless.NamelessService";

    /** A graph over the corpus and the catalog, multischema's two event tables among it. */
    private static final String CENSUS = StoreFixture.CENSUS;
    /** A graph whose classpath is one library alone, so the corpus's classes are unknown to it. */
    private static final String LIBRARY_ONLY = "defects/type-backing-partition-library-named";
    /** Types a producer grounds on a record, a bean and a row class. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";
    /** A directive the author declared with a docstring of its own. */
    private static final String AUTHORED_DIRECTIVES = "scenarios/directive-deprecation";
    /** {@code Film} a node with a type id and a key column written, beside table types that are not. */
    private static final String NODES = "scenarios/condition-unit-shapes";
    /** The sites whose column names resolve against a table other than their parent's. */
    private static final String SITE_TABLES = "undecided/field-column-table";
    /** Film.namedAndComputed claims the column title and an expression at once, a stored conflict. */
    private static final String CLAIMS_CONFLICT = "defects/claims-conflict";
    /** A discriminated participant reading a column of film across a key. */
    private static final String PARTICIPANTS = "scenarios/participant-fields";

    @TempDir
    static Path tmp;

    /** The store the doc-comment cases parse sources into; see the class comment. */
    private static StoreFixture withSources;

    /**
     * The corpus and the catalog, as every document reads them, plus the parsed sources that carry
     * the doc comments: a {@code FilmCatalogService} source, and the film table's generated class with
     * a Javadoc of its own, since the fixture database's comment is the other description a table has.
     */
    @BeforeAll
    static void capture() {
        withSources = StoreFixture.held().ofCatalog(tmp, "type Query { placeholder: Int }\n",
            ClasspathCorpus.entries());
        withSources.withJavaSource(tmp.resolve("src"), SERVICE, """
            /** Lists films from the catalog. */
            public class FilmCatalogService {
                /** Returns the first N films. */
                public Object list(int limit) { return null; }
                /** One page of films. */
                public Object page(Object film) { return null; }
                /** One page of films, capped. */
                public Object page(Object film, int limit) { return null; }
            }
            """);
        withSources.withJavaSource(tmp.resolve("src"), withSources.tableClassFqn("film"), """
            /** Movies the rental store carries. */
            public class Film {
            }
            """);
    }

    @AfterAll
    static void closeStore() {
        withSources.close();
    }

    @Test
    void tableHoverShowsTableMetadata() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int
            }
            """);
        // Cursor inside the "film" string value.
        var pos = pointAt(file, 0, "film");

        var hover = hoverWithSources(file, pos).orElseThrow();

        var md = hover.getContents().getRight().getValue();
        assertThat(md).contains("**Table** `film`");
        // The table arm's precedence, with both sources answering: film carries a database comment
        // and the fixture parsed a Javadoc onto its generated class, and the comment is what shows.
        // For a table the generated Javadoc names the table back at the reader, so the comment is
        // the one somebody wrote on purpose. The column arm inverts this.
        assertThat(md)
            .as("the database comment wins over the generated class Javadoc at the table grain")
            .contains("One film in the rental catalogue.")
            .doesNotContain("Movies the rental store carries.");
        // Both counts are correlated subselects on the table's own row rather than a fetched list.
        assertThat(md).containsPattern("\\d+ columns, \\d+ references\\.");
        assertThat(hover.getContents().getRight().getKind()).isEqualTo(MarkupKind.MARKDOWN);
    }

    @Test
    void tableHoverWithUnknownTableReturnsEmpty() {
        var file = file("""
            type Foo @table(name: "MISSING") {
                bar: Int
            }
            """);
        var pos = pointAt(file, 0, "MISSING");

        assertThat(hoverAt(file, pos)).isEmpty();
    }

    /**
     * A table name two schemas both declare is answered for both. {@code sql_table} records every
     * table every schema declares and calls resolving an unqualified name a derivation, so the arm
     * reports rather than picks; the projection answered from whichever table its list held first.
     */
    @Test
    void aTableNameTwoSchemasDeclareHoversAsBoth() {
        var file = file("""
            type Foo @table(name: "event") {
                bar: Int
            }
            """);
        var pos = pointAt(file, 0, "event");

        assertThat(markdownAt(file, pos)).contains("**Table** `event`")
            .contains("In schema `multischema_a`:")
            .contains("In schema `multischema_b`:");
    }

    @Test
    void fieldHoverShowsColumnMetadata() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        var md = markdownAt(file, pos);

        assertThat(md).contains("**Column** `title`");
        assertThat(md).contains("on `film`");
        // Both of the column's types, because the census carries both and neither derives from the
        // other. The projection carried only the second, under a name calling it a GraphQL type.
        assertThat(md).contains("SQL type: `varchar`");
        assertThat(md).contains("Java type: `java.lang.String`");
        assertThat(md).contains("not null");
    }

    /**
     * Either of the column's two names resolves it. The census carries the SQL name and the
     * generated jOOQ name, and a directive may be written either way; the projection held only the
     * jOOQ name, so it answered a SQL spelling at all only where the two agree up to case.
     */
    @Test
    void columnHoverAnswersTheGeneratedNameToo() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "TITLE")
            }
            """);
        var pos = pointAt(file, 1, "TITLE");

        assertThat(markdownAt(file, pos))
            // The heading is the SQL name whichever spelling was typed: it is the column's
            // coordinate, and the generated name is a fact about generated code.
            .contains("**Column** `title` on `film`");
    }

    /**
     * That the parent resolves against a class, and which one, comes from the store: a producer in the
     * document grounds {@code FilmCard} on a record, with no SDL directive saying so. What the class
     * offers comes from the census, so the rendered type is the one a compiler recorded for the
     * component rather than one this test chose.
     */
    @Test
    void fieldHoverOnRecordBackingShowsComponentMetadata() {
        var file = file("""
            type FilmCard {
                bar: Int @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        var md = markdownIn(BACKINGS, file, pos);

        assertThat(md).contains("**title**").contains("`String`");
    }

    /**
     * Without a store the member hover renders nothing, which is the same posture every other
     * census-backed arm takes: both the binding and the class's members are facts, and a surface
     * with no access to the facts declines rather than guessing.
     */
    @Test
    void fieldHoverOnRecordBackingIsSilentWithoutAStore() {
        var file = file("""
            type FilmCard {
                bar: Int @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        assertThat(hoverWithoutStore(file, pos)).isEmpty();
    }

    @Test
    void referenceKeyHoverShowsForeignKeyDirection() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        var pos = pointAt(file, 1, "film_language_id_fkey");

        var md = markdownAt(file, pos);

        assertThat(md).contains("**Foreign key** `film_language_id_fkey`");
        assertThat(md).contains("`film` → `language`");
        // The other namespace the value resolves in, named rather than assumed known.
        assertThat(md).contains("Also resolves under the generated constant `FILM__FILM_LANGUAGE_ID_FKEY`.");
    }

    /** A table's own primary key names the identity join a same-table field writes. */
    @Test
    void referenceKeyHoverNamesATablesOwnPrimaryKey() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int @reference(path: [{key: "film_pkey"}])
            }
            """);
        var pos = pointAt(file, 1, "film_pkey");

        var md = markdownAt(file, pos);

        assertThat(md).contains("**Primary key** `film_pkey`");
        assertThat(md).contains("`film`'s primary key, joining each row to itself");
    }

    /**
     * The generated constant is the other spelling {@code key:} resolves, and the one the projection
     * matched exclusively and case-sensitively. Both namespaces answer here, as they do in the
     * generator's own resolver.
     */
    @Test
    void referenceKeyHoverAnswersTheGeneratedConstantToo() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int @reference(path: [{key: "FILM__FILM_LANGUAGE_ID_FKEY"}])
            }
            """);
        var pos = pointAt(file, 1, "FILM__FILM_LANGUAGE_ID_FKEY");

        assertThat(markdownAt(file, pos)).contains("`film` → `language`");
    }

    /**
     * A constraint name two schemas both declare is answered for both, each with the schema that
     * tells them apart. A qualified spelling binds hard, as it does in the resolver: it is scoped to
     * the declaring table's schema rather than widening the set.
     */
    @Test
    void aKeyNameTwoSchemasDeclareHoversAsBoth() {
        var file = file("""
            type Foo @table(name: "note") {
                bar: Int @reference(path: [{key: "note_event_fk"}])
            }
            """);
        var pos = pointAt(file, 1, "note_event_fk");

        assertThat(markdownAt(file, pos)).contains("**Foreign key** `note_event_fk`")
            .contains("(schema `multischema_a`)")
            .contains("(schema `multischema_b`)");

        var qualified = file("""
            type Foo @table(name: "note") {
                bar: Int @reference(path: [{key: "multischema_b.note_event_fk"}])
            }
            """);
        assertThat(markdownAt(qualified, pointAt(qualified, 1, "multischema_b.note_event_fk")))
            .doesNotContain("multischema_a");
    }

    @Test
    void referenceTableHoverShowsTableMetadata() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int @reference(path: [{table: "language"}])
            }
            """);
        var pos = pointAt(file, 1, "language");

        assertThat(markdownAt(file, pos)).contains("**Table** `language`");
    }

    /**
     * The docstring arms read the store like every other arm, which costs the one thing the bundled
     * registry gave for free: a session that has captured nothing has no docstring to render either.
     * The bundled definitions are rows, and that is the item's own rule rather than a regression to
     * work around inside the arm.
     */
    @Test
    void aDocstringArmAnswersNothingWithoutAStore() {
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int
            }
            """);
        var pos = new Point(0, "type Foo @t".length());

        assertThat(hoverWithoutStore(file, pos)).isEmpty();
        assertThat(markdownAt(file, pos)).isNotBlank();
    }

    @Test
    void cursorOnUnknownColumnReturnsEmpty() {
        var file = file("""
            type Film @table(name: "film") {
                bar: Int @field(name: "MISSING")
            }
            """);
        var pos = pointAt(file, 1, "MISSING");

        assertThat(hoverAt(file, pos)).isEmpty();
    }

    private static Point pointAt(FileSnapshot file, int line, String token) {
        String source = new String(file.source(), java.nio.charset.StandardCharsets.UTF_8);
        var lines = source.split("\n");
        int col = lines[line].indexOf(token);
        if (col < 0) {
            throw new AssertionError("token '" + token + "' not on line " + line + ": " + lines[line]);
        }
        // Land on the middle of the token so we are unambiguously inside it.
        return new Point(line, col + Math.max(1, token.length() / 2));
    }

    @Test
    void serviceClassHoverShowsClassFqn() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(SERVICE));

        assertThat(markdownAt(file, pointAt(file, 1, "FilmCatalogService")))
            .contains("**Class** `no.sikt.graphitron.rewrite.test.services.FilmCatalogService`");
    }

    @Test
    void aClassNoGraphOfThisSessionsHasWalkedHoversAsUnknown() {
        // The census is a graph's own. This graph's classpath is a library that does not carry the
        // corpus's classes, though it captured the same bundled directives, so the class arm declines
        // and the coordinate's docstring answers: an FQN a sibling module compiled is as unknown here
        // as one nothing compiled at all.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(SERVICE));
        var pos = pointAt(file, 1, "FilmCatalogService");

        var md = markdownIn(LIBRARY_ONLY, file, pos);
        assertThat(md).doesNotContain("**Class**");
        assertThat(md).isNotBlank();
    }

    @Test
    void recordClassName_carveOut_noLiveBindingHover() {
        // @record is deprecated and ignored, so hovering its className shows no live-binding
        // "**Class**" hover even when the class resolves in the catalog. It falls through to the SDL
        // docstring on the shared ExternalCodeReference.className coordinate (the carve-out gates on
        // the enclosing directive name; the same coordinate under @enum/@service still hovers the class).
        var file = file("""
            input FooInput @record(record: {className: "no.sikt.graphitron.rewrite.test.services.FilmBlurb"}) {
                bar: Int
            }
            """);
        var md = markdownAt(file, pointAt(file, 0, "FilmBlurb"));
        assertThat(md).doesNotContain("**Class**");
        assertThat(md).isNotBlank();
    }

    @Test
    void unknownServiceClassFallsBackToSdlDocstring() {
        // Hover on a known coordinate without a richer
        // catalog match falls through to the SDL docstring on the
        // coordinate's parsed definition. ExternalCodeReference.className's
        // description in directives.graphqls describes what className means;
        // this is more useful than the previous silent-empty.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "com.example.Missing", method: "list"})
            }
            """);

        // The SDL docstring on ExternalCodeReference.className is non-empty
        // and references either "klassen" (Norwegian) or className itself.
        assertThat(markdownAt(file, pointAt(file, 1, "Missing"))).isNotBlank();
    }

    @Test
    void serviceClassHoverShowsJavadocWhenPresent() {
        // The doc comment is a join to the java-source family by name: the classpath census carries
        // no Javadoc by design, and the source parse is what a hover body renders.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(SERVICE));

        var md = markdownWithSources(file, pointAt(file, 1, "FilmCatalogService"));
        assertThat(md).contains("**Class** `no.sikt.graphitron.rewrite.test.services.FilmCatalogService`");
        assertThat(md).contains("Lists films from the catalog.");
    }

    @Test
    void serviceMethodHoverShowsJavadocWhenPresent() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(SERVICE));

        var md = markdownWithSources(file, pointAt(file, 1, "list"));
        assertThat(md).contains("**Method** `list`");
        assertThat(md).contains("Returns the first N films.");
        assertThat(md).contains("List<FilmRecord> list(int limit)");
    }

    /**
     * The signature is spelled the way the author wrote it. A hover that said {@code List} where the
     * source says {@code List<FilmRecord>} was showing the erasure the descriptor carries, which tells an
     * author less than the line they are hovering over; the census carries the declared form beside
     * it for exactly this.
     */
    @Test
    void serviceMethodHoverShowsTheDeclaredSignatureRatherThanItsErasure() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(SERVICE));

        var md = markdownAt(file, pointAt(file, 1, "list"));
        assertThat(md).contains("**Method** `list`");
        assertThat(md).contains("`no.sikt.graphitron.rewrite.test.services.FilmCatalogService`");
        assertThat(md).contains("List<FilmRecord> list(int limit)");
        assertThat(md).doesNotContain("List list(int limit)");
    }

    @Test
    void everyOverloadOfTheNamedMethodIsShownWithItsOwnDoc() {
        // SDL names a method by name alone, so the hover cannot pick an overload without inventing
        // a rule. Both signatures show, in descriptor order, and each carries the doc comment its
        // own arity's declaration has: the arity is what the classfile and the source parse can be
        // joined on at all.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "page"})
            }
            """.formatted(SERVICE));

        var md = markdownWithSources(file, pointAt(file, 1, "page"));
        assertThat(md).contains("Object page(Object film)");
        assertThat(md).contains("Object page(Object film, int limit)");
        assertThat(md).containsSubsequence("One page of films.", "One page of films, capped.");
    }

    @Test
    void methodHoverWithNullParameterNamesShowsArgPlaceholderAndWarning() {
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "list"})
            }
            """.formatted(NAMELESS));

        var md = markdownAt(file, pointAt(file, 1, "list"));
        assertThat(md).contains("List<String> list(int arg0)");
        assertThat(md).contains("-parameters");
    }

    @Test
    void serviceMethodHoverWithUnknownMethodFallsBackToSdlDocstring() {
        // Same shape as unknownServiceClassFallsBackToSdlDocstring: the
        // method-on-class lookup misses, so hover falls through to
        // ExternalCodeReference.method's SDL docstring.
        var file = file("""
            type Query {
                x: Int @service(service: {className: "%s", method: "missing"})
            }
            """.formatted(SERVICE));

        assertThat(markdownAt(file, pointAt(file, 1, "missing"))).isNotBlank();
    }

    // ---- directives an author declared: the same relations, read the same way. ----

    /**
     * Cursor on the {@code @sortBy} identifier itself. Nothing about this arm knows the directive is
     * the author's rather than graphitron's: capture wrote both definitions into
     * {@code graphql_directive}, and the incumbent's bundled-versus-user fork had nothing left to
     * decide once the projection stopped being the user side's only home.
     */
    @Test
    void aDirectiveAnAuthorDeclaredHoversOnItsOwnDocstring() {
        var file = file("""
            type Query {
                customers: [String!]! @sortBy(index: "admin")
            }
            """);
        var pos = new Point(1, lineSource(file, 1).indexOf("@sortBy") + 2);

        assertThat(markdownIn(AUTHORED_DIRECTIVES, file, pos))
            .contains("Connect this enum value to a sorting specification.");
    }

    /**
     * A bundled directive's argument name answers too, which the incumbent declined: its arg-name arm
     * was gated on the user-shaped projection, so hovering {@code typeName:} said nothing while
     * hovering the value beside it resolved the node. One relation describes both, so there is no gate
     * left to state, and the two positions now give the two different answers they should.
     */
    @Test
    void anArgumentOfABundledDirectiveHoversOnItsDocstringToo() {
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Film")): Int
            }
            """);
        var pos = new Point(1, lineSource(file, 1).indexOf("typeName:") + 1);

        assertThat(markdownAt(file, pos))
            .contains("Name of the type the ID belongs to")
            .doesNotContain("**Node**");
    }

    /** A directive no capture read has no row, and absence is the answer. */
    @Test
    void aDirectiveNoCaptureReadHoversAsNothing() {
        var file = file("""
            type Query {
                customers: [String!]! @missing(role: "admin")
            }
            """);
        var pos = new Point(1, lineSource(file, 1).indexOf("@missing") + 2);

        assertThat(hoverAt(file, pos)).isEmpty();
    }

    /**
     * An argument name no definition declares hovers as nothing. The incumbent reached the same
     * answer by a precedence rule, refusing to let a snapshot's shadow {@code @table} describe an
     * argument the bundled definition has none of; the store has no shadow to prefer against, since a
     * redeclaration of a bundled directive loses at registry admission before capture sees it.
     */
    @Test
    void anArgNameNoDefinitionDeclaresHoversAsNothing() {
        var file = file("""
            type Foo @table(extraArg: "x", name: "film") {
                bar: Int
            }
            """);
        var pos = new Point(0, lineSource(file, 0).indexOf("extraArg:") + 1);

        assertThat(hoverAt(file, pos)).isEmpty();
    }

    @Test
    void bundledDirectiveNameHover_returnsBundledDescription() {
        // Pins the bundled side-benefit explicitly: hovering on @table's own name token surfaces the
        // captured description of the bundled definition, not the table-binding catalog content
        // (that requires the cursor on the name: arg's value).
        var file = file("""
            type Foo @table(name: "film") {
                bar: Int
            }
            """);
        int line = 0;
        int col = lineSource(file, line).indexOf("@table") + 2;
        var pos = new Point(line, col);

        var hover = hoverAt(file, pos).orElseThrow();
        var md = hover.getContents().getRight().getValue();
        assertThat(md).isNotBlank();
        // The bundled description, not the catalog-table renderer's output.
        assertThat(md).doesNotContain("**Table** `film`");
    }

    // @node(keyColumns:) and @nodeId(typeName:) hover.

    @Test
    void nodeKeyColumnsHover_insideListElement_showsColumnMetadata() {
        // Cursor inside the second element of the list. The rangeNode
        // should be the element, not the enclosing list_value;
        // valueNodeFor descends into list_value to honour
        // "Leaf.valueNode is the scalar value node" universally.
        var file = file("""
            type Film implements Node @table(name: "film") @node(keyColumns: ["film_id", "title"]) {
                id: ID
            }
            """);
        var pos = pointAt(file, 0, "title");

        var md = markdownIn(NODES, file, pos);

        assertThat(md).contains("**Column** `title`");
        assertThat(md).contains("on `film`");
    }

    @Test
    void nodeIdTypeNameHover_resolvesTypeIdAndKeyColumns() {
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Film")): Int
            }
            """);
        var pos = pointAt(file, 1, "Film");

        var md = markdownIn(NODES, file, pos);

        assertThat(md).contains("**Node** `Film`");
        assertThat(md).contains("TypeId: `F`");
        // The key column, typed from the node type's own table. The projection looked a key column
        // up across every table in the catalog and took the first hit, which on a name as common as
        // "id" answered from whichever table came first.
        assertThat(md).contains("- `film_id` (`java.lang.Integer`)");
    }

    /**
     * A type no {@code @node} declaration names has nothing to say about node identity, and the
     * fall-through leaves the SDL docstring to answer for the coordinate.
     */
    @Test
    void nodeIdTypeNameHover_forATypeThatIsNotANode_fallsBackToTheDocstring() {
        var file = file("""
            type Query {
                x(id: ID @nodeId(typeName: "Language")): Int
            }
            """);
        var pos = pointAt(file, 1, "Language");

        assertThat(markdownIn(NODES, file, pos)).doesNotContain("**Node**").isNotBlank();
    }

    private static String lineSource(FileSnapshot file, int line) {
        String source = new String(file.source(), java.nio.charset.StandardCharsets.UTF_8);
        return source.split("\n")[line];
    }


    // ===== @field(name:) on a field whose site resolves against another table =====

    @Test
    void outputTableWithReferencePathHoversOnTerminalTableColumn() {
        // The column named here lives on the path's terminal table, so that is the table the hover
        // renders it on.
        var file = file("""
            type Film @table(name: "film") {
                actorName: String @field(name: "last_update") @reference(path: [{table: "film_actor"}, {table: "actor"}])
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        var md = markdownIn(SITE_TABLES, file, pos);

        assertThat(md).contains("**Column** `last_update`");
        assertThat(md).contains("on `actor`");
    }

    @Test
    void unresolvedReferencePathHoverSilentOnLspSide() {
        // The path names a table the catalog does not have, so it reaches nothing. The hover stays
        // silent and the editor falls through to the SDL docstring, rather than printing column
        // metadata pulled off the enclosing type's own table.
        var file = file("""
            type Film @table(name: "film") {
                nowhere: String @field(name: "last_update") @reference(path: [{table: "no_such_table"}])
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        assertThat(hoverIn(SITE_TABLES, file, pos)).isEmpty();
    }

    @Test
    void aWrittenPathNoJoinPathReachesHoversSilent() {
        // The path ends on film_actor, short of Actor's own table, so no join path lands and the site
        // is silent. The column exists on film, film_actor and actor alike, so any table standing in
        // would have rendered it.
        var file = file("""
            type Film @table(name: "film") {
                credits: Actor @field(name: "last_update") @reference(path: [{table: "film_actor"}])
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        assertThat(hoverIn(SITE_TABLES, file, pos)).isEmpty();
    }

    @Test
    void anInputFieldsWrittenPathHoversOnTheTableItsJoinPathLandsOn() {
        // An input field's written path is read the same way an output field's is: the column renders
        // on the table the path lands on, not on film, which the filter's field type reaches from.
        var file = file("""
            input FilmFilter {
                languageName: String @field(name: "last_update") @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        var md = markdownIn(SITE_TABLES, file, pos);

        assertThat(md).contains("**Column** `last_update`");
        assertThat(md).contains("on `language`");
        assertThat(md).doesNotContain("on `film`");
    }

    @Test
    void aServiceFieldsWrittenColumnHoversSilent() {
        // A @service scalar is produced by its method and reads no column, which the store states by
        // writing it no column and a producer of its own: the parent's film does not answer for the
        // name written on it.
        var file = file("""
            type Film @table(name: "film") {
                contestedTitle: String @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        assertThat(hoverIn(SITE_TABLES, file, pos)).isEmpty();
    }

    @Test
    void aColumnClaimBesideAnExpressionHoversSilent() {
        // Two claims on one field, a column and an expression, are a conflict the store states as a
        // defect; it binds the field to no column, and the hover names none.
        var file = file("""
            type Film @table(name: "film") {
                namedAndComputed: String @field(name: "title")
            }
            """);
        var pos = pointAt(file, 1, "title");

        assertThat(hoverIn(CLAIMS_CONFLICT, file, pos)).isEmpty();
    }

    @Test
    void producerClaimsThatDisagreeHoverSilent() {
        // Two producers claim the field and exclude each other: the site is silent rather than the
        // parent's film standing in for it.
        var file = file("""
            type Film @table(name: "film") {
                contested: String @field(name: "last_update") @reference(path: [{table: "language"}])
                    @service(service: {className: "no.example.Svc", method: "get"})
                    @externalField(reference: {className: "no.example.Fields", method: "rating"})
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        assertThat(hoverIn(SITE_TABLES, file, pos)).isEmpty();
    }

    @Test
    void participantCrossTableReferenceHoversOnTerminalTableColumn() {
        // The enclosing @table is "content" (the participant table) and the field reaches "rating"
        // across a single-hop path. A participant is a table like any other here: the path decides,
        // so the hover renders the column on "film".
        var file = file("""
            type FilmContent implements Content @table(name: "content") @discriminator(value: "FILM") {
                rating: MpaaRating @reference(path: [{key: "content_film_id_fkey"}]) @field(name: "RATING")
            }
            """);
        var pos = pointAt(file, 1, "RATING");

        var md = markdownIn(PARTICIPANTS, file, pos);

        assertThat(md).contains("**Column** `rating`");
        assertThat(md).contains("on `film`");
        assertThat(md).doesNotContain("on `content`");
    }

    @Test
    void defaultOrderFieldNameHoversOnElementTableColumn() {
        // The enclosing @table is "film"; the list field navigates to "language". The ordering
        // column "last_update" lives on the element table, so the hover must render it on "language",
        // not "film": the field's named type is bound to a table of its own.
        var file = file("""
            type Film @table(name: "film") {
                languages: [Language] @defaultOrder(fields: [{name: "last_update"}])
            }
            """);
        var pos = pointAt(file, 1, "last_update");

        var md = markdownIn(SITE_TABLES, file, pos);

        assertThat(md).contains("**Column** `last_update`");
        assertThat(md).contains("on `language`");
        assertThat(md).doesNotContain("on `film`");
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }

    /**
     * Hover with no store at all, which is what a document whose graph was never captured gets.
     * Every arm reads facts, so nothing here has anything to answer with.
     */
    private static Optional<Hover> hoverWithoutStore(FileSnapshot file, Point pos) {
        return Hovers.compute(file, Optional.empty(), pos);
    }

    /** Hover against {@code document}'s graph, inside one read of it. */
    private static Optional<Hover> hoverIn(String document, FileSnapshot file, Point pos) {
        return FACTS.read(document, graph -> Hovers.compute(file, Optional.of(graph.handle()), pos));
    }

    /** The markdown of a hover that must exist, against {@code document}'s graph. */
    private static String markdownIn(String document, FileSnapshot file, Point pos) {
        return hoverIn(document, file, pos).orElseThrow().getContents().getRight().getValue();
    }

    /** Hover against the census document, which carries the corpus and the catalog. */
    private static Optional<Hover> hoverAt(FileSnapshot file, Point pos) {
        return hoverIn(CENSUS, file, pos);
    }

    /** The markdown of a hover that must exist, against the census document. */
    private static String markdownAt(FileSnapshot file, Point pos) {
        return markdownIn(CENSUS, file, pos);
    }

    /** Hover against the store the doc-comment sources were parsed into. */
    private static Optional<Hover> hoverWithSources(FileSnapshot file, Point pos) {
        return Hovers.compute(file, Optional.of(withSources.handle()), pos);
    }

    /** The markdown of a hover that must exist, against the store the sources were parsed into. */
    private static String markdownWithSources(FileSnapshot file, Point pos) {
        return hoverWithSources(file, pos).orElseThrow().getContents().getRight().getValue();
    }
}
