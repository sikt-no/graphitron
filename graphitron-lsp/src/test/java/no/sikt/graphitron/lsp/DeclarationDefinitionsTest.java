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
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Goto-definition from an SDL declaration name (a type name or a field / input-value name, not a
 * directive argument) to the Java the model bound it to. Dispatches on what the store says the
 * enclosing type's members resolve against and resolves each target against the fact store's
 * java-source family, joined by the census's structural keys, exactly like {@code Definitions} does
 * for the directive-argument half. Covers one case per scope per axis.
 *
 * <p>Every position asserted here came from parsing a real {@code .java} file written to disk: the
 * sources below are the fixture, and their line numbers are the expectations. That matters for a
 * provider whose whole job is a position, since a hand-built substrate can assert a declaration the
 * parse would not produce, which is how a record component's doc comment went unnoticed for a while.
 * The census is captured for the same reason, the fixture module's real generated catalog for the
 * table arms and a real class list for the rest: it says which names are references, and the parse
 * says where they are declared, and the join between the two is only ever a name.
 *
 * <p>The store holding the parsed sources is this class's own, since it writes the {@code java_}
 * family, which no graph scopes. The source-absent arms read {@code scenarios/field-key-row}, whose
 * store holds no parse: its {@code FilmKeySummary} is grounded on a class and its
 * {@code Film.titleUppercase} names a {@code @service} method.
 */
class DeclarationDefinitionsTest {

    /** The sources' root. */
    @TempDir
    static Path sourceRoot;

    private static StoreFixture store;

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String RECORD_FQN = "no.sikt.graphitron.rewrite.test.services.NamedRecord";
    private static final String POJO_FQN = "no.sikt.graphitron.rewrite.test.services.NamedBean";
    /**
     * A class a type is grounded on that no entry the graph reads declares, so the reading holds
     * none of its members: the type name still names the class, and a member name inside it names
     * nothing.
     */
    private static final String STD_FQN = "java.time.LocalDate";
    private static final String SVC_FQN = "no.sikt.graphitron.rewrite.test.services.NamedMemberService";
    /** The generated convenience class a {@code @routine} field's call surface lives on. */
    private static final String ROUTINES_FQN = "no.sikt.graphitron.rewrite.test.jooq.public_.Routines";

    /**
     * The captured graph, which is what says what each buffer's type resolves against: one
     * {@code @table} binding, and three types a producer of the census's own grounds on a class. The
     * subject of every case is still the {@code .java} files, but the scope a coordinate resolves in is
     * the store's answer now, so a schema saying so has to exist.
     *
     * <p>Every method-backed coordinate is captured here, which is what the resolution reads for them:
     * {@code price} and {@code discount} name their method through {@code @service}, {@code computed}
     * through {@code @externalField} with a method name that deliberately differs from the field's, so
     * a case answering it cannot be an echo of the coordinate, and {@code viaRoutine} through
     * {@code @routine}, whose call surface the catalog census resolves out of the fixture module's own
     * generated model.
     */
    private static final String CAPTURED_SDL = """
        type Query {
            table: FilmTable
            dto: FilmRecord @service(service: {className: "%1$s", method: "makeRecord"})
            pojo: FilmPojo @service(service: {className: "%1$s", method: "makeBean"})
            std: FilmStd @service(service: {className: "%1$s", method: "makeUnread"})
            price: Int @service(service: {className: "%1$s", method: "price"})
            greeted: Int @service(service: {className: "%1$s", method: "greet"})
            twinned: Int @service(service: {className: "%1$s", method: "twin"})
            viaRoutine: FilmTable @routine(name: "films_for_actor")
        }
        type FilmTable @table(name: "film") {
            title: String
            discount: Int @service(service: {className: "%1$s", method: "discount"})
            computed: Int @externalField(reference: {className: "%1$s", method: "computeCol"})
            contested: Int @service(service: {className: "%1$s", method: "price"})
                           @externalField(reference: {className: "%1$s", method: "discount"})
        }
        type FilmRecord { firstName: String }
        type FilmPojo { firstName: String }
        type FilmStd { value: String }
        """.formatted(SVC_FQN);

