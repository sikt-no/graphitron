package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INPUT;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * The order each list or page of one table is read in, as the store states it, for every read that
 * orders: a root's, a list read inline in its parent's statement, and a page loaded under a parent
 * alike, so all of them pick their order by one dispatch ({@link OrderDispatchEmitter}). Each order is a
 * choice, which names its method ({@link OrderMethodEmitter#methodName}), on the table its keys are
 * stated on, which names the unit holding the method ({@link OrderMethodEmitter#className}): the read's
 * own table, the one a discriminator's participants share where they do, since the store states no key
 * on a participant's table of its own.
 *
 * <p>A read over participants told apart by their tables, as the store recognises them, reads each
 * participant's rows on its own table and combines them, which {@link RootQuery.MultiTable} orders; it
 * has no dispatch here.
 */
public final class OrderDispatchQuery {

    private OrderDispatchQuery() {}

    /**
     * One order: the value of the sort enum picking it, {@code null} for the default, its choice, and the
     * table it is read on, resolved and by its catalog key.
     */
    public record Order(String value, String choice, TableRef table, ProjectionQuery.TableKey key) {
        public Order {
            Objects.requireNonNull(choice, "choice");
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(key, "key");
        }
    }

    /**
     * The {@code @orderBy} argument a client picks an order through: its name, the fields of its input
     * object naming the sort enum's value and the direction, and the order each value picks, in the
     * enum's order.
     */
    public record Choice(String argument, String sortField, String directionField, List<Order> orders) {
        public Choice {
            Objects.requireNonNull(argument, "argument");
            Objects.requireNonNull(sortField, "sortField");
            Objects.requireNonNull(directionField, "directionField");
            orders = List.copyOf(orders);
        }
    }

    /**
     * How a read picks its order: the default it is read in where the client picks none, in its stated
     * direction, and the argument a client picks one through, {@code null} where it offers none.
     */
    public record Dispatch(String coordinate, Order defaultOrder, boolean defaultDescending, Choice choice) {
        public Dispatch {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(defaultOrder, "defaultOrder");
        }

        /** Every order the dispatch may call, the default first. */
        public List<Order> orders() {
            var out = new ArrayList<Order>();
            out.add(defaultOrder);
            if (choice != null) {
                out.addAll(choice.orders());
            }
            return out;
        }
    }

    /**
     * Each read's dispatch by its occurrence. One statement, one row per occurrence, choice and table its
     * keys are stated on: the default and each value the sort enum offers, the default first and then in
     * the enum's order.
     */
    public static Map<String, Dispatch> read(StoreHandle store) {
        var og = GRAPHITRON_OCCURRENCE_ORDERING;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var k = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var ev = GRAPHITRON_ENUM_VALUE;
        var ao = GRAPHITRON_OCCURRENCE.as("order_argument");
        var ga = GRAPHITRON_ARGUMENT;
        var oi = GRAPHITRON_ORDER_INPUT;
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var defaults = new LinkedHashMap<String, Order>();
        var descending = new HashSet<String>();
        var arguments = new LinkedHashMap<String, List<String>>();
        var picks = new LinkedHashMap<String, Map<String, Order>>();
        var tableOf = new LinkedHashMap<List<String>, TableRef>();
        store.dsl()
            .select(og.COORDINATE, og.DEFAULT_DIRECTION, ch.CHOICE, field(ch.CHOICE.eq(og.DEFAULT_CHOICE)),
                ch.KIND, ev.VALUE_NAME, ao.NAME, oi.SORT_FIELD_NAME, oi.DIRECTION_FIELD_NAME,
                bt.TABLE_SOURCE_NAME, bt.TABLE_SCHEMA, bt.TABLE_NAME)
            .from(og)
            .join(ch).on(ch.GRAPH_NAME.eq(og.GRAPH_NAME), ch.COORDINATE.eq(og.COORDINATE))
            .join(bt).on(bt.GRAPH_NAME.eq(ch.GRAPH_NAME), bt.COORDINATE.eq(ch.COORDINATE))
            .leftJoin(ev).on(ev.GRAPH_NAME.eq(ch.GRAPH_NAME), ev.COORDINATE.eq(ch.CHOICE), ch.KIND.eq("ENUM_VALUE"))
            .leftJoin(ao).on(ao.GRAPH_NAME.eq(og.GRAPH_NAME), ao.COORDINATE.eq(og.ARGUMENT_COORDINATE))
            .leftJoin(ga).on(ga.GRAPH_NAME.eq(ao.GRAPH_NAME), ga.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .leftJoin(oi).on(oi.GRAPH_NAME.eq(ga.GRAPH_NAME), oi.TYPE_NAME.eq(ga.NAMED_TYPE))
            .where(og.GRAPH_NAME.eq(store.graphName()),
                ch.KIND.eq("ENUM_VALUE").or(ch.CHOICE.eq(og.DEFAULT_CHOICE)),
                // A read over participants told apart by their tables orders on each, as
                // RootQuery.MultiTable reads it, and has no dispatch.
                notExists(selectOne().from(pt).where(pt.GRAPH_NAME.eq(og.GRAPH_NAME), pt.COORDINATE.eq(og.COORDINATE),
                    pt.RECOGNIZED_BY.eq("TABLE"))),
                // The table the choice's keys are stated on.
                exists(selectOne().from(k).where(k.GRAPH_NAME.eq(ch.GRAPH_NAME), k.COORDINATE.eq(ch.COORDINATE),
                    k.CHOICE.eq(ch.CHOICE), k.BOUND.eq(bt.BOUND))))
            .orderBy(og.COORDINATE, ev.ORDINAL.nullsFirst(), ch.CHOICE, bt.BOUND)
            .forEach(row -> {
                String coordinate = row.value1();
                var table = RootQuery.tableRef(store, row.value10(), row.value11(), row.value12());
                var key = new ProjectionQuery.TableKey(row.value10(), row.value11(), row.value12());
                if (table == null) {
                    return;
                }
                if (tableOf.putIfAbsent(List.of(coordinate, row.value3()), table) != null) {
                    throw new IllegalStateException("Graphitron generator bug (order dispatch): the store states "
                        + coordinate + "'s choice " + row.value3() + " on two tables, where only a read over"
                        + " participants told apart by their tables orders on each, and that read has no dispatch");
                }
                if (Boolean.TRUE.equals(row.value4())) {
                    defaults.put(coordinate, new Order(null, row.value3(), table, key));
                    if ("DESC".equals(row.value2())) {
                        descending.add(coordinate);
                    }
                }
                if ("ENUM_VALUE".equals(row.value5()) && row.value7() != null && row.value8() != null
                        && row.value9() != null) {
                    arguments.putIfAbsent(coordinate, List.of(row.value7(), row.value8(), row.value9()));
                    picks.computeIfAbsent(coordinate, x -> new LinkedHashMap<>())
                        .putIfAbsent(row.value6(), new Order(row.value6(), row.value3(), table, key));
                }
            });
        var out = new LinkedHashMap<String, Dispatch>();
        defaults.forEach((coordinate, order) -> {
            var argument = arguments.get(coordinate);
            var choice = argument == null ? null
                : new Choice(argument.get(0), argument.get(1), argument.get(2),
                    List.copyOf(picks.get(coordinate).values()));
            out.put(coordinate, new Dispatch(coordinate, order, descending.contains(coordinate), choice));
        });
        return out;
    }
}
