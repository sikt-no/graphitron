package no.sikt.graphitron.plan;

import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A root over one table whose {@code @orderBy} argument picks its order by is helped by one spec,
 * whichever route states it: the client's one order, and on a connection the cursor encoding the
 * columns that spec sorts by. The store's spec equals the walk's on what the helper
 * reads, so a cursor handed out before the store emitted the root reads its next page after. The
 * schema is the {@code scenarios/root-order-spec} fact document, walked and read once for the class.
 */
@PipelineTier
@Execution(ExecutionMode.CONCURRENT)
class RootOrderArgumentParityTest {

    private static final String DOCUMENT = "scenarios/root-order-spec";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final List<String> PICKED = List.of("filmsPicked", "filmsPickedPage");
    private static final List<String> KEYED = List.of("filmsByKeys", "filmsByKeysPage", "filmsByPath", "filmsByPathPage");

    private static GraphitronSchema walk;
    private static Map<String, RootQuery.Result> store;

    @BeforeAll
    static void readBoth() {
        walk = TestSchemaHelper.buildSchema(Scenario.load(DOCUMENT).composed());
        store = FACTS.read(DOCUMENT, graph -> {
            var roots = RootQuery.read(graph.handle());
            var byField = new HashMap<String, RootQuery.Result>();
            Stream.concat(PICKED.stream(), KEYED.stream()).forEach(name -> byField.put(name, roots.get("Query." + name)));
            return byField;
        });
    }

    private static OrderBySpec walkSpec(String fieldName) {
        return ((QueryField.QueryTableField) walk.field("Query", fieldName)).orderBy();
    }

    private static RootQuery.Emitted emitted(String fieldName) {
        var result = store.get(fieldName);
        assertThat(result).as("the store's verdict on Query." + fieldName).isInstanceOf(RootQuery.Emitted.class);
        return (RootQuery.Emitted) result;
    }

    @ParameterizedTest
    @ValueSource(strings = {"filmsPicked", "filmsPickedPage"})
    void theStoreStatesTheSpecTheWalksHelperReads(String fieldName) {
        assertThat(helperShape(storeSpecOf(emitted(fieldName)))).isEqualTo(helperShape(walkSpec(fieldName)));
    }

    /**
     * A key down a path states the same identity, path, direction and place in its
     * order as the walk's, which is what keeps a cursor, a JSON array of values by position, reading the same
     * value after the store renders the root. The number a derived key is aliased by is each emitter's
     * own, and no cursor carries it, so it is not compared.
     */
    @ParameterizedTest
    @ValueSource(strings = {"filmsByKeys", "filmsByKeysPage", "filmsByPath", "filmsByPathPage"})
    void theStoreStatesTheSortKeysTheWalkDoes(String fieldName) {
        var emitted = emitted(fieldName);
        OrderBySpec spec = emitted.choice() != null
            ? storeSpecOf(emitted)
            : fixedOf(emitted.order(), new int[1]);
        assertThat(helperShape(spec)).isEqualTo(helperShape(walkSpec(fieldName)));
    }

    /**
     * The store's choice as the walk's spec, for comparing what each states key by key.
     */
    private static OrderBySpec.Argument storeSpecOf(RootQuery.Emitted root) {
        var choice = root.choice();
        var ordinal = new int[1];
        var named = choice.orders().entrySet().stream()
            .map(e -> new OrderBySpec.NamedOrder(e.getKey(), fixedOf(e.getValue(), ordinal)))
            .toList();
        var base = fixedOf(root.order(), ordinal);
        return new OrderBySpec.Argument(choice.argument(), choice.inputType(), choice.nonNull(), named,
            choice.sortField(), choice.directionField(), base.entries().isEmpty() ? new OrderBySpec.None() : base);
    }

