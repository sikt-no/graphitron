package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.CategoryRecord;

import java.util.ArrayList;
import java.util.List;

/**
 * Execution-tier fixture: hands back category records holding their primary key and nothing else,
 * which is all a handed table record is sure to hold, so a path off them, back to category itself
 * included, is keyed on that key alone. Nothing is read from the database.
 */
public final class CategoryRecordService {

    private CategoryRecordService() {}

    /** The categories with the given IDs, in input order, each holding only {@code category_id}. */
    public static List<CategoryRecord> categoryKeysByIds(List<Integer> ids) {
        if (ids == null) return List.of();
        var keys = new ArrayList<CategoryRecord>(ids.size());
        for (Integer id : ids) {
            var key = new CategoryRecord();
            key.setCategoryId(id);
            keys.add(key);
        }
        return keys;
    }
}
