package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import org.jooq.DSLContext;
import org.jooq.Record2;
import org.jooq.impl.DSL;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Fixture: a child {@code @service} under a parent whose primary key has two columns, film_shelf's
 * (shelf_no, tenant_film), so the keys it is handed are {@code Record2}s in key order.
 */
public final class ShelfService {

    private ShelfService() {}

    /** Each shelf's label upper-cased, fetched by its key. */
    public static Map<Record2<Integer, Integer>, String> labelUppercase(Set<Record2<Integer, Integer>> shelves,
                                                                        DSLContext dsl) {
        var shelf = Tables.FILM_SHELF;
        Map<Record2<Integer, Integer>, String> labels = new LinkedHashMap<>();
        var keys = shelves.stream().map(k -> DSL.row(k.value1(), k.value2())).toList();
        for (var row : dsl.select(shelf.SHELF_NO, shelf.TENANT_FILM, shelf.LABEL).from(shelf)
                .where(DSL.row(shelf.SHELF_NO, shelf.TENANT_FILM).in(keys))
                .fetch()) {
            labels.put(row.into(shelf.SHELF_NO, shelf.TENANT_FILM), row.value3().toUpperCase());
        }
        Map<Record2<Integer, Integer>, String> result = new LinkedHashMap<>();
        for (var key : shelves) {
            result.put(key, labels.get(key));
        }
        return result;
    }
}
