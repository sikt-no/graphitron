package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline-tier coverage for single-record carrier payloads: plain SDL Object payload types whose
 * single {@code @table}-element data field admits without an authored Java carrier.
 *
 * <p>A write verb's root is the store's whole, its payload's fields included; what is left here is
 * how the walk binds a carrier its own fields still read.
 */
@PipelineTier
class SingleRecordPayloadPipelineTest {

    // ===== Structural carrier-shape rejection (unrecognized carrier-field shape) =====

    @Test
    void payload_recordBackedViaProducer_classifiesAsExistingPath() {
        // A reflection-backed carrier (FilmCarrier binds to the @externalField producer's return) keeps
        // the existing authored-carrier path: when the SDL shape would otherwise admit as carrier
        // (one @table-element data field), the classifier instead walks the type's fields through
        // classifyChildFieldOnResultType. No payload-carrier BatchedTableField is registered on a
        // JavaRecordType / PojoResultType.Backed.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmCarrier {
                films: [Film!]
            }
            type Inventory @table(name: "inventory") {
                carrier: FilmCarrier @externalField(reference: {className: "no.sikt.graphitron.rewrite.test.extensions.InventoryExtensions", method: "filmCardData"})
            }
            type Query { inventories: [Inventory!]! }
            """);

        var dataField = schema.field("FilmCarrier", "films");
        assertThat(dataField).isNotInstanceOf(ChildField.BatchedTableField.class);
    }

    @Test
    void authoredCarrier_atRecordWithClassName_remainsBacked() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmCarrier {
                films: [Film!]
            }
            type Inventory @table(name: "inventory") {
                carrier: FilmCarrier @externalField(reference: {className: "no.sikt.graphitron.rewrite.test.extensions.InventoryExtensions", method: "filmCardData"})
            }
            type Query { inventories: [Inventory!]! }
            """);
        var carrierType = schema.type("FilmCarrier");
        // A producer-backed carrier (FilmCardData via @externalField reflection) routes to a
        // record-backed ResultType (JavaRecordType / PojoResultType.Backed), confirming the
        // carrier-promotion path bound it to a concrete backing.
        assertThat(carrierType).isInstanceOf(GraphitronType.ResultType.class);
    }

    // ===== Cross-paths =====

    @Test
    void payload_returnedFromQueryField_isOrphanWithNoRegistration() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmPayload { films: [Film!] }
            type Query { wrappedFilms: FilmPayload }
            """);

        // Query-side carriers have no producing mutation, so the per-producer registration
        // site in FieldBuilder is never reached, and the data field carries no fieldRegistry
        // entry. graphql-java only traverses fields whose parent was produced by a fetcher;
        // an unproduced carrier's data field is never reached at runtime, so a missing
        // registration is structurally safe.
        var dataField = schema.field("FilmPayload", "films");
        assertThat(dataField).isNull();
    }

    // ===== Dispatch-arm structural regression pin =====

    @Test
    void fetcherEmitter_revertedTwoArms() throws Exception {
        // Source-level structural assertion: FetcherEmitter.dataFetcherValue has no
        // IdentityPassthrough capability arm; NestingField dispatches on its own permit. There is
        // no ConstructorField arm either: the record-sourced payload carrier is a BatchedTableField,
        // which dispatches through the DataLoader path in TypeFetcherGenerator, not a bind arm here.
        var src = Files.readString(Path.of(
            "src/main/java/no/sikt/graphitron/rewrite/generators/FetcherEmitter.java"));
        long identityArms = countMatches(src, Pattern.compile(
            "field\\s+instanceof\\s+ChildField\\.IdentityPassthrough\\b"));
        long passthroughDataArms = countMatches(src, Pattern.compile(
            "field\\s+instanceof\\s+ChildField\\.PassthroughDataField\\b"));
        long nestingFieldArms = countMatches(src, Pattern.compile(
            "field\\s+instanceof\\s+ChildField\\.NestingField\\b"));

        assertThat(identityArms)
            .as("IdentityPassthrough capability has been retired; no dispatch arm should remain")
            .isZero();
        assertThat(passthroughDataArms)
            .as("PassthroughDataField permit has been retired; no dispatch arm should remain")
            .isZero();
        assertThat(nestingFieldArms)
            .as("NestingField has its own dispatch arm")
            .isGreaterThanOrEqualTo(1);
    }

    // ===== Record-element data fields =====

    @Test
    void payload_recordElement_orphanDataFieldStaysUnregistered() {
        // Orphan record-element carriers (no producer mutation consuming the payload) leave the
        // data field unregistered. graphql-java's never-traverse-unproduced-fields guarantee makes
        // the missing registration structurally safe. Record-element identity passthrough is
        // handled by the unified per-field classifier on producer-bound parents.
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type FilmDto { title: String }
            type FilmDtoPayload { film: FilmDto }
            type Inventory @table(name: "inventory") {
                aFilmDto: FilmDto @externalField(reference: {className: "no.sikt.graphitron.rewrite.test.extensions.InventoryExtensions", method: "filmCardData"})
            }
            type Query {
                x: FilmDtoPayload
                inventories: [Inventory!]!
            }
            """);

        // A carrier-shaped payload that no producer returns (orphan) has no record to bind to
        // and is not nested under a table-backed parent, so the type pass leaves it unclassified
        // (absent from schema.types()); its data field stays unregistered. The field that returns it
        // (Query.x) classifies as UnclassifiedField, surfacing the orphan at the field edge.
        assertThat(schema.type("FilmDtoPayload")).isNull();

        assertThat(schema.field("FilmDtoPayload", "film")).isNull();
    }

    // ===== Helpers =====

    private static long countMatches(String src, Pattern pattern) {
        return pattern.matcher(src).results().count();
    }
}
