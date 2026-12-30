package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The keys {@link LookupKeyset#read} states for a root lookup whose input object carries a node id, read over
 * the {@code scenarios/inline-list-lookup-key} fact document: {@code Query.detailsByKey} takes a
 * {@code PresenceDetailKey} of a column, {@code city}, and a host's node id, {@code host}, whose key the
 * detail's foreign key carries back to {@code presence_detail.host_id}.
 */
@PipelineTier
class RootLookupKeysTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static Map<String, List<LookupKeyset.LookupArg>> stated;

    @BeforeAll
    static void read() {
        stated = FACTS.read("scenarios/inline-list-lookup-key", graph -> LookupKeyset.read(graph.handle()));
    }

    @Test
    void anInputObjectsNodeIdIsDecodedOntoTheColumnItsForeignKeyCarriesItTo() {
        assertThat(stated.get("Query.detailsByKey")).singleElement()
            .isInstanceOfSatisfying(LookupKeyset.LookupArg.Fields.class, fields -> {
                assertThat(fields.argument()).isEqualTo("key");
                assertThat(fields.list()).isTrue();
                assertThat(fields.fields()).hasSize(2);
                assertThat(fields.fields().get(0)).isInstanceOfSatisfying(LookupKeyset.FieldKey.Column.class, city -> {
                    assertThat(city.field()).isEqualTo("city");
                    assertThat(city.column().sqlName()).isEqualTo("city");
                });
                assertThat(fields.fields().get(1)).isInstanceOfSatisfying(LookupKeyset.FieldKey.NodeId.class, host -> {
                    assertThat(host.field()).isEqualTo("host");
                    assertThat(host.decode().nodeType()).isEqualTo("PresenceHost");
                    assertThat(host.decode().typeId()).isEqualTo("PresenceHost");
                    assertThat(host.decode().keyColumns()).extracting(ColumnRef::sqlName).containsExactly("host_id");
                    assertThat(host.targetColumns()).extracting(ColumnRef::sqlName).containsExactly("host_id");
                    assertThat(host.decode().table().tableName()).isEqualToIgnoringCase("presence_host");
                });
            });
    }

    @Test
    void aLookupOfColumnsAloneIsStatedAsBefore() {
        assertThat(stated.get("Query.filmsByKey")).singleElement()
            .isInstanceOfSatisfying(LookupKeyset.LookupArg.Scalar.class, filmId ->
                assertThat(filmId.column().sqlName()).isEqualTo("film_id"));
    }
}
