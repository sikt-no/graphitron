package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.session.SessionIdentityFixtures;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the produced global command relation as data, without javapoet: which kinds appear over a
 * given fixture (non-vacuity), which kinds the membership predicates exclude (boundary), that the
 * relation is keyed (each kind at most once, enforced structurally by {@link EmitPlan}'s
 * constructor and re-asserted here over real fixtures), and that every committed unit is named by
 * the plan's own naming vocabulary.
 */
@PipelineTier
class EmitPlanTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PLAIN_SDL = "type Query { x: String }";

    /**
     * The kinds present for every schema, regardless of shape or configuration. The fixed runtime
     * classes are not planned at all: {@link no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter} writes them.
     */
    private static final EnumSet<GlobalUnitKind> UNCONDITIONAL = EnumSet.complementOf(EnumSet.of(
        GlobalUnitKind.ONE_OF_DIRECTIVE_SDL,
        GlobalUnitKind.ENTITY_FETCHER_DISPATCH,
        GlobalUnitKind.QUERY_NODE_FETCHER,
        GlobalUnitKind.FACETS,
        GlobalUnitKind.GRAPHITRON_CONTEXT,
        GlobalUnitKind.TRANSACTION_PROVIDER,
        GlobalUnitKind.CONSTRAINT_VIOLATIONS,
        GlobalUnitKind.CLIENT_EXCEPTION,
        GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION,
        GlobalUnitKind.ERROR_ROUTER,
        GlobalUnitKind.OUTCOME,
        GlobalUnitKind.VOUCHER_CODEC,
        GlobalUnitKind.VOUCHER_KEYS,
        GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION,
        GlobalUnitKind.VOUCHER_FETCHERS,
        GlobalUnitKind.VOUCHED_VALUE_LIMIT,
        GlobalUnitKind.REPRESENTATION_LIMIT,
        GlobalUnitKind.NODE_ID_LIMIT,
        GlobalUnitKind.KEY_LIMITS,
        GlobalUnitKind.GENERATED_SCALARS,
        GlobalUnitKind.CONNECTIONS));

    @Test
    void plainSchema_producesTheUnconditionalKinds() {
        var plan = producePlain();

        assertThat(kinds(plan))
            .as("every unconditional kind exactly once; the gated kinds' excluded shapes appear zero times")
            .isEqualTo(UNCONDITIONAL);
    }

    @Test
    void everyCommittedUnitIsAnchoredAtTheOutputPackage() {
        var plan = producePlain();
        assertThat(plan.globals())
            .allSatisfy(command -> assertThat(command.units())
                .allSatisfy(unit -> assertThat(unit.packageName())
                    .as("unit %s of %s", unit.simpleName(), command.kind())
                    .startsWith(DEFAULT_OUTPUT_PACKAGE)));
    }

    @Test
    void connectionRuntime_commitsTheFixedUnitsTheKeyAndTheConnectionContract() {
        var plan = producePlain();
        assertThat(unitNames(plan, GlobalUnitKind.CONNECTION_RUNTIME))
            .containsExactly("PinnedConnection", "GraphitronRuntime", "OwnedConnections", "ConnectionKey",
                "FetcherErrorLog", "FetcherErrorResponse", "BatchSizeLimit", "ConnectionSource", "Lease",
                "KeyNotPermitted", "AcquisitionFailedException", "RequestRejectedException", "ConnectionSources");
    }

    @Test
    void connectionRuntime_commitsTheSameUnitsWhenIdentityIsSupplied_andNoSessionUnit() {
        // Session identity is the request's connection source's to set: a graph supplying it plans
        // the same contract units, and no session state, hook or mount rejection of its own.
        GraphitronSchemaBuilder.Bundle bundle = TestSchemaHelper.walkBundle(PLAIN_SDL);
        var plan = EmitPlan.produceWithoutStore(bundle.model(), bundle.federationLink(), bundle.usesOneOf(),
            DEFAULT_OUTPUT_PACKAGE, SessionIdentityFixtures.handleLess());
        assertThat(unitNames(plan, GlobalUnitKind.CONNECTION_RUNTIME))
            .containsExactly("PinnedConnection", "GraphitronRuntime", "OwnedConnections", "ConnectionKey",
                "FetcherErrorLog", "FetcherErrorResponse", "BatchSizeLimit", "ConnectionSource", "Lease",
                "KeyNotPermitted", "AcquisitionFailedException", "RequestRejectedException", "ConnectionSources");
    }

    @Test
    void oneOfRow_requiresBothFederationAndOneOfUse() {
        var model = TestSchemaHelper.walkBundle(PLAIN_SDL).model();

        var both = EmitPlan.produceWithoutStore(model, true, true, DEFAULT_OUTPUT_PACKAGE);
        assertThat(kinds(both)).contains(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL);
        assertThat(unitNames(both, GlobalUnitKind.ONE_OF_DIRECTIVE_SDL)).containsExactly("OneOfDirectiveSdl");

        var federationOnly = EmitPlan.produceWithoutStore(model, true, false, DEFAULT_OUTPUT_PACKAGE);
        assertThat(kinds(federationOnly)).doesNotContain(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL);

        // The non-federation printer already prints the definition, so @oneOf alone commits nothing.
        var oneOfOnly = EmitPlan.produceWithoutStore(model, false, true, DEFAULT_OUTPUT_PACKAGE);
        assertThat(kinds(oneOfOnly)).doesNotContain(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL);
    }

    @Test
    void devExecutorRow_isPresentUnderFederation() {
        var model = TestSchemaHelper.walkBundle(PLAIN_SDL).model();
        var federated = EmitPlan.produceWithoutStore(model, true, false, DEFAULT_OUTPUT_PACKAGE);
        assertThat(kinds(federated)).contains(GlobalUnitKind.DEV_EXECUTOR);
    }

    /**
     * The node fetcher exists exactly where the store states a resolvable node over a table: a node
     * served by id, and a node whose id reads a column too, which Query.node answers for by finding
     * nothing; never for a graph whose nodes another subgraph owns, nor for a plan with no store.
     */
    @Test
    void queryNodeFetcherRow_appearsExactlyWhereTheStoreStatesAResolvableNode() {
        var served = TestSchemaHelper.documentPlan(FACTS, "scenarios/node-served-by-id");
        assertThat(unitNames(served, GlobalUnitKind.QUERY_NODE_FETCHER)).containsExactly("QueryNodeFetcher");

        assertThat(kinds(TestSchemaHelper.documentPlan(FACTS, "scenarios/node-served-by-column-id-only")))
            .contains(GlobalUnitKind.QUERY_NODE_FETCHER);

        assertThat(kinds(TestSchemaHelper.documentPlan(FACTS, "scenarios/node-stub-only")))
            .doesNotContain(GlobalUnitKind.QUERY_NODE_FETCHER);

        assertThat(kinds(producePlain()))
            .doesNotContain(GlobalUnitKind.QUERY_NODE_FETCHER);
    }

    /**
     * The dispatch row is the sealed relation's one data-carrying arm: it exists exactly where an entity
     * key states an entity, read off the store, and its outbound refs are those types' projection
     * classes. A node of a federation-linked graph is an entity by the key minted for it; a node of a
     * graph with no federation link is no entity, {@code Query.node} resolving it apart, so the plan
     * commits no dispatch.
     */
    @Test
    void entityDispatchRow_carriesItsDispatchTargets(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
        var plan = TestSchemaHelper.storeBackedPlan(directory, """
            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])
            type Film implements Node @table(name: "film") @node(keyColumns: ["film_id"]) {
                id: ID!
            }
            type Query { film: Film }
            """);

        var dispatch = plan.globals().stream()
            .filter(command -> command.kind() == GlobalUnitKind.ENTITY_FETCHER_DISPATCH)
            .findFirst().orElseThrow();
        assertThat(dispatch).isInstanceOf(GlobalCommand.EntityDispatch.class);
        assertThat(((GlobalCommand.EntityDispatch) dispatch).dispatchTargets())
            .extracting(UnitRef::fqcn)
            .containsExactly(DEFAULT_OUTPUT_PACKAGE + ".types.Film");
    }

    @Test
    void anUnfederatedNodeCommitsNoEntityDispatch(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
        var plan = TestSchemaHelper.storeBackedPlan(directory, """
            type Film implements Node @table(name: "film") @node(keyColumns: ["film_id"]) {
                id: ID!
            }
            type Query { film: Film node(id: ID!): Node }
            """);
        assertThat(kinds(plan)).contains(GlobalUnitKind.QUERY_NODE_FETCHER)
            .doesNotContain(GlobalUnitKind.ENTITY_FETCHER_DISPATCH);
    }

    @Test
    void bundleLandsTheOneOfFactOnce() {
        assertThat(TestSchemaHelper.walkBundle(PLAIN_SDL).usesOneOf()).isFalse();
        assertThat(TestSchemaHelper.walkBundle("""
            type Query { x(filter: Filter): String }
            input Filter @oneOf { byId: ID byName: String }
            """).usesOneOf()).isTrue();
    }

    private static EmitPlan producePlain() {
        GraphitronSchemaBuilder.Bundle bundle = TestSchemaHelper.walkBundle(PLAIN_SDL);
        return EmitPlan.produceWithoutStore(bundle.model(), bundle.federationLink(), bundle.usesOneOf(),
            DEFAULT_OUTPUT_PACKAGE);
    }

    private static Set<GlobalUnitKind> kinds(EmitPlan plan) {
        Map<GlobalUnitKind, GlobalCommand> byKind = plan.globals().stream()
            .collect(Collectors.toMap(GlobalCommand::kind, Function.identity()));
        return byKind.keySet();
    }

    private static List<String> unitNames(EmitPlan plan, GlobalUnitKind kind) {
        return plan.globals().stream()
            .filter(command -> command.kind() == kind)
            .flatMap(command -> command.units().stream())
            .map(UnitRef::simpleName)
            .toList();
    }
}
