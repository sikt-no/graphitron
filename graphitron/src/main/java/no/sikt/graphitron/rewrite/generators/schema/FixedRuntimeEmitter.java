package no.sikt.graphitron.rewrite.generators.schema;

import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.command.UnitRef;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.ConnectionsEmitter;
import no.sikt.graphitron.emit.ConnectionsQuery;
import no.sikt.graphitron.emit.FacetTypesQuery;
import no.sikt.graphitron.emit.FacetsEmitter;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.rewrite.generators.util.GraphitronContextInterfaceGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTPUT;

/**
 * The runtime classes every generating run writes the same way: the request context interface, the
 * transaction provider, the constraint-violation helper, the client exception, the zero-rows-matched
 * exception, the error router and the outcome carrier. What they say depends on nothing but the package they are written under, so
 * there is nothing to plan: this reads the package off {@code store_graph_output} and renders. A graph
 * that issues or accepts vouchers adds the voucher runtime ({@link no.sikt.graphitron.emit.VoucherRuntime}),
 * whose gate is the store's, and one that accepts adds the {@code VouchedValueLimit} hook the connection
 * runtime names there. A graph with {@code _entities} or {@code nodes} adds the limits on the keys
 * those lookups are given and {@code KeyLimits}, which asks them ({@link no.sikt.graphitron.emit.KeyLimitsEmitter}),
 * for the lookups the build has ({@link #keyLookups}).
 *
 * <p>Beside them it writes the runtime classes rendered from the store's facts rather than from
 * the package alone: {@code Connections}, the connection and edge classes every connection
 * producer builds, read by {@link ConnectionsQuery}, written exactly when the graph has a
 * connection type; {@code Facets}, the records a faceted connection hands out, read by
 * {@link FacetTypesQuery}, written exactly when the graph has a facets type; and {@code GeneratedScalars}, the scalars Graphitron generates, read by
 * {@link no.sikt.graphitron.emit.GeneratedScalarQuery}, written exactly when the graph declares
 * one; and {@code QueryNodeFetcher}, the node lookup, written exactly where
 * {@link no.sikt.graphitron.emit.NodeFetcherQuery} says the graph serves nodes. None needs a plan.
 *
 * <p>The units it returns are the record of what was written, which the incremental compile graph
 * reads in place of a planned entry per class.
 *
 * <p>It lives beside its renderers rather than in {@code no.sikt.graphitron.emit}, whose emitters
 * name nothing of the planner or the old generators; it moves there once the renderers do.
 */
public final class FixedRuntimeEmitter {

    private FixedRuntimeEmitter() {}

    /** One rendered class and the address it lands at. */
    public record Unit(GlobalUnitKind kind, UnitRef ref, TypeSpec spec) {}

    /**
     * The fixed runtime classes of the run the store captured, with the voucher runtime where
     * {@code vouchers} says the graph issues or accepts, the run's one reading of
     * {@link no.sikt.graphitron.emit.VoucherRuntime#roles}.
     */
    public static List<Unit> render(StoreHandle store, no.sikt.graphitron.emit.VoucherRuntime.Roles vouchers) {
        return render(store, vouchers, no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups.none());
    }

