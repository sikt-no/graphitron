package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.DmlKind;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.model.diagnostics.Arity;
import no.sikt.graphitron.rewrite.model.KeyLift;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline-tier coverage for single-record DML payloads: plain SDL Object payload types whose
 * single {@code @table}-element data field admits without an authored Java carrier.
 *
 * <p>A write verb's root is the store's whole, its payload's fields included where the store renders
 * them; what is left here is how the walk binds a carrier its own fields still read.
 */
@PipelineTier
class SingleRecordPayloadPipelineTest {

    // ===== Trigger admission =====

    @ParameterizedTest
    @EnumSource(value = DmlKind.class, names = {"UPDATE"})
    void payload_bulkInput_listDataField_dataFieldClassifiesAsBatchedTableField(DmlKind kind) {
        var schema = TestSchemaHelper.buildSchema(payloadDml(kind, "type FilmPayload { films: [Film!] }"));

        var dataField = schema.field("FilmPayload", "films");
        // The payload data field classifies as a record-sourced BatchedTableField — a
        // source=target re-fetch keyed on the PK read off the produced record(s).
        assertThat(dataField).isInstanceOf(ChildField.BatchedTableField.class);
        var btf = (ChildField.BatchedTableField) dataField;
        assertThat(btf.returnType()).isInstanceOf(ReturnTypeRef.TableBoundReturnType.class);
        assertThat(btf.returnType().table().tableName()).isEqualTo("film");
        assertThat(btf.returnType().wrapper()).isInstanceOf(FieldWrapper.List.class);
        // SourceKey shape: KeyLift.ProducedRecords lift, Wrap.Row, single LiftedHop (source=target),
        // PK columns. The bulk (list) data field is per-key cardinality MANY (the held collection).
        var sk = btf.sourceKey();
        assertThat(btf.lift()).isInstanceOf(KeyLift.ProducedRecords.class);
        assertThat(sk.wrap()).isInstanceOf(SourceKey.Wrap.Row.class);
        assertThat(btf.joinPath()).isEmpty();
        assertThat(btf.parentCorrelation())
            .isInstanceOf(no.sikt.graphitron.rewrite.model.ParentCorrelation.OnLiftedSlots.class);
        assertThat(((KeyLift.ProducedRecords) btf.lift()).arity()).isEqualTo(Arity.MANY);
        assertThat(sk.columns()).extracting(c -> c.sqlName()).containsExactly("film_id");
    }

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

    // ===== Carrier binding: plain SDL Object binds to its producer's JooqTableRecordType =====

    @Test
    void payload_plainSdlObject_bindsToJooqTableRecordType() {
        var schema = TestSchemaHelper.buildSchema(payloadDml(DmlKind.UPDATE,
            "type FilmPayload { films: [Film!] }"));
        var carrierType = schema.type("FilmPayload");
        // A DML carrier binds to its RETURNING table's record.
        assertThat(carrierType).isInstanceOf(GraphitronType.JooqTableRecordType.class);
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

    // ===== Ungrounded-carrier diagnostics (shape-matched steers) =====
    //
    // A structurally well-formed carrier payload that no DML producer bound is published by the
    // recognizer as CarrierBinding.NotACarrier.UngroundedDmlCarrier, and the rejection wording forks
    // on its element kind. A record- or ID-element carrier resolves no write-target rung, which the
    // store refuses as WRITE_WITHOUT_TABLE before the walk runs. The @table-element population reaches
    // MutationInputResolver.validateReturnType's scalar arm instead, and post-fix nothing an SDL
    // fixture can express lands there: a @table-element payload that resolves rung 1 at classify
    // time resolved it at grounding time too, so it grounds. The residual population there is a
    // payload whose table resolved but whose jOOQ record class would not load, which no schema
    // fixture can produce; the flipped errors-bearing fixtures above are the pin that this shape
    // classifies rather than reaching that seat at all.

    // ===== Helpers =====

    private static String mutationName(DmlKind kind) {
        return switch (kind) {
            case INSERT -> "createFilm";
            case UPDATE -> "updateFilm";
            case DELETE -> "deleteFilm";
            case UPSERT -> "upsertFilm";
        };
    }

    private static String inputBody(DmlKind kind) {
        // UPDATE's SET/WHERE partition is derived by the UpdateRowsWalker (PK-or-UK
        // matched-key membership): filmId (PK) into WHERE, title into SET. UPSERT is refused
        // upstream before any partition runs.
        return switch (kind) {
            case INSERT -> "title: String";
            case UPDATE -> "filmId: Int! @field(name: \"film_id\"), title: String";
            case DELETE -> "filmId: Int! @field(name: \"film_id\")";
            case UPSERT -> "filmId: Int! @field(name: \"film_id\"), title: String";
        };
    }

    /**
     * The {@code @mutation(...)} directive for {@code kind}. INSERT / UPDATE derive their write
     * target from a payload whose single data field is a {@code @table}-element, an errors-shaped
     * sibling notwithstanding: the carrier scan skips errors fields, so a payload carrying one
     * return-derives exactly as a bare payload does. Two kinds of fixture still pass
     * {@code tableArg} to name the write target with {@code @mutation(table:)}: one whose payload
     * is a deliberately broken carrier shape (which return-derives nothing, so the explicit
     * argument is what carries classification past write-target resolution to the behavior under
     * test), and one that is testing the explicit argument itself. DELETE has no return-derived
     * rung and always names its table.
     */
    private static String mutationDirective(DmlKind kind, boolean tableArg) {
        String table = (tableArg || kind == DmlKind.DELETE) ? ", table: \"film\"" : "";
        return "@mutation(typeName: " + kind.name() + table + ")";
    }

    /** Bulk input ({@code [FilmInput!]!}) → list data field; return-derived write target. */
    private static String payloadDml(DmlKind kind, String payloadType) {
        return payloadDml(kind, payloadType, false);
    }

    /** Bulk input with an explicit {@code @mutation(table:)} write target when {@code tableArg}. */
    private static String payloadDml(DmlKind kind, String payloadType, boolean tableArg) {
        return """
            type Film @table(name: "film") { title: String }
            input FilmInput { %s }
            %s
            type Query { x: String }
            type Mutation { %s(in: [FilmInput!]!): FilmPayload %s }
            """.formatted(inputBody(kind), payloadType, mutationName(kind), mutationDirective(kind, tableArg));
    }

    private static long countMatches(String src, Pattern pattern) {
        return pattern.matcher(src).results().count();
    }
}
