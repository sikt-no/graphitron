package no.sikt.graphitron.model.capture.jooq;

import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The rows a capture writes into the {@code sql_} relations, by statement and relation, as
 * {@code MERGE SQL_COLUMN}: every row a statement inserted, updated or deleted, as the database
 * counts it. A stage table's rows are not the
 * relation's and are not counted, nor are rows a cascade deletes, which the database does not report.
 * A batch reports no row count here; the capture writes its stage tables in batches and the relations
 * by statements of their own.
 */
final class CatalogWrites {

    /** A statement writing a {@code sql_} relation, and which. */
    private static final Pattern WRITE = Pattern.compile(
        "(?is)^\\s*(insert|merge|delete|update)(?:\\s+into|\\s+from)?\\s+(?:\"?PUBLIC\"?\\.)?\"?(SQL_\\w+)\"?");

    private final Map<String, Long> rows = new TreeMap<>();

    /** {@code dsl} with every statement it sends counted here. */
    DSLContext counting(DSLContext dsl) {
        return dsl.configuration().deriveAppending(new ExecuteListener() {
            @Override
            public void end(ExecuteContext ctx) {
                if (ctx.sql() != null) {
                    count(ctx.sql(), ctx.rows());
                }
            }
        }).dsl();
    }

    private synchronized void count(String sql, int written) {
        var matched = WRITE.matcher(sql);
        if (matched.find() && written > 0) {
            rows.merge(matched.group(1).toUpperCase(java.util.Locale.ROOT) + " "
                + matched.group(2).toUpperCase(java.util.Locale.ROOT), (long) written, Long::sum);
        }
    }

    /** The rows written so far, by statement and relation, one nothing wrote absent; and starts counting anew. */
    synchronized Map<String, Long> take() {
        var taken = Map.copyOf(rows);
        rows.clear();
        return taken;
    }
}