    /**
     * As {@link #render(StoreHandle, no.sikt.graphitron.emit.VoucherRuntime.Roles)}, with the lookups the
     * build has ({@code keyLookups}): the {@code RepresentationLimit} hook where it has the entity
     * dispatch, the node fetcher and its {@code NodeIdLimit} hook where it has nodes, and
     * {@code KeyLimits}, which both ask, where it has either. No build has a limit without the code that
     * asks it.
     */
    public static List<Unit> render(StoreHandle store, no.sikt.graphitron.emit.VoucherRuntime.Roles vouchers,
                                    no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups) {
        String outputPackage = store.dsl()
            .select(STORE_GRAPH_OUTPUT.OUTPUT_PACKAGE)
            .from(STORE_GRAPH_OUTPUT)
            .where(STORE_GRAPH_OUTPUT.GRAPH_NAME.eq(store.graphName()))
            .fetchOptional(STORE_GRAPH_OUTPUT.OUTPUT_PACKAGE)
            .orElseThrow(() -> new IllegalStateException("graph '" + store.graphName()
                + "' has no output coordinates in the store; only a generating run writes classes"));
        var out = new ArrayList<>(render(outputPackage));
        if (vouchers.any()) {
            out.addAll(renderVoucherRuntime(outputPackage));
        }
        if (vouchers.accepts()) {
            add(out, GlobalUnitKind.VOUCHED_VALUE_LIMIT, new GeneratedUnits(outputPackage).singleton(GeneratedUnits.SUB_SCHEMA,
                    no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator.VOUCHED_VALUE_LIMIT_CLASS_NAME),
                List.of(no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator
                    .renderVouchedValueLimit(outputPackage)));
        }
        out.addAll(renderKeyLimits(outputPackage, keyLookups));
        out.addAll(renderNodeFetcher(store, outputPackage, keyLookups));
        var issues = no.sikt.graphitron.emit.VoucherIssueQuery.read(store);
        if (!issues.byCoordinate().isEmpty()) {
            add(out, GlobalUnitKind.VOUCHER_FETCHERS, new GeneratedUnits(outputPackage).vouchers(),
                List.of(no.sikt.graphitron.emit.VoucherIssueEmitter.render(issues, outputPackage)));
        }
        var generated = no.sikt.graphitron.emit.GeneratedScalarQuery.read(store);
        if (!generated.scalars().isEmpty()) {
            add(out, GlobalUnitKind.GENERATED_SCALARS, new GeneratedUnits(outputPackage).generatedScalars(),
                List.of(no.sikt.graphitron.emit.GeneratedScalarEmitter.render(generated, outputPackage)));
        }
        var shapes = ConnectionsQuery.read(store);
        if (!shapes.connections().isEmpty()) {
            var units = new GeneratedUnits(outputPackage);
            add(out, GlobalUnitKind.CONNECTIONS, units.connections(),
                ConnectionsEmitter.emit(shapes, outputPackage, new ConnectionsEmitter.Runtime(
                    className(units.pageInfo()), className(units.facets()), className(units.errorRouter()))));
        }
        var facetsTypes = FacetTypesQuery.read(store);
        if (!facetsTypes.isEmpty()) {
            add(out, GlobalUnitKind.FACETS, new GeneratedUnits(outputPackage).facets(),
                FacetsEmitter.emit(facetsTypes, outputPackage));
        }
        return List.copyOf(out);
    }

    private static ClassName className(UnitRef ref) {
        return ClassName.get(ref.packageName(), ref.simpleName());
    }

    /**
     * Which of the two lookups that take a list of keys a run of {@code plan} has: {@code _entities}
     * where the plan carries the entity dispatch, {@code nodes} where
     * {@link no.sikt.graphitron.emit.NodeFetcherQuery} says the store serves nodes. Read once per run;
     * the limits, the node fetcher and the connection runtime are written for this one answer.
     */
    public static no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups(
            no.sikt.graphitron.plan.EmitPlan plan, StoreHandle store) {
        return new no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups(
            plan.globals().stream().anyMatch(no.sikt.graphitron.command.GlobalCommand.EntityDispatch.class::isInstance),
            no.sikt.graphitron.emit.NodeFetcherQuery.serves(store));
    }

    /** The node fetcher, its members read off {@code store}, where {@code keyLookups} says the build has nodes. */
    public static List<Unit> renderNodeFetcher(StoreHandle store, String outputPackage,
                                               no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups) {
        if (!keyLookups.nodes()) {
            return List.of();
        }
        var out = new ArrayList<Unit>();
        add(out, GlobalUnitKind.QUERY_NODE_FETCHER, new GeneratedUnits(outputPackage).queryNodeFetcher(),
            no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator.generate(store));
        return List.copyOf(out);
    }

