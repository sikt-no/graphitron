package no.sikt.graphitron.rewrite.walker;

import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Which catalog key a set of columns covers: the table's row-identifying candidate keys, primary
 * key first, matched against a column set. {@code OrderByResolver} reads it to tell whether a join
 * hop is to-one.
 */
public final class MatchedKeys {

    private MatchedKeys() {}

    /**
     * Enumerate the table's row-identifying candidate keys (PK first, then unique keys in jOOQ
     * declaration order, deduplicated on column set).
     *
     * <p>The table resolves by the ref's class identity ({@link JooqCatalog#findTable(TableRef)}),
     * not its bare name, so a table whose name another schema shares reads its own keys. A ref no
     * generated table answers to is not a keyless table and is not reported as one: every ref
     * classification holds was built from the catalog, so a miss is a generator bug and throws.
     */
    public static List<JooqCatalog.KeyEntry> candidates(JooqCatalog catalog, TableRef table) {
        var entry = catalog.findTable(table).orElseThrow(() -> new IllegalStateException(
            "no generated jOOQ table has class '" + table.tableClassName() + "' (table '"
                + table.tableName() + "'); a TableRef is built from the catalog"));
        return catalog.candidateKeys(entry.table());
    }

    /**
     * Find the first candidate key (PK preferred) whose column set is a subset of
     * {@code coveredSqlNames}; {@link Optional#empty()} when no key is covered. The PK-first ordering
     * of {@link #candidates} makes the PK the tiebreaker when both a PK and a UK are covered.
     */
    public static Optional<JooqCatalog.KeyEntry> firstCovered(JooqCatalog catalog, TableRef table, Set<String> coveredSqlNames) {
        for (var key : candidates(catalog, table)) {
            if (key.columns().stream().allMatch(c -> coveredSqlNames.contains(c.sqlName()))) {
                return Optional.of(key);
            }
        }
        return Optional.empty();
    }
}
