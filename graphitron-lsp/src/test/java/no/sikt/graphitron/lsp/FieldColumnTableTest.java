package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.facts.FieldColumnTable;
import no.sikt.graphitron.lsp.facts.FieldColumnTable.Scope;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which table a column name written at a field's site resolves against, read off the field's join
 * paths, their stops, its path claim and its producer claims over one captured graph: a table where
 * one answers, a silence where the parent must not stand in, and nothing where the parent's own
 * binding is the answer. Reads {@code undecided/field-column-table}, whose claims are the rows each
 * case resolves from.
 */
class FieldColumnTableTest {

    private static final String DOCUMENT = "undecided/field-column-table";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static Optional<Scope> scope(String type, String field) {
        return FACTS.read(DOCUMENT, graph -> FieldColumnTable.of(graph.handle(), type, field));
    }

    @Test
    void aScalarsWrittenPathResolvesWhereItsWalkArrives() {
        assertThat(scope("Film", "actorName")).get()
            .isInstanceOfSatisfying(Scope.Resolved.class, r -> assertThat(r.table().tableName()).isEqualTo("actor"));
    }

    @Test
    void aWrittenPathThatStopsIsSilent() {
        assertThat(scope("Film", "languageName")).containsInstanceOf(Scope.Silent.class);
        assertThat(scope("Film", "nowhere")).containsInstanceOf(Scope.Silent.class);
    }

    @Test
    void aWrittenPathNoJoinPathReachesIsSilent() {
        assertThat(scope("Film", "credits")).containsInstanceOf(Scope.Silent.class);
    }

    @Test
    void anInputFieldsWrittenPathResolvesWhereItsJoinPathLands() {
        assertThat(scope("FilmFilter", "languageName")).get()
            .isInstanceOfSatisfying(Scope.Resolved.class, r -> assertThat(r.table().tableName()).isEqualTo("language"));
    }

    @Test
    void anObjectFieldWithNothingWrittenResolvesOnItsTargetsTable() {
        assertThat(scope("Film", "languages")).get()
            .isInstanceOfSatisfying(Scope.Resolved.class, r -> assertThat(r.table().tableName()).isEqualTo("language"));
        assertThat(scope("Film", "pagedLanguages")).get()
            .isInstanceOfSatisfying(Scope.Resolved.class, r -> assertThat(r.table().tableName()).isEqualTo("language"));
    }

    @Test
    void aScalarWithNothingWrittenLeavesItToItsParent() {
        assertThat(scope("Film", "title")).isEmpty();
    }

    @Test
    void producerClaimsThatDisagreeAreSilent() {
        assertThat(scope("Film", "contested")).containsInstanceOf(Scope.Silent.class);
    }
}