    /** What the helper and the cursor read of a spec. */
    private static List<String> helperShape(OrderBySpec spec) {
        var out = new ArrayList<String>();
        if (spec instanceof OrderBySpec.Fixed fixed) {
            out.add("fixed " + fixedShape(fixed));
            return out;
        }
        if (!(spec instanceof OrderBySpec.Argument argument)) {
            out.add("not an argument: " + spec);
            return out;
        }
        out.add(argument.name() + " " + argument.typeName() + " " + argument.nonNull()
            + " " + argument.sortFieldName() + " " + argument.directionFieldName());
        argument.namedOrders().forEach(named -> out.add("named " + named.name() + " " + fixedShape(named.order())));
        out.add("base " + (argument.base() instanceof OrderBySpec.Fixed fixed ? fixedShape(fixed) : argument.base()));
        return out;
    }

    private static String fixedShape(OrderBySpec.Fixed fixed) {
        return fixed.entries().stream()
            .map(entry -> entryShape(entry) + " " + entry.direction() + " " + entry.collation() + " " + entry.nullable())
            .collect(Collectors.joining(", ", "[", "]")) + " uniformAsc " + fixed.uniformAsc();
    }

    private static String entryShape(OrderBySpec.OrderEntry entry) {
        return switch (entry) {
            case OrderBySpec.ColumnOrderEntry column -> column.column().sqlName();
            case OrderBySpec.SortKeyEntry key -> switch (key.key()) {
                case OrderBySpec.SortKey.Path path -> "path " + path.hops().stream()
                    .map(hop -> hop.targetTable().tableName() + " via "
                        + ((no.sikt.graphitron.rewrite.model.On.ColumnPairs) hop.on()).keying().describe() + " "
                        + ((no.sikt.graphitron.rewrite.model.On.ColumnPairs) hop.on()).sourceSideColumns().stream()
                            .map(ColumnRef::sqlName).toList()
                        + "->" + ((no.sikt.graphitron.rewrite.model.On.ColumnPairs) hop.on()).targetSideColumns().stream()
                            .map(ColumnRef::sqlName).toList())
                    .toList() + " lands " + path.column().sqlName();
                case OrderBySpec.SortKey.Method method -> "method " + method.method().className() + "."
                    + method.method().methodName();
            };
        };
    }

    /**
     * An order's keys as the walk's fixed order, ascending throughout where every key is: a column of
     * the root's own table, or a key down a path, numbered by {@code ordinal} as the walk's resolver
     * numbers a field's keys.
     */
    private static OrderBySpec.Fixed fixedOf(List<RootQuery.Key> keys, int[] ordinal) {
        var entries = keys.stream()
            .<OrderBySpec.OrderEntry>map(key -> {
                var direction = OrderBySpec.SortDirection.valueOf(key.direction());
                return switch (key.derived()) {
                    case null -> new OrderBySpec.ColumnOrderEntry(key.column(), key.collation(), direction,
                        key.nullable());
                    case RootQuery.Derived.Path path -> new OrderBySpec.SortKeyEntry(
                        new OrderBySpec.SortKey.Path(path.hops().stream()
                            .map(RootOrderArgumentParityTest::hopOf).toList(), key.column()),
                        key.collation(), direction, ordinal[0]++);
                };
            })
            .toList();
        return new OrderBySpec.Fixed(entries,
            entries.stream().allMatch(e -> e.direction() == OrderBySpec.SortDirection.ASC));
    }

    /** A path key's hop as the walk's, an unfiltered join on the foreign key it rides. */
    private static no.sikt.graphitron.rewrite.model.JoinStep.Hop hopOf(RootQuery.Hop path) {
        assertThat(path).as("a hop this document's keys take rides a foreign key")
            .isInstanceOf(RootQuery.Hop.KeyHop.class);
        var hop = (RootQuery.Hop.KeyHop) path;
        return new no.sikt.graphitron.rewrite.model.JoinStep.Hop(
            new no.sikt.graphitron.rewrite.model.TableExpr.Catalog(hop.target()),
            new no.sikt.graphitron.rewrite.model.On.ColumnPairs(
                new no.sikt.graphitron.rewrite.model.On.Keying.ForeignKey(hop.key()),
                hop.pairs().stream()
                    .map(pair -> new no.sikt.graphitron.rewrite.model.JoinSlot.FkSlot(pair.from(), pair.to()))
                    .toList()),
            hop.origin(), null, hop.target().javaFieldName());
    }
}
