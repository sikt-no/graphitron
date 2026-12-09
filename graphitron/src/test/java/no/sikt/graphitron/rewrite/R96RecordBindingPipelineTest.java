package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline-tier coverage: reflection-driven SDL → backing-class binding through the
 * {@link no.sikt.graphitron.rewrite.RecordBindingResolver}.
 *
 * <p>Binding is reflection-only. What stays here is the binding behaviour itself: a producer's reflected return type grounds the SDL type, list carriers
 * unify on the element's table record. A type two producers back with different classes is the
 * store's {@code TYPE_BACKING_CONTESTED}, pinned by {@code defects/type-backing-contested}.
 */
@PipelineTier
class R96RecordBindingPipelineTest {

    private static final String INVENTORY_EXTENSIONS =
        "no.sikt.graphitron.rewrite.test.extensions.InventoryExtensions";

    @Test
    void singleProducerReturn_bindsToJooqTableRecord() {
        // InventoryExtensions.filmRef returns Field<FilmRecord>: the element it carries grounds
        // FilmDetails, exactly as a producer's reflected return does.
        var schema = TestSchemaHelper.buildSchema("""
            type FilmDetails {
                title: String
            }
            type Inventory @table(name: "inventory") {
                film: FilmDetails
                    @externalField(reference: {className: "%s", method: "filmRef"})
            }
            type Query { inventories: [Inventory!]! }
            """.formatted(INVENTORY_EXTENSIONS));

        var t = schema.type("FilmDetails");
        assertThat(t).isInstanceOf(GraphitronType.JooqTableRecordType.class);
        assertThat(((GraphitronType.JooqTableRecordType) t).fqClassName())
            .isEqualTo("no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord");
    }

    @Test
    void serviceListCarrier_bindsWrapperToJooqTableRecord() {
        // FilmListPayload is a plain SDL Object returned by a @service mutation whose method returns
        // List<FilmRecord>. Carriers unify on JooqTableRecordType: the wrapper binds to the
        // element's table record (the earlier "wrapper does not bind" path is retired), and the inner
        // data field reads off it through the standard record-backed path.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmListPayload { films: [Film!] }
            type Query { x: String }
            type Mutation {
                runFilms: FilmListPayload
                    @service(service: {className: "no.sikt.graphitron.rewrite.TestServiceStub", method: "getFilmsAsList"})
            }
            """);

        assertThat(schema.type("FilmListPayload"))
            .isInstanceOf(GraphitronType.JooqTableRecordType.class);
    }
}
