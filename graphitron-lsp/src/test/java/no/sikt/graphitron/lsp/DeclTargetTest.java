package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.DeclarationFacts;
import no.sikt.graphitron.lsp.facts.TypeBackingClass;
import no.sikt.graphitron.lsp.parsing.DeclTarget;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@link DeclTarget} resolver go-to-definition jumps through: which declaration an SDL coordinate
 * names, from what the store says it resolves against, per scope. Every case reads a fact document's
 * graph: {@code scenarios/producer-backing-shapes} for the table binding and the types a producer
 * grounds on a record, a bean and a table's row type, {@code undecided/type-backing-conflict} for a
 * table-bound type a producer also grounds on a class, {@code scenarios/field-key-row} for a field
 * whose own {@code @service} names a method, and {@code scenarios/field-path-routine-step} for one
 * whose {@code @routine} names a generated call. Where each target jumps is
 * {@code DeclarationDefinitionsTest}'s.
 */
class DeclTargetTest {

    private static final String SHAPES = "scenarios/producer-backing-shapes";
    private static final String KEY_ROW = "scenarios/field-key-row";
    private static final String ROUTINE_STEP = "scenarios/field-path-routine-step";
    private static final String WITHOUT_CATALOG = "scenarios/result-handed-record";
    /** Film bound to film and grounded by a producer on a holder class too. */
    private static final String CONFLICT = "undecided/type-backing-conflict";

    private static final String RECORD = "no.sikt.graphitron.rewrite.test.backing.TitleRecord";
    private static final String BEAN = "no.sikt.graphitron.rewrite.test.backing.TitleBean";
    private static final String CARD = "no.sikt.graphitron.rewrite.test.backing.TitleCard";
    private static final String HOLDER = "no.sikt.graphitron.rewrite.test.services.FilmBlurbHolder";
    private static final String FILM_SERVICE = "no.sikt.graphitron.rewrite.test.services.FilmService";
    private static final String JOOQ_RECORD =
        "no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord";
    /** The generated convenience class a {@code @routine} field's call surface lives on. */
    private static final String ROUTINES_CLASS = "no.sikt.graphitron.rewrite.test.jooq.public_.Routines";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    // ===== resolver: SDL coordinate -> named declaration =====

    @Test
    void typeNameResolvesPerScope() {
        var film = new DeclTarget.CatalogTable("film", tableClassFqn(SHAPES, "film"));
        assertThat(target(SHAPES, type("Film"))).isEqualTo(film);
        assertThat(target(SHAPES, type("FilmCard")))
            .isEqualTo(new DeclTarget.SourceClass(RECORD));
        assertThat(target(SHAPES, type("FilmBeanView")))
            .isEqualTo(new DeclTarget.SourceClass(BEAN));
        // A type grounded on the row type of a table names that table, not the generated class as
        // a class: the same declaration the @table-bound type above resolves to.
        assertThat(target(SHAPES, type("FilmRow"))).isEqualTo(film);
        assertThat(target(SHAPES, type("Query"))).isInstanceOf(DeclTarget.None.class);
        assertThat(target(SHAPES, type("Unknown"))).isInstanceOf(DeclTarget.None.class);
    }

    /**
     * A class a producer of the type's own grounds it on beats one an accessor hop reaches:
     * {@code Detail} is grounded on {@code TitleRecord} and reached as {@code TitleBean} through
     * {@code CardWithDetail.detail}, and the grounding is what names the declaration.
     */
    @Test
    void aGroundingBeatsAHopOntoAnotherClass() {
        assertThat(target(SHAPES, type("CardWithDetail")))
            .isEqualTo(new DeclTarget.SourceClass(CARD));
        assertThat(target(SHAPES, type("Detail")))
            .isEqualTo(new DeclTarget.SourceClass(RECORD));
    }

    /**
     * A table binding beats the class a producer grounds the type on. The class reader is asked
     * first, so the disagreement is visible rather than inferred: both answer, differently, and the
     * binding is what names the declaration.
     */
    @Test
    void aTableBindingBeatsTheClassAProducerGrounds() {
        Optional<String> backing = FACTS.read(CONFLICT, graph -> TypeBackingClass.of(graph.handle(), "Film"));
        assertThat(backing)
            .as("the producer grounds the type on its own return, and the store says so")
            .contains(HOLDER);
        assertThat(target(CONFLICT, type("Film")))
            .isEqualTo(new DeclTarget.CatalogTable("film", tableClassFqn(CONFLICT, "film")));
    }

