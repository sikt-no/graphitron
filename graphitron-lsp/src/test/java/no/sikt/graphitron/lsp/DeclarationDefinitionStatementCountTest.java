package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.definition.DeclarationDefinitions;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What one goto-definition on a declaration name costs the store, counted rather than reasoned about.
 * One statement per jump, whatever the coordinate resolves to and however many candidates it had to be
 * resolved between.
 *
 * <p>This is an enforcer, not a benchmark: no timing, no fixture scale, nothing that could fail for
 * being slow. It exists because the shape it pins is invisible from any behavioural assertion. Every
 * jump lands on the same line whether the provider asked one question or six, and six is what it asked
 * before the resolution and the position behind it became arms of one statement: the type's binding,
 * then the census row for the table it picked, then the columns of that table, then the parse's
 * declaration for the constant. Each round trip's subject was decided by the answer before it, which is
 * what made the chain look necessary; the relations share no key, so it never was.
 *
 * <p>Every jump runs under an unavailable snapshot, which is the session the count matters most in: a
 * workspace that has captured its schema and never run a build navigates on the store alone, and it is
 * the gate this number replaced.
 *
 * <p>Every jump reads {@code scenarios/java-source-declarations}, whose graph names the corpus's and
 * the generated catalog's source roots: a jump needs a positioned declaration, which only a parse of
 * the sources supplies, and that document's graph holds one for every coordinate below. It has one
 * coordinate per shape the count must hold for: a type bound to a table ({@code Film}), a column on it
 * ({@code Film.title}), a type a producer's return backs ({@code FilmCard}), a member on that type
 * ({@code FilmCard.title}), a field whose own {@code @service} names a method the census holds
 * ({@code Film.titleUppercase}), and one whose {@code @routine} names a generated call the catalog
 * census holds ({@code Query.filmsForActor}).
 */
class DeclarationDefinitionStatementCountTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A document whose graph reads the corpus's and the catalog's sources. */
    private static final String PARSED = "scenarios/java-source-declarations";

    @Test
    void aTableBoundTypeNameCostsOneStatement() {
        var file = file("type Film @table(name: \"film\") { title: String }");
        assertThat(statementsForJumpAt(file, 0, "type Fi".length())).isEqualTo(1);
    }

    @Test
    void aColumnMatchedFieldCostsOneStatement() {
        // The longest chain the incumbent had: the binding, the table's census row, its columns, and
        // the parsed declaration of the generated constant, each keyed on what the last one answered.
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(statementsForJumpAt(file, 1, "    titl".length())).isEqualTo(1);
    }

    @Test
    void aClassBackedTypeNameCostsOneStatement() {
        var file = file("type FilmCard { title: String }");
        assertThat(statementsForJumpAt(file, 0, "type FilmCa".length())).isEqualTo(1);
    }

    @Test
    void aMemberOnAClassBackedTypeCostsOneStatement() {
        var file = file("""
            type FilmCard {
                title: String
            }
            """);
        assertThat(statementsForJumpAt(file, 1, "    titl".length())).isEqualTo(1);
    }

    @Test
    void aProducerBackedFieldCostsOneStatement() {
        var file = file("""
            type Film @table(name: "film") {
                titleUppercase: String
            }
            """);
        assertThat(statementsForJumpAt(file, 1, "    titleUpper".length())).isEqualTo(1);
    }

    /**
     * The coordinate whose resolution used to arrive from outside the statement: the pair a
     * {@code @routine} field binds to is a subquery in the same select as everything else, so
     * naming it, positioning it and counting its parameters together still cost one.
     */
    @Test
    void aRoutineBackedFieldCostsOneStatement() {
        var file = file("""
            type Query {
                filmsForActor: [ActorFilm!]!
            }
            """);
        assertThat(statementsForJumpAt(file, 1, "    filmsFor".length())).isEqualTo(1);
    }

    @Test
    void aDeclarationTheStoreKnowsNothingAboutCostsOneStatement() {
        // Absence is an answer, and it is the same statement: nothing here may fall back to probing
        // relation by relation to find out that none of them holds a row.
        var file = file("""
            type Unknown {
                mystery: String
            }
            """);
        var counted = new AtomicInteger();
        Optional<Location> location = jump(counted, file, 1, "    myster".length());
        assertThat(location).isEmpty();
        assertThat(counted.get()).isEqualTo(1);
    }

    // ===== Helpers =====

    /**
     * The count for a coordinate that jumps. The jump is asserted present first, so a case cannot pass
     * by resolving to nothing and paying one statement for the silence.
     */
    private static int statementsForJumpAt(FileSnapshot file, int line, int column) {
        var counted = new AtomicInteger();
        Optional<Location> location = jump(counted, file, line, column);
        assertThat(location).isPresent();
        return counted.get();
    }

    /** The jump over the document's graph, seen through a handle that counts its statements. */
    private static Optional<Location> jump(AtomicInteger counted, FileSnapshot file, int line, int column) {
        return FACTS.read(PARSED, graph -> DeclarationDefinitions.compute(file,
            StoreFixture.counting(graph.handle(), counted), new Point(line, column)));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
