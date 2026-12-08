package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.lsp.definition.DeclarationDefinitions;
import no.sikt.graphitron.lsp.facts.DeclarationFacts;
import no.sikt.graphitron.lsp.hover.Hovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.lsp.parsing.DeclTarget;
import no.sikt.graphitron.model.test.FactGraphs;
import org.assertj.core.groups.Tuple;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Goto-definition from an SDL declaration name (a type name or a field / input-value name, not a
 * directive argument) to the Java the model bound it to. Dispatches on what the store says the
 * enclosing type's members resolve against and resolves each target against the fact store's
 * java-source family, joined by the census's structural keys, exactly like {@code Definitions} does
 * for the directive-argument half. Covers one case per scope per axis.
 *
 * <p>The jumps read {@code scenarios/java-source-declarations}, whose graph names the corpus's and the
 * generated catalog's source roots: every position asserted here is a parse of a real file, and every
 * expected line is found in that file. That matters for a provider whose whole job is a position,
 * since a hand-built substrate can assert a declaration the parse would not produce, which is how a
 * record component's doc comment went unnoticed for a while. The census is the document's too: it
 * says which names are references, the parse says where they are declared, and the join between the
 * two is only ever a name. The source-absent arms read {@code scenarios/field-key-row}, whose graph
 * names no source root: its {@code FilmKeySummary} is grounded on a class and its
 * {@code Film.titleUppercase} names a {@code @service} method.
 *
 * <p>One store is this class's own, for the shapes no real file and no scenario states: a class a
 * type is grounded on whose members no census entry holds, a method a source declares and the census
 * lacks, and a coordinate two producer directives contest, which the generator refuses. Each needs a
 * source that disagrees with the classpath, or a refused coordinate, and the sources it parses write
 * {@code java_} rows, which no graph keys.
 */
class DeclarationDefinitionsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A document whose graph reads the corpus's and the catalog's sources. */
    private static final String PARSED = "scenarios/java-source-declarations";

    private static final String ROUTINES_FQN = "no.sikt.graphitron.rewrite.test.jooq.public_.Routines";

    private static final JavaSource FILM =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film");
    private static final JavaSource ACTOR =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor");
    private static final JavaSource ROUTINES = JavaSource.of(JavaSource.CATALOG, ROUTINES_FQN);
    /** What backs FilmCard, a record. */
    private static final JavaSource TITLE_RECORD =
        JavaSource.of(JavaSource.SERVICES, "no.sikt.graphitron.rewrite.test.backing.TitleRecord");
    /** What backs FilmBeanView, a bean. */
    private static final JavaSource TITLE_BEAN =
        JavaSource.of(JavaSource.SERVICES, "no.sikt.graphitron.rewrite.test.backing.TitleBean");
    /** The producers of FilmCard and FilmBeanView. */
    private static final JavaSource BACKING_SERVICE =
        JavaSource.of(JavaSource.SERVICES, "no.sikt.graphitron.rewrite.test.backing.FilmService");
    /** Film.titleUppercase's service. */
    private static final JavaSource FILM_SERVICE =
        JavaSource.of(JavaSource.SERVICES, "no.sikt.graphitron.rewrite.test.services.FilmService");
    /** Film.titleUpper's {@code @externalField} class. */
    private static final JavaSource FILM_FIELDS =
        JavaSource.of(JavaSource.SERVICES, "no.sikt.graphitron.rewrite.test.extensions.FilmFields");

    /** The generated call's declarations, in the order Routines declares them. */
    private static final String CALL_WITH_CONFIGURATION = "Result<FilmsForActorRecord> filmsForActor(";
    private static final String CALL_BY_VALUE = "public static FilmsForActor filmsForActor(";

    /** The store of the shapes the class comment names; its sources are stand-ins. */
    @TempDir
    static Path tmp;

    private static StoreFixture standIns;

    private static final String SVC_FQN = "no.sikt.graphitron.rewrite.test.services.NamedMemberService";
    /**
     * A class a type is grounded on that no entry the graph reads declares, so the reading holds
     * none of its members: the type name still names the class, and a member name inside it names
     * nothing.
     */
    private static final String STD_FQN = "java.time.LocalDate";

    /**
     * {@code greeted} names {@code greet}, which the stand-in source declares and the census lacks;
     * {@code contested} names two methods through two producer directives, a refused coordinate.
     */
    private static final String STAND_IN_SDL = """
        type Query {
            std: FilmStd @service(service: {className: "%1$s", method: "makeUnread"})
            greeted: Int @service(service: {className: "%1$s", method: "greet"})
        }
        type FilmTable @table(name: "film") {
            title: String
            contested: Int @service(service: {className: "%1$s", method: "price"})
                           @externalField(reference: {className: "%1$s", method: "discount"})
        }
        type FilmStd { value: String }
        """.formatted(SVC_FQN);

    // 0-based line, as LSP counts it, in the stand-in service below; line 0 is its package.
    private static final int GREET_LINE = 4;

    @BeforeAll
    static void parseStandIns() {
        standIns = StoreFixture.held().ofCatalog(tmp, STAND_IN_SDL, ClasspathCorpus.entries());
        Path sourceRoot = tmp.resolve("src");
        standIns.withJavaSource(sourceRoot, STD_FQN, """
            public class LocalDate {
            }
            """);
        standIns.withJavaSource(sourceRoot, SVC_FQN, """
            public class NamedMemberService {
                public Object price(Object ctx) { return null; }
                public Object discount(Object ctx) { return null; }
                public Object greet() { return null; }
            }
            """);
    }

    @AfterAll
    static void closeStores() {
        standIns.close();
    }

    // ---- Type name -> backing class ----

    @Test
    void typeNameOnTableJumpsToTableClass() {
        var file = file("type Film @table(name: \"film\") { title: String }");
        var loc = compute(file, pointAt(file, 0, "Film")).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM.relative());
        assertThat(startOf(loc)).isEqualTo(FILM.at("class Film "));
    }

    /**
     * The same declaration name, hovered: the hover states what the store holds about the type, which
     * a parsed doc comment is no part of, a class's doc comment being no key lookup. Asserted on
     * {@code actor}, which the database declares no comment on, so the generated class's doc comment
     * is text the store could only have read from the parse.
     */
    @Test
    void typeNameHoverStatesTheStoreAndNotTheClassDocComment() {
        var file = file("type Actor @table(name: \"actor\") { firstName: String }");
        String hover = FACTS.read(PARSED, graph -> Hovers.compute(BundledVocabulary.get(FACTS), file,
                Optional.of(graph.handle()), pointAt(file, 0, "Actor"), true)
            .orElseThrow().getContents().getRight().getValue());
        assertThat(hover)
            .contains("**Is read from** a row of `public.actor`")
            .doesNotContain(ACTOR.doc("class Actor "));
    }

    @Test
    void typeNameOnRecordJumpsToBackingClass() {
        var file = file("type FilmCard { title: String }");
        var loc = compute(file, pointAt(file, 0, "FilmCard")).orElseThrow();
        assertThat(loc.getUri()).endsWith(TITLE_RECORD.relative());
        assertThat(startOf(loc)).isEqualTo(TITLE_RECORD.at("record TitleRecord("));
    }

    @Test
    void typeNameOnPojoJumpsToBackingClass() {
        var file = file("type FilmBeanView { title: String }");
        var loc = compute(file, pointAt(file, 0, "FilmBeanView")).orElseThrow();
        assertThat(loc.getUri()).endsWith(TITLE_BEAN.relative());
        assertThat(startOf(loc)).isEqualTo(TITLE_BEAN.at("class TitleBean "));
    }

    @Test
    void typeNameOnAClassWithNoMembersInTheCensusStillJumpsToIt() {
        var file = file("type FilmStd { value: String }");
        var loc = standIn(file, pointAt(file, 0, "FilmStd")).orElseThrow();
        assertThat(loc.getUri()).endsWith("LocalDate.java");
    }

    @Test
    void typeNameKnownButSourceNotParsedReturnsEmpty() {
        // A reflection-bound type whose backing class no walk has parsed: the SourceAbsent arm is a
        // non-jump, the same contract as the jOOQ half.
        var file = file("type FilmKeySummary { label: String }");
        Optional<Location> location = FACTS.read(StoreFixture.CENSUS, graph ->
            DeclarationDefinitions.compute(file, graph.handle(), pointAt(file, 0, "FilmKeySummary")));
        assertThat(location).isEmpty();
    }

    // ---- Field name -> backing member ----

    @Test
    void fieldNameOnTableColumnJumpsToColumn() {
        var file = file("type Film @table(name: \"film\") { title: String }");
        var loc = compute(file, pointAt(file, 0, "title")).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM.relative());
        assertThat(startOf(loc)).isEqualTo(FILM.at("> TITLE ="));
    }

    @Test
    void fieldNameWithFieldDirectiveOverrideResolvesColumn() {
        // The bound column is named by @field(name:), not the SDL field name.
        var file = file("type Film @table(name: \"film\") { renamed: String @field(name: \"title\") }");
        var loc = compute(file, pointAt(file, 0, "renamed")).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM.relative());
        assertThat(startOf(loc)).isEqualTo(FILM.at("> TITLE ="));
    }

    @Test
    void fieldNameOnPojoJumpsToAccessorMethod() {
        var file = file("type FilmBeanView { title: String }");
        var loc = compute(file, pointAt(file, 0, "title")).orElseThrow();
        assertThat(loc.getUri()).endsWith(TITLE_BEAN.relative());
        assertThat(startOf(loc)).isEqualTo(TITLE_BEAN.at(" getTitle()"));
    }

    @Test
    void fieldNameOnRecordComponentJumpsToComponent() {
        // Member-precise: the parse reads a record component as a field declaration (the implicit
        // accessor is synthesised later), so the component name is its own field row. The record
        // declares its components on its own line, so the column is what tells the two apart.
        var file = file("type FilmCard { title: String }");
        var loc = compute(file, pointAt(file, 0, "title")).orElseThrow();
        assertThat(loc.getUri()).endsWith(TITLE_RECORD.relative());
        assertThat(startOf(loc)).isEqualTo(TITLE_RECORD.token("String title"));
    }

    /**
     * The type is scoped to a class the census holds no members for, so a member name inside it names
     * no declaration. The incumbent projection jumped to the class itself here, that being the one
     * shape it held no member keys for; the class it jumped to had not been asked whether it declares
     * the member, so the jump was a guess dressed as a resolution.
     */
    @Test
    void fieldNameOnAClassWithNoMembersInTheCensusJumpsNowhere() {
        var file = file("type FilmStd { value: String }");
        assertThat(standIn(file, pointAt(file, 0, "value"))).isEmpty();
    }

    @Test
    void fieldNameUnknownMemberReturnsEmpty() {
        var file = file("type FilmCard { missing: String }");
        assertThat(compute(file, pointAt(file, 0, "missing"))).isEmpty();
    }

    // ---- Method-backed field name -> bound method ----

    @Test
    void rootServiceFieldNameJumpsToServiceMethod() {
        var file = file("type Query { card: FilmCard }");
        var loc = compute(file, pointAt(file, 0, "card")).orElseThrow();
        assertThat(loc.getUri()).endsWith(BACKING_SERVICE.relative());
        assertThat(startOf(loc)).isEqualTo(BACKING_SERVICE.at(" titleRecord()"));
    }

    @Test
    void fieldLevelServiceFieldNameJumpsToServiceMethod() {
        // The field is bound to its @service method, not to a column on the parent table: the
        // classification takes precedence over the TableBacking.
        var file = file("type Film @table(name: \"film\") { titleUppercase: String }");
        var loc = compute(file, pointAt(file, 0, "titleUppercase")).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM_SERVICE.relative());
        assertThat(startOf(loc)).isEqualTo(FILM_SERVICE.at(" titleUppercase("));
    }

    @Test
    void externalFieldNameJumpsToComputedMethod() {
        // The method is named unlike the field, so the jump cannot be an echo of the coordinate.
        var file = file("type Film @table(name: \"film\") { titleUpper: String }");
        var loc = compute(file, pointAt(file, 0, "titleUpper")).orElseThrow();
        assertThat(loc.getUri()).endsWith(FILM_FIELDS.relative());
        assertThat(startOf(loc)).isEqualTo(FILM_FIELDS.at(" title(Film film)"));
    }

    /**
     * A reference the classpath census never matched still names a declaration. {@code greet} is in
     * the stand-in service's source and absent from the census, which is the ordinary shape of a
     * class the scan skipped rather than an exotic one, so the reference resolves at no arity and the
     * name-level fallback lands the jump. Resolving only what the census matched would decline here.
     */
    @Test
    void aProducerMethodTheCensusDoesNotHoldStillJumpsByName() {
        var file = file("type Query { greeted: Int }");
        var loc = standIn(file, pointAt(file, 0, "greeted")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedMemberService.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(GREET_LINE);
    }

    /**
     * Two producer directives naming different methods name none. The generator binds neither, the
     * coordinate being a rejection, so a jump to either would report a binding that does not exist;
     * the resolution falls through to what the parent type's scope offers, which for a field name no
     * column answers is nothing.
     */
    @Test
    void twoProducerDirectivesNamingDifferentMethodsJumpNowhere() {
        var file = file("type FilmTable @table(name: \"film\") { contested: Int }");
        assertThat(standIn(file, pointAt(file, 0, "contested"))).isEmpty();
    }

    /**
     * A {@code @routine} field jumps to the generated call its emitted FROM clause makes, and it
     * picks the overload by the arity the census holds for that routine. Two parameters here, which
     * the routine's own parameter list says and no classpath entry does: a count over the class
     * census would not say which of the generated overloads the FROM clause calls.
     */
    @Test
    void routineBackedFieldNameJumpsToTheGeneratedCall() {
        var file = file("type Query { filmsForActor: [ActorFilm!]! }");
        var loc = compute(file, pointAt(file, 0, "filmsForActor")).orElseThrow();
        assertThat(loc.getUri()).endsWith(ROUTINES.relative());
        assertThat(startOf(loc)).isEqualTo(ROUTINES.at(CALL_BY_VALUE));
    }

    @Test
    void arityDistinguishableOverloadResolvesToCorrectOverload() {
        // The bound arity selects the right overload; the precision is not lost to the name-level
        // fallback, which would land on the first declaration for both.
        assertThat(startOf(locate(new DeclTarget.SourceMethod(ROUTINES_FQN, "filmsForActor", 3))))
            .isEqualTo(ROUTINES.at(CALL_WITH_CONFIGURATION));
        assertThat(startOf(locate(new DeclTarget.SourceMethod(ROUTINES_FQN, "filmsForActor", 2))))
            .isEqualTo(ROUTINES.at(CALL_BY_VALUE));
    }

    @Test
    void sameArityOverloadPairJumpsToTheFirstDeclaration() {
        // Two declarations of one arity, by value and by field, are two rows under their own
        // ordinals, so the arity tier resolves rather than having to be abandoned; the first of them
        // wins the slot.
        assertThat(startOf(locate(new DeclTarget.SourceMethod(ROUTINES_FQN, "filmsForActor", 2))))
            .isEqualTo(ROUTINES.at(CALL_BY_VALUE));
    }

    @Test
    void anUndeclaredArityFallsBackToTheDeclarationOfTheName() {
        // The census can name an arity the source does not declare (an overload it saw in bytecode
        // this source has since dropped); jumping to the name is better than declining.
        assertThat(startOf(locate(new DeclTarget.SourceMethod(ROUTINES_FQN, "filmsForActor", 7))))
            .isEqualTo(ROUTINES.at(CALL_WITH_CONFIGURATION));
    }

    @Test
    void methodBackedFieldKnownButSourceNotParsedReturnsEmpty() {
        // The classification names a method, but nothing has parsed a declaration for it: a non-jump,
        // the same contract as the other backing arms.
        var file = file("type Film @table(name: \"film\") { titleUppercase: String }");
        Optional<Location> location = FACTS.read(StoreFixture.CENSUS, graph ->
            DeclarationDefinitions.compute(file, graph.handle(), pointAt(file, 0, "titleUppercase")));
        assertThat(location).isEmpty();
    }

    // ---- No backing / no trigger ----

    @Test
    void noBackingTypeNameReturnsEmpty() {
        var file = file("type Query { films: String }");
        assertThat(compute(file, pointAt(file, 0, "Query"))).isEmpty();
    }

    @Test
    void noBackingFieldNameReturnsEmpty() {
        var file = file("type Query { unbound: String }");
        assertThat(compute(file, pointAt(file, 0, "unbound"))).isEmpty();
    }

    @Test
    void cursorOnDirectiveArgumentIsNotADeclarationTrigger() {
        // "film" sits in @table(name:), not on a declaration name, so this provider declines (the
        // directive-arg half owns that coordinate).
        var file = file("type Film @table(name: \"film\") { title: String }");
        assertThat(compute(file, pointAt(file, 0, "film"))).isEmpty();
    }

    @Test
    void aSessionWithNoStoreAccessJumpsNowhere() {
        // The positions live in the store, so a language server nobody handed store access to has
        // nowhere to jump from, and says so once rather than per arm.
        var file = file("type FilmCard { title: String }");
        assertThat(DeclarationDefinitions.compute(
            file, Optional.empty(), pointAt(file, 0, "FilmCard")))
            .isEmpty();
    }

    /** The jump over the document whose graph reads the real sources. */
    private static Optional<Location> compute(FileSnapshot file, Point pos) {
        return FACTS.read(PARSED, graph -> DeclarationDefinitions.compute(file, graph.handle(), pos));
    }

    /** The jump over the stand-in store, for the shapes the class comment names. */
    private static Optional<Location> standIn(FileSnapshot file, Point pos) {
        return DeclarationDefinitions.compute(file, standIns.handle(), pos);
    }

    /**
     * The jump for a hand-built target, over the rows {@code Query.filmsForActor} brings back. A
     * coordinate rather than a bare store because the family's declarations are admitted by what a
     * coordinate could bind to, so a case about the arity rule has to say which coordinate is asking;
     * this one names the generated call through the {@code @routine} the document carries.
     */
    private static Location locate(DeclTarget target) {
        var coord = new DeclarationFacts.Coord.Member("Query", "filmsForActor");
        Optional<Location> location = FACTS.read(PARSED, graph ->
            DeclarationDefinitions.locate(target, DeclarationFacts.of(graph.handle(), coord)));
        return location.orElseThrow();
    }

    private static Tuple startOf(Location location) {
        return tuple(location.getRange().getStart().getLine(), location.getRange().getStart().getCharacter());
    }

    private static Point pointAt(FileSnapshot file, int line, String token) {
        String source = new String(file.source(), java.nio.charset.StandardCharsets.UTF_8);
        var lines = source.split("\n");
        int col = lines[line].indexOf(token);
        if (col < 0) {
            throw new AssertionError("token '" + token + "' not on line " + line + ": " + lines[line]);
        }
        return new Point(line, col + Math.max(1, token.length() / 2));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