    /**
     * The class-scoped arms read the store: which of a record's components or a class's accessors a
     * member name resolves to, and therefore whether the declaration behind it is a field or a
     * method, is the member-slot relation's answer.
     */
    @Test
    void fieldNameResolvesPerScope() {
        var title = new DeclTarget.CatalogColumn("film", tableClassFqn(SHAPES, "film"), "TITLE");
        // The author's spelling is the SQL name; the target carries the generated field's, which
        // is what the class declares and what either consumer then reads about it.
        assertThat(target(SHAPES, member("Film", "title"))).isEqualTo(title);
        assertThat(target(SHAPES, member("FilmRow", "title"))).isEqualTo(title);
        // Record component and bean accessor field arms.
        assertThat(target(SHAPES, member("FilmCard", "title")))
            .isEqualTo(new DeclTarget.SourceField(RECORD, "title"));
        assertThat(target(SHAPES, member("FilmBeanView", "title")))
            .isEqualTo(new DeclTarget.SourceMethod(BEAN, "getTitle", 0));
        // A method-backed (@service) field name resolves to its bound method, with the arity read
        // off the census, taking precedence over the parent's scope: Film is table-bound there.
        assertThat(target(KEY_ROW, member("Film", "titleUppercase")))
            .isEqualTo(new DeclTarget.SourceMethod(FILM_SERVICE, "titleUppercase", 2));
        // A @routine field resolves the same way, out of the catalog census rather than the class
        // one: the generated call its FROM clause makes, and that call's own parameter count.
        assertThat(target(ROUTINE_STEP, member("Actor", "films")))
            .isEqualTo(new DeclTarget.SourceMethod(ROUTINES_CLASS, "filmsForActor", 2));
        // Unknown column / unknown member / no scope all yield no target.
        assertThat(target(SHAPES, member("Film", "no_such_column")))
            .isInstanceOf(DeclTarget.None.class);
        assertThat(target(SHAPES, member("FilmCard", "noSuchMember")))
            .isInstanceOf(DeclTarget.None.class);
        assertThat(target(SHAPES, member("Query", "whatever")))
            .isInstanceOf(DeclTarget.None.class);
    }

    /**
     * A graph that configures no catalog and reaches the generated classes only through another
     * module: the row type is then a class no table of the graph claims, so the type is scoped to it
     * as a class, and a classpath entry the graph inherits is not one whose members it reads. The type name
     * still names the class, and a member name written inside it names nothing.
     *
     * <p>This is where the incumbent projection answered with the backing class for <em>any</em> member
     * name, a jOOQ record being the one shape it held no member keys for. That degrade was standing in
     * for facts it did not have rather than naming a declaration the field binds to, and the store has
     * the same silence for a reason it can state.
     */
    @Test
    void aFieldOnAClassTheCensusHoldsNoSlotsForResolvesToNothing() {
        assertThat(target(WITHOUT_CATALOG, type("FilmDetailsCarrier")))
            .isEqualTo(new DeclTarget.SourceClass(JOOQ_RECORD));
        assertThat(target(WITHOUT_CATALOG, member("FilmDetailsCarrier", "title")))
            .isInstanceOf(DeclTarget.None.class);
    }

    // ===== fixtures =====

    /**
     * One statement, then the resolution over what it brought back, as go-to-definition reads it.
     */
    private static DeclTarget target(String document, DeclarationFacts.Coord coord) {
        return FACTS.read(document, graph -> DeclTarget.of(coord, DeclarationFacts.of(graph.handle(), coord)));
    }

    /**
     * The FQN of the generated table class for {@code tableName}, read back out of the census rather
     * than spelled out here, so the expectation cannot hard-code a naming strategy the generator
     * might not be using.
     */
    private static String tableClassFqn(String document, String tableName) {
        return FACTS.read(document, graph -> tableClassFqn(graph.handle(), tableName));
    }

    private static String tableClassFqn(StoreHandle handle, String tableName) {
        return handle.dsl().selectDistinct(SQL_TABLE.CLASS_FQN)
            .from(SQL_TABLE)
            .where(handle.reads(SQL_TABLE.SOURCE_NAME))
            .and(SQL_TABLE.TABLE_NAME.equalIgnoreCase(tableName))
            .fetchOptional(SQL_TABLE.CLASS_FQN)
            .orElseThrow(() -> new AssertionError("no captured table named " + tableName));
    }

    private static DeclarationFacts.Coord type(String typeName) {
        return new DeclarationFacts.Coord.Type(typeName);
    }

    private static DeclarationFacts.Coord member(String typeName, String memberName) {
        return new DeclarationFacts.Coord.Member(typeName, memberName);
    }
}