    // 0-based lines, as LSP counts them, in the sources written below; line 0 is the package
    // declaration every one of them opens with.
    private static final int TABLE_CLASS_LINE = 1;
    private static final int COLUMN_LINE = 2;
    private static final int COMPONENT_LINE = 2;
    private static final int ACCESSOR_LINE = 2;
    private static final int PRICE_LINE = 2;
    private static final int DISCOUNT_LINE = 3;
    private static final int COMPUTED_LINE = 4;
    private static final int GREET0_LINE = 5;
    private static final int GREET2_LINE = 6;
    private static final int TWIN_FIRST_LINE = 7;
    private static final int ROUTINE_CALL_LINE = 3;

    /** The generated table class the census recorded, read back rather than spelled out. */
    private static String filmFqn;

    @BeforeAll
    static void parseSources() {
        store = StoreFixture.held().ofCatalog(sourceRoot, CAPTURED_SDL, ClasspathCorpus.entries());
        filmFqn = store.tableClassFqn("film");
        // The column constant is the census's own spelling of it, which is what the class declares
        // and what the resolution keys the position lookup by.
        // The class's doc comment shares its declaration's line, so the line asserted is the class's.
        store.withJavaSource(sourceRoot, filmFqn, """
            /** The film table. */ public class Film {
                public final Object TITLE = null;
            }
            """);
        store.withJavaSource(sourceRoot, RECORD_FQN, """
            public record NamedRecord(
                String firstName
            ) {
            }
            """);
        store.withJavaSource(sourceRoot, POJO_FQN, """
            public class NamedBean {
                public String getFirstName() { return null; }
            }
            """);
        store.withJavaSource(sourceRoot, STD_FQN, """
            public class LocalDate {
            }
            """);
        // The service's methods are laid out one per line so each line number below names one
        // declaration; greet is arity-overloaded and twin is a same-arity pair.
        store.withJavaSource(sourceRoot, SVC_FQN, """
            public class NamedMemberService {
                public Object price(Object ctx) { return null; }
                public Object discount(Object ctx) { return null; }
                public Object computeCol(Object ctx) { return null; }
                public Object greet() { return null; }
                public Object greet(Object a, Object b) { return null; }
                public Object twin(Object a) { return null; }
                public Object twin(String b) { return null; }
            }
            """);
        // jOOQ generates several overloads per routine and the census names one of them by its
        // arity, so the two are laid out here for the resolution to choose between.
        store.withJavaSource(sourceRoot, ROUTINES_FQN, """
            public class Routines {
                public static Object filmsForActor(Object a) { return null; }
                public static Object filmsForActor(Object a, Object b) { return null; }
            }
            """);
    }

    @AfterAll
    static void closeStores() {
        store.close();
    }

    // ---- Type name -> backing class ----

