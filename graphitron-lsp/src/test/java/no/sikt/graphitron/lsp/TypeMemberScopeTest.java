package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.TypeBackingClass;
import no.sikt.graphitron.lsp.facts.TypeMemberScope;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read behind every surface that has to say what a member name written inside a type resolves
 * against. Two relations can answer and the order between them is the reader's, so what is under
 * test here is that ordering, plus the one case where the two meet in the middle: a class that
 * turns out to be a table's row type.
 *
 * <p>Reads {@code scenarios/producer-backing-shapes}, whose types are a table binding nothing
 * produces (Film), one a producer grounds on a record (FilmCard), one grounded on a table's row type (FilmRow), and one nothing reaches
 * (Unbacked); and {@code undecided/type-backing-conflict}, whose Film a table binds and a producer
 * also grounds on a class.
 */
class TypeMemberScopeTest {

    private static final String DOCUMENT = "scenarios/producer-backing-shapes";
    private static final String RECORD = "no.sikt.graphitron.rewrite.test.backing.TitleRecord";
    /** Film bound to film and grounded by a producer on a holder class too. */
    private static final String CONTESTED = "undecided/type-backing-conflict";
    private static final String HOLDER = "no.sikt.graphitron.rewrite.test.services.FilmBlurbHolder";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aTableBindingScopesTheTypeToItsTable() {
        assertThat(scope("Film"))
            .get()
            .isInstanceOfSatisfying(TypeMemberScope.Scope.Tables.class, tables ->
                assertThat(tables.candidates()).singleElement()
                    .extracting(t -> t.tableName()).isEqualTo("film"));
    }

    /**
     * The precedence this reader owns, and the case that shows it is a precedence rather than an
     * agreement: both relations answer, they answer differently, and the binding wins. The class
     * reader is asked alongside so the disagreement is visible rather than inferred.
     */
    @Test
    void aTableBindingBeatsTheClassAProducerGrounds() {
        Optional<String> backing = FACTS.read(CONTESTED,
            graph -> TypeBackingClass.of(graph.handle(), "Film"));
        assertThat(backing)
            .as("the producer grounds the type on its own return, and the store says so")
            .contains(HOLDER);
        Optional<TypeMemberScope.Scope> scope = FACTS.read(CONTESTED, graph -> TypeMemberScope.of(graph.handle(), "Film"));
        assertThat(scope)
            .get()
            .isInstanceOf(TypeMemberScope.Scope.Tables.class);
    }

    @Test
    void aProducerGroundsTheTypeToItsClass() {
        assertThat(scope("FilmCard"))
            .contains(new TypeMemberScope.Scope.Members(RECORD));
    }

    /**
     * Nothing binds this type and a producer grounds it on a class, so the class arm answers, and
     * the class is the row type jOOQ generated for {@code film}. Reading it for member slots would
     * find none, the classpath census excluding the generated package; the table it is the record of
     * is what an author writing a column name here means.
     */
    @Test
    void aClassThatIsATablesRecordScopesToTheTable() {
        assertThat(scope("FilmRow"))
            .get()
            .isInstanceOfSatisfying(TypeMemberScope.Scope.Tables.class, tables ->
                assertThat(tables.candidates()).singleElement()
                    .extracting(t -> t.tableName()).isEqualTo("film"));
    }

    @Test
    void aTypeNothingBindsAndNoClassStandsForHasNoScope() {
        assertThat(scope("Unbacked")).isEmpty();
        assertThat(scope("NoSuchType")).isEmpty();
    }

    private static Optional<TypeMemberScope.Scope> scope(String typeName) {
        return FACTS.read(DOCUMENT, graph -> TypeMemberScope.of(graph.handle(), typeName));
    }
}
