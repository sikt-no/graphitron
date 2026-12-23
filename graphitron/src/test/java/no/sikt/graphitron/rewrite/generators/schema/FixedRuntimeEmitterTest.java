package no.sikt.graphitron.rewrite.generators.schema;

import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.emit.KeyLimitsEmitter;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@PipelineTier
class FixedRuntimeEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void writesTheSevenRuntimeClassesUnderTheSchemaPackage() {
        assertThat(FixedRuntimeEmitter.render("com.example.gen"))
            .extracting(FixedRuntimeEmitter.Unit::kind, unit -> unit.ref().fqcn(), unit -> unit.spec().name())
            .containsExactly(
                tuple(GlobalUnitKind.GRAPHITRON_CONTEXT, "com.example.gen.schema.GraphitronContext", "GraphitronContext"),
                tuple(GlobalUnitKind.TRANSACTION_PROVIDER, "com.example.gen.schema.GraphitronTransactionProvider",
                    "GraphitronTransactionProvider"),
                tuple(GlobalUnitKind.CONSTRAINT_VIOLATIONS, "com.example.gen.schema.ConstraintViolations",
                    "ConstraintViolations"),
                tuple(GlobalUnitKind.CLIENT_EXCEPTION, "com.example.gen.schema.GraphitronClientException",
                    "GraphitronClientException"),
                tuple(GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION, "com.example.gen.schema.ZeroRowsMatchedException",
                    "ZeroRowsMatchedException"),
                tuple(GlobalUnitKind.ERROR_ROUTER, "com.example.gen.schema.ErrorRouter", "ErrorRouter"),
                tuple(GlobalUnitKind.OUTCOME, "com.example.gen.schema.Outcome", "Outcome"));
    }

    @Test
    void theVoucherRuntimeIsThreeClassesUnderTheSchemaPackage() {
        assertThat(FixedRuntimeEmitter.renderVoucherRuntime("com.example.gen"))
            .extracting(FixedRuntimeEmitter.Unit::kind, unit -> unit.ref().fqcn(), unit -> unit.spec().name())
            .containsExactly(
                tuple(GlobalUnitKind.VOUCHER_CODEC, "com.example.gen.schema.VoucherCodec", "VoucherCodec"),
                tuple(GlobalUnitKind.VOUCHER_KEYS, "com.example.gen.schema.VoucherKeys", "VoucherKeys"),
                tuple(GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION, "com.example.gen.schema.VoucherRejectedException",
                    "VoucherRejectedException"));
    }

    /** The key limits a document's plan has the lookups for, as a generating run writes them. */
    private static java.util.List<GlobalUnitKind> keyLimitKinds(String document) {
        var plan = TestSchemaHelper.documentPlan(FACTS, document);
        return FixedRuntimeEmitter.renderKeyLimits("com.example.gen", plan.keyLookups()).stream()
            .map(FixedRuntimeEmitter.Unit::kind).toList();
    }

    @Test
    void aBuildWithEntitiesAndNoNodeTypeHasTheRepresentationLimitAlone() {
        assertThat(keyLimitKinds("scenarios/federation-key-field-set"))
            .containsExactly(GlobalUnitKind.REPRESENTATION_LIMIT, GlobalUnitKind.KEY_LIMITS);
    }

    @Test
    void aBuildWithNodesAndNoEntityKeyHasTheNodeIdLimitAlone() {
        assertThat(keyLimitKinds("scenarios/node-served-by-id"))
            .containsExactly(GlobalUnitKind.NODE_ID_LIMIT, GlobalUnitKind.KEY_LIMITS);
    }

    /**
     * The node lookup is gated on the walk's resolvable node types, which counts a node whose id reads
     * a column; the store's nodes served by id does not. The limit follows the lookup, so it is written
     * here too, where no node is served by id, and the document's generated code compiles.
     */
    @Test
    void aBuildWhoseOnlyNodeReadsItsIdFromAColumnStillHasTheNodeIdLimit() {
        assertThat(keyLimitKinds("scenarios/node-served-by-column-id-only"))
            .containsExactly(GlobalUnitKind.NODE_ID_LIMIT, GlobalUnitKind.KEY_LIMITS);
    }

    @Test
    void aBuildWithNeitherLookupHasNoKeyLimit() {
        assertThat(FixedRuntimeEmitter.renderKeyLimits("com.example.gen", KeyLimitsEmitter.Lookups.none())).isEmpty();
    }

    /**
     * The package is read off the run's captured output coordinates, so a store holding none, as
     * a validating run's does, refuses rather than writing under a package nobody configured. The
     * reading itself is exercised wherever a run generates, the incremental compile harness among
     * them.
     */
    @Test
    void aStoreWithNoOutputCoordinatesRefuses() {
        assertThatThrownBy(() -> TestSchemaHelper.withStoreOver("type Query { x: String }",
                store -> FixedRuntimeEmitter.render(store, no.sikt.graphitron.emit.VoucherRuntime.Roles.none())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("has no output coordinates in the store");
    }
}
