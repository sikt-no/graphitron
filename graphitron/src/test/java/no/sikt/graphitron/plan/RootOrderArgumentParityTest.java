package no.sikt.graphitron.plan;

import no.sikt.graphitron.emit.OrderMethodQuery;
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
 * columns that spec sorts by. The store's choice and keys state what the walk's spec does on what the
 * helper reads, so a cursor handed out before the store emitted the root reads its next page after.
 * Each side is projected straight into the strings the order and the cursor read, the store's order
 * dispatch ({@link no.sikt.graphitron.emit.OrderDispatchQuery}) and the keys of each order's method
 * ({@link OrderMethodQuery.Key}, {@link OrderMethodQuery.Hop}) with no walk model between. The schema is the
 * {@code scenarios/root-order-spec} fact document, walked and read once for the class. The test
 * retires with the walk's root {@link OrderBySpec}.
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
    private static Map<String, OrderMethodQuery.Order> methods;

    @BeforeAll
    static void readBoth() {
        walk = TestSchemaHelper.buildSchema(Scenario.load(DOCUMENT).composed());
        store = FACTS.read(DOCUMENT, graph -> {
            var roots = RootQuery.read(graph.handle());
            var byField = new HashMap<String, RootQuery.Result>();
            Stream.concat(PICKED.stream(), KEYED.stream()).forEach(name -> byField.put(name, roots.get("Query." + name)));
            return byField;
        });
        methods = FACTS.read(DOCUMENT, graph -> {
            var byChoice = new HashMap<String, OrderMethodQuery.Order>();
            OrderMethodQuery.read(graph.handle()).forEach(order -> byChoice.put(order.choice(), order));
            return byChoice;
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
        var emitted = emitted(fieldName);
        assertThat(emitted.dispatch().choice()).as("the store's choice on Query." + fieldName).isNotNull();
        assertThat(storeShape(emitted)).isEqualTo(helperShape(walkSpec(fieldName)));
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
        assertThat(storeShape(emitted(fieldName))).isEqualTo(helperShape(walkSpec(fieldName)));
    }

    /** What the order and the cursor read of the store's order: its choice where it offers one, else its keys. */
    private static List<String> storeShape(RootQuery.Emitted root) {
        var out = new ArrayList<String>();
        var dispatch = root.dispatch();
        var choice = dispatch.choice();
        if (choice == null) {
            out.add("fixed " + keysShape(dispatch.defaultOrder()));
            return out;
        }
        out.add(choice.argument() + " " + choice.sortField() + " " + choice.directionField());
        choice.orders().forEach(order -> out.add("named " + order.value() + " " + keysShape(order)));
        out.add("base " + keysShape(dispatch.defaultOrder()));
        return out;
    }

    /** An order's keys as its method sorts by them: its written keys, then the row key completing it. */
    private static String keysShape(no.sikt.graphitron.emit.OrderDispatchQuery.Order order) {
        var method = methods.get(order.choice());
        assertThat(method).as("the order method of " + order.choice()).isNotNull();
        var keys = new ArrayList<String>();
        var directions = new ArrayList<String>();
        method.keys().forEach(key -> {
            keys.add(keyShape(key) + " " + key.direction() + " " + key.collation() + " " + key.nullable());
            directions.add(key.direction());
        });
        method.completion().forEach(column -> {
            keys.add(column.sqlName() + " " + method.completionDirection() + " null false");
            directions.add(method.completionDirection());
        });
        return String.join(", ", keys).transform(joined -> "[" + joined + "]")
            + " uniformAsc " + directions.stream().allMatch("ASC"::equals);
    }

    private static String keyShape(OrderMethodQuery.Key key) {
        return key.path().isEmpty() ? key.column().sqlName()
            : "path " + key.path().stream().map(RootOrderArgumentParityTest::hopShape).toList()
                + " lands " + key.column().sqlName();
    }

    /** A path key's hop, as the order reads one: the table it reaches and its column pairs. */
    private static String hopShape(OrderMethodQuery.Hop hop) {
        return hop.target().tableName() + " "
            + hop.pairs().stream().map(pair -> pair.from().sqlName()).toList()
            + "->" + hop.pairs().stream().map(pair -> pair.to().sqlName()).toList();
    }

    /** What the helper and the cursor read of the walk's spec. */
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
        out.add(argument.name() + " " + argument.sortFieldName() + " " + argument.directionFieldName());
        argument.namedOrders().forEach(named -> out.add("named " + named.name() + " " + fixedShape(named.order())));
        out.add("base " + switch (argument.base()) {
            case OrderBySpec.Fixed fixed -> fixedShape(fixed);
            case OrderBySpec.None none -> "none";
            default -> argument.base().toString();
        });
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
                    .map(hop -> hop.targetTable().tableName() + " "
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
}