    /** The limits on the keys a lookup is given, and the class asking them, for the lookups a build has. */
    public static List<Unit> renderKeyLimits(String outputPackage, no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups) {
        var units = new GeneratedUnits(outputPackage);
        var out = new ArrayList<Unit>();
        if (keyLookups.entities()) {
            add(out, GlobalUnitKind.REPRESENTATION_LIMIT,
                units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.KeyLimitsEmitter.REPRESENTATION_LIMIT),
                List.of(no.sikt.graphitron.emit.KeyLimitsEmitter.representationLimit(outputPackage)));
        }
        if (keyLookups.nodes()) {
            add(out, GlobalUnitKind.NODE_ID_LIMIT,
                units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.KeyLimitsEmitter.NODE_ID_LIMIT),
                List.of(no.sikt.graphitron.emit.KeyLimitsEmitter.nodeIdLimit(outputPackage)));
        }
        if (keyLookups.any()) {
            add(out, GlobalUnitKind.KEY_LIMITS,
                units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.KeyLimitsEmitter.CLASS_NAME),
                List.of(no.sikt.graphitron.emit.KeyLimitsEmitter.keyLimits(outputPackage, keyLookups)));
        }
        return List.copyOf(out);
    }

    /** The voucher runtime written under {@code outputPackage}, in a graph that issues or accepts. */
    public static List<Unit> renderVoucherRuntime(String outputPackage) {
        var units = new GeneratedUnits(outputPackage);
        var specs = no.sikt.graphitron.emit.VoucherRuntime.render(outputPackage);
        var out = new ArrayList<Unit>();
        add(out, GlobalUnitKind.VOUCHER_CODEC,
            units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.VoucherRuntime.CODEC), specs.subList(0, 1));
        add(out, GlobalUnitKind.VOUCHER_KEYS,
            units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.VoucherRuntime.KEYS), specs.subList(1, 2));
        add(out, GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION,
            units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.VoucherRuntime.REJECTED), specs.subList(2, 3));
        return List.copyOf(out);
    }

    /** The fixed runtime classes written under {@code outputPackage}. */
    public static List<Unit> render(String outputPackage) {
        var units = new GeneratedUnits(outputPackage);
        var out = new ArrayList<Unit>();
        add(out, GlobalUnitKind.GRAPHITRON_CONTEXT,
            units.singleton(GeneratedUnits.SUB_SCHEMA, GraphitronContextInterfaceGenerator.CLASS_NAME),
            GraphitronContextInterfaceGenerator.generate());
        add(out, GlobalUnitKind.TRANSACTION_PROVIDER,
            units.singleton(GeneratedUnits.SUB_SCHEMA, GraphitronTransactionProviderGenerator.CLASS_NAME),
            GraphitronTransactionProviderGenerator.generate(outputPackage));
        add(out, GlobalUnitKind.CONSTRAINT_VIOLATIONS,
            units.singleton(GeneratedUnits.SUB_SCHEMA, ConstraintViolationsClassGenerator.CLASS_NAME),
            ConstraintViolationsClassGenerator.generate(outputPackage));
        add(out, GlobalUnitKind.CLIENT_EXCEPTION, units.clientException(),
            GraphitronClientExceptionClassGenerator.generate());
        add(out, GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION, units.zeroRowsMatchedException(),
            ZeroRowsMatchedExceptionClassGenerator.generate());
        add(out, GlobalUnitKind.ERROR_ROUTER, units.errorRouter(),
            ErrorRouterClassGenerator.generate(outputPackage));
        add(out, GlobalUnitKind.OUTCOME, units.outcome(),
            OutcomeClassGenerator.generate(outputPackage));
        return List.copyOf(out);
    }

    private static void add(List<Unit> out, GlobalUnitKind kind, UnitRef ref, List<TypeSpec> specs) {
        if (specs.size() != 1 || !specs.get(0).name().equals(ref.simpleName())) {
            throw new IllegalStateException(kind + " rendered " + specs.stream().map(TypeSpec::name).toList()
                + " where one class named '" + ref.simpleName() + "' was expected");
        }
        out.add(new Unit(kind, ref, specs.get(0)));
    }
}
