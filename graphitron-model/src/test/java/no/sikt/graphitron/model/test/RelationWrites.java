package no.sikt.graphitron.model.test;

import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Table;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The rows a writer writes into some relations, named or sharing a prefix, by statement and
 * relation, as {@code MERGE STORE_GRAPH_OUTPUT}: every row a statement inserted, updated or deleted,
 * as the database counts it. A stage table's rows are no relation's and are not counted, nor are rows
 * a cascade deletes or a foreign key nulls, which the database does not report, nor a batch's, which
 * reports no row count.
 */
public final class RelationWrites {

    private final Pattern write;
    private final Map<String, Long> rows = new TreeMap<>();

    /** Counting the writes into {@code relations}, and no other. */
    public RelationWrites(List<? extends Table<?>> relations) {
        this.write = writeInto(relations.stream()
            .map(t -> Pattern.quote(t.getName().toUpperCase(Locale.ROOT)))
            .collect(Collectors.joining("|")) + ")\"?(?![\\w])");
    }

    /** Counting the relations whose names begin with {@code prefix}, in upper case. */
    public RelationWrites(String prefix) {
        this.write = writeInto(Pattern.quote(prefix) + "\\w*)\"?");
    }

    /** A write statement's verb and its target, the target's name closing with {@code nameTail}. */
    private static Pattern writeInto(String nameTail) {
        return Pattern.compile("(?is)^\\s*(insert|merge|delete|update)(?:\\s+into|\\s+from)?\\s+"
            + "(?:\"?PUBLIC\"?\\.)?\"?(" + nameTail);
    }

    /** {@code dsl} with every statement it sends counted here. */
    public DSLContext counting(DSLContext dsl) {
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
        var matched = write.matcher(sql);
        if (matched.find() && written > 0) {
            rows.merge(matched.group(1).toUpperCase(Locale.ROOT) + " "
                + matched.group(2).toUpperCase(Locale.ROOT), (long) written, Long::sum);
        }
    }

    /** The rows written so far, by statement and relation, one nothing wrote absent; and starts counting anew. */
    public synchronized Map<String, Long> take() {
        var taken = Map.copyOf(rows);
        rows.clear();
        return taken;
    }
}