    @Test
    void typeNameOnTableJumpsToTableClass() {
        var file = file("type FilmTable @table(name: \"film\") { title: String }");
        var loc = compute(file, pointAt(file, 0, "FilmTable")).orElseThrow();
        assertThat(loc.getUri()).endsWith("Film.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(TABLE_CLASS_LINE);
    }

    /**
     * The same declaration name, hovered: the hover states what the store holds about the type, which
     * a parsed doc comment is no part of, a class's doc comment being no key lookup.
     */
    @Test
    void typeNameHoverStatesTheStoreAndNotTheClassDocComment() {
        var file = file("type FilmTable @table(name: \"film\") { title: String }");
        var hover = Hovers.compute(BundledVocabulary.get(), file, Optional.of(store.handle()),
                pointAt(file, 0, "FilmTable"), true)
            .orElseThrow().getContents().getRight().getValue();
        assertThat(hover)
            .contains("**Is read from** a row of `public.film`")
            .doesNotContain("The film table.");
    }

    @Test
    void typeNameOnRecordJumpsToBackingClass() {
        var file = file("type FilmRecord { firstName: String }");
        var loc = compute(file, pointAt(file, 0, "FilmRecord")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedRecord.java");
    }

    @Test
    void typeNameOnPojoJumpsToBackingClass() {
        var file = file("type FilmPojo { firstName: String }");
        var loc = compute(file, pointAt(file, 0, "FilmPojo")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedBean.java");
    }

    @Test
    void typeNameOnAClassWithNoMembersInTheCensusStillJumpsToIt() {
        var file = file("type FilmStd { value: String }");
        var loc = compute(file, pointAt(file, 0, "FilmStd")).orElseThrow();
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
        var file = file("type FilmTable @table(name: \"film\") { title: String }");
        var loc = compute(file, pointAt(file, 0, "title")).orElseThrow();
        assertThat(loc.getUri()).endsWith("Film.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(COLUMN_LINE);
    }

    @Test
    void fieldNameWithFieldDirectiveOverrideResolvesColumn() {
        // The bound column is named by @field(name:), not the SDL field name.
        var file = file("type FilmTable @table(name: \"film\") { renamed: String @field(name: \"title\") }");
        var loc = compute(file, pointAt(file, 0, "renamed")).orElseThrow();
        assertThat(loc.getUri()).endsWith("Film.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(COLUMN_LINE);
    }

    @Test
    void fieldNameOnPojoJumpsToAccessorMethod() {
        var file = file("type FilmPojo { firstName: String }");
        var loc = compute(file, pointAt(file, 0, "firstName")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedBean.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(ACCESSOR_LINE);
    }

    @Test
    void fieldNameOnRecordComponentJumpsToComponent() {
        // Member-precise: the parse reads a record component as a field declaration (the implicit
        // accessor is synthesised later), so the component name is its own field row.
        var file = file("type FilmRecord { firstName: String }");
        var loc = compute(file, pointAt(file, 0, "firstName")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedRecord.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(COMPONENT_LINE);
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
        assertThat(compute(file, pointAt(file, 0, "value"))).isEmpty();
    }

    @Test
    void fieldNameUnknownMemberReturnsEmpty() {
        var file = file("type FilmRecord { missing: String }");
        assertThat(compute(file, pointAt(file, 0, "missing"))).isEmpty();
    }

    // ---- Method-backed field name -> bound method ----

    @Test
    void rootServiceFieldNameJumpsToServiceMethod() {
        var file = file("type Query { price: Int }");
        var loc = compute(file, pointAt(file, 0, "price")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedMemberService.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(PRICE_LINE);
    }

    @Test
    void fieldLevelServiceFieldNameJumpsToServiceMethod() {
        // The field is bound to its @service method, not to a column on the parent table: the
        // classification takes precedence over the TableBacking.
        var file = file("type FilmTable @table(name: \"film\") { discount: Int }");
        var loc = compute(file, pointAt(file, 0, "discount")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedMemberService.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(DISCOUNT_LINE);
    }

    @Test
    void externalFieldNameJumpsToComputedMethod() {
        var file = file("type FilmTable @table(name: \"film\") { computed: Int }");
        var loc = compute(file, pointAt(file, 0, "computed")).orElseThrow();
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(COMPUTED_LINE);
    }

    /**
     * A reference the classpath census never matched still names a declaration. {@code greet} is in
     * the service's source and deliberately absent from the census, which is the ordinary shape of a
     * class the scan skipped rather than an exotic one, so the reference resolves at no arity and the
     * name-level fallback lands the jump. Resolving only what the census matched would decline here.
     */
    @Test
    void aProducerMethodTheCensusDoesNotHoldStillJumpsByName() {
        var file = file("type Query { greeted: Int }");
        var loc = compute(file, pointAt(file, 0, "greeted")).orElseThrow();
        assertThat(loc.getUri()).endsWith("NamedMemberService.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(GREET0_LINE);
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
        assertThat(compute(file, pointAt(file, 0, "contested"))).isEmpty();
    }

    /**
     * A {@code @routine} field jumps to the generated call its emitted FROM clause makes, and it
     * picks the overload by the arity the census holds for that routine. Two parameters here, which
     * the routine's own parameter list says and no classpath entry does: the consumer's generated
     * sources are not ordinarily scanned, so a count over the class census would answer 0 and land
     * on the wrong overload.
     */
    @Test
    void routineBackedFieldNameJumpsToTheGeneratedCall() {
        var file = file("type Query { viaRoutine: FilmTable }");
        var loc = compute(file, pointAt(file, 0, "viaRoutine")).orElseThrow();
        assertThat(loc.getUri()).endsWith("Routines.java");
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(ROUTINE_CALL_LINE);
    }

    @Test
    void arityDistinguishableOverloadResolvesToCorrectOverload() {
        // The bound arity selects the right overload; the precision is not lost to the name-level
        // fallback, which would land on the first declaration for both.
        assertThat(locate("greeted", new DeclTarget.SourceMethod(SVC_FQN, "greet", 0)).orElseThrow()
            .getRange().getStart().getLine()).isEqualTo(GREET0_LINE);
        assertThat(locate("greeted", new DeclTarget.SourceMethod(SVC_FQN, "greet", 2)).orElseThrow()
            .getRange().getStart().getLine()).isEqualTo(GREET2_LINE);
    }

    @Test
    void sameArityOverloadPairJumpsToTheFirstDeclaration() {
        // Two declarations of one arity are two rows under their own ordinals, so the arity tier
        // resolves rather than having to be abandoned; the first of them wins the slot.
        assertThat(locate("twinned", new DeclTarget.SourceMethod(SVC_FQN, "twin", 1)).orElseThrow()
            .getRange().getStart().getLine()).isEqualTo(TWIN_FIRST_LINE);
    }

    @Test
    void anUndeclaredArityFallsBackToTheDeclarationOfTheName() {
        // The census can name an arity the source does not declare (an overload it saw in bytecode
        // this source has since dropped); jumping to the name is better than declining.
        assertThat(locate("greeted", new DeclTarget.SourceMethod(SVC_FQN, "greet", 7)).orElseThrow()
            .getRange().getStart().getLine()).isEqualTo(GREET0_LINE);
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
        var file = file("type Query { films: String }");
        assertThat(compute(file, pointAt(file, 0, "films"))).isEmpty();
    }

    @Test
    void cursorOnDirectiveArgumentIsNotADeclarationTrigger() {
        // "film" sits in @table(name:), not on a declaration name, so this provider declines (the
        // directive-arg half owns that coordinate).
        var file = file("type FilmTable @table(name: \"film\") { title: String }");
        assertThat(compute(file, pointAt(file, 0, "film"))).isEmpty();
    }

    @Test
    void aSessionWithNoStoreAccessJumpsNowhere() {
        // The positions live in the store, so a language server nobody handed store access to has
        // nowhere to jump from, and says so once rather than per arm.
        var file = file("type FilmRecord { firstName: String }");
        assertThat(DeclarationDefinitions.compute(
            file, Optional.empty(), pointAt(file, 0, "FilmRecord")))
            .isEmpty();
    }

    private static Optional<Location> compute(FileSnapshot file, Point pos) {
        return DeclarationDefinitions.compute(file, store.handle(), pos);
    }

    /**
     * The jump for a hand-built target, over the rows the coordinate {@code fieldName} names brings
     * back. A coordinate rather than a bare store because the family's declarations are admitted by
     * what a coordinate could bind to, so a case about the arity rule has to say which coordinate is
     * asking; each one below names its method through the {@code @service} the captured schema carries.
     */
    private static Optional<Location> locate(String fieldName, DeclTarget target) {
        var coord = new DeclarationFacts.Coord.Member("Query", fieldName);
        return DeclarationDefinitions.locate(target, DeclarationFacts.of(store.handle(), coord));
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
