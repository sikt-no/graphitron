package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;

/**
 * Which producers of a database-per-tenant graph read on the key their parent row hands down, and
 * which run on a key of their own, by the object type and field a request's selection names them by:
 * {@code Film.inventories}. The carrier walks a fanned field's selection against the two to tell
 * whether a tenant's connection is read after that tenant's statement returns.
 *
 * <p>A reader is a producer the store states {@code INHERIT} for; a minter one it states
 * {@code ROUTED}, {@code UNSCOPED} or {@code SCATTER} for, whose rows carry a key of their own. The
 * store states a connection per occurrence, which for a nesting type's field is a path
 * ({@code Film.stock.inventories}); the selection names the field by its object type
 * ({@code FilmStock.inventories}), so the sets are kept per field, and a field one path reads on and
 * another mints for is in both. The walk asks readers first, so such a field holds the connection:
 * a coarse answer costs a connection held longer, never a read on a released one.
 *
 * @param readers the coordinates of the producers that run on the key handed down
 * @param minters the coordinates of the producers whose rows carry a key of their own
 */
public record FanOutLeases(Set<String> readers, Set<String> minters) {

    public FanOutLeases {
        readers = Set.copyOf(Objects.requireNonNull(readers, "readers"));
        minters = Set.copyOf(Objects.requireNonNull(minters, "minters"));
    }

    /** No producer of either kind: a graph whose carrier scatters nothing. */
    public static FanOutLeases none() {
        return new FanOutLeases(Set.of(), Set.of());
    }

    /** The graph's readers and minters, read in one statement. */
    public static FanOutLeases read(StoreHandle store) {
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var readers = new TreeSet<String>();
        var minters = new TreeSet<String>();
        store.dsl().selectDistinct(f.COORDINATE, c.OUTCOME)
            .from(c)
            .join(o).on(o.GRAPH_NAME.eq(c.GRAPH_NAME), o.COORDINATE.eq(c.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(c.GRAPH_NAME.eq(store.graphName()))
            .fetch()
            .forEach(rec -> {
                switch (ConnectionQuery.Outcome.valueOf(rec.value2())) {
                    case INHERIT -> readers.add(rec.value1());
                    case ROUTED, UNSCOPED, SCATTER -> minters.add(rec.value1());
                }
            });
        return new FanOutLeases(readers, minters);
    }
}
