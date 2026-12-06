package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Param;
import org.jooq.Row;
import org.jooq.Table;
import org.jooq.UniqueKey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ACCEPT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ACCEPT_KEY_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ACCEPT_VOUCHED_FOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_UNPARSED_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_BINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CODE_REFERENCE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_COMPOSE_DIRECTIVE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CONNECTION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_DISCRIMINATE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_DISCRIMINATOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ENUM_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_SEGMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_KEY_SELECTION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FEDERATION_LINK_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FIELD_CONDITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FIELD_PATH_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_GENERATED_SCALAR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_INDEX_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_INPUT_VALUE_CONDITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_INPUT_VALUE_DEPRECATED_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_VOUCHED_FOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_LINK_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_LINK_IMPORT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_MUTATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_LEGACYKEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ORDER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ORDER_FIELD_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_OUTBOX_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_PATH_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_CONDITION_STEP_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_FOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_KEY_STEP_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_REFERENCE_TABLE_STEP_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ROUTINE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_SCALAR_TYPE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_SERVICE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_TABLE_ENTRY;

/**
 * The rows one reading states for the decode, gathered across every document it opened and then
 * made the store's in one pass: each relation's rows staged, the rows of the opened documents the
 * reading no longer states deleted, leaf to root, and the rest merged, root to leaf, a row written
 * only where it changed. A document whose decode did not change is therefore one the store is not
 * written for, however the reading came to open it.
 *
 * <p>One stage per reading rather than per document, as the catalog stages every source it opened
 * at once: a relation is filled, pruned and merged once whatever the number of documents, and a
 * document the reading did not open is outside the slice and keeps its rows.
 */
final class GraphitronEntryStage {

    /**
     * Every relation the site writers stage, parents first by the foreign keys between them, which is
     * the order the merge takes and the prune takes reversed. Listed rather than found by prefix: a
     * relation staged and not listed is refused by {@link #add}, where it would otherwise never
     * reach the store.
     */
    static final List<Table<?>> RELATIONS = parentsFirst(List.of(
        GRAPHITRON_AST_TABLE_ENTRY, GRAPHITRON_AST_SCALAR_TYPE_ENTRY, GRAPHITRON_AST_GENERATED_SCALAR_ENTRY,
        GRAPHITRON_AST_ENUM_ENTRY, GRAPHITRON_AST_ERROR_ENTRY, GRAPHITRON_AST_ERROR_HANDLER_ENTRY,
        GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY, GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY,
        GRAPHITRON_AST_NODE_ENTRY, GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY, GRAPHITRON_AST_NODE_LEGACYKEYCOLUMN_ENTRY,
        GRAPHITRON_AST_DISCRIMINATE_ENTRY, GRAPHITRON_AST_DISCRIMINATOR_ENTRY,
        GRAPHITRON_AST_FEDERATION_KEY_ENTRY, GRAPHITRON_AST_FEDERATION_KEY_SELECTION_ENTRY,
        GRAPHITRON_AST_FEDERATION_KEY_SEGMENT_ENTRY,
        GRAPHITRON_AST_ISSUE_ENTRY, GRAPHITRON_AST_ISSUE_VOUCHED_FOR_ENTRY, GRAPHITRON_AST_ACCEPT_ENTRY,
        GRAPHITRON_AST_ACCEPT_VOUCHED_FOR_ENTRY, GRAPHITRON_AST_ACCEPT_KEY_ENTRY,
        GRAPHITRON_AST_FIELD_CONDITION_ENTRY, GRAPHITRON_AST_CONNECTION_ENTRY, GRAPHITRON_AST_MUTATION_ENTRY,
        GRAPHITRON_AST_SERVICE_ENTRY, GRAPHITRON_AST_ROUTINE_ENTRY, GRAPHITRON_AST_OUTBOX_ENTRY,
        GRAPHITRON_AST_INPUT_VALUE_CONDITION_ENTRY, GRAPHITRON_AST_INPUT_VALUE_DEPRECATED_ENTRY,
        GRAPHITRON_AST_INDEX_ENTRY, GRAPHITRON_AST_ORDER_ENTRY, GRAPHITRON_AST_ORDER_FIELD_ENTRY,
        GRAPHITRON_AST_LINK_ENTRY, GRAPHITRON_AST_FEDERATION_LINK_ENTRY, GRAPHITRON_AST_LINK_IMPORT_ENTRY,
        GRAPHITRON_AST_COMPOSE_DIRECTIVE_ENTRY,
        GRAPHITRON_AST_CODE_REFERENCE_ENTRY,
        GRAPHITRON_AST_BINDING_ENTRY, GRAPHITRON_AST_NODE_ID_ENTRY, GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY,
        GRAPHITRON_AST_FOREIGN_NODE_ID_KEYCOLUMN_ENTRY,
        GRAPHITRON_AST_REFERENCE_ENTRY, GRAPHITRON_AST_REFERENCE_ELEMENT_ENTRY,
        GRAPHITRON_AST_REFERENCE_TABLE_STEP_ENTRY, GRAPHITRON_AST_REFERENCE_KEY_STEP_ENTRY,
        GRAPHITRON_AST_REFERENCE_CONDITION_STEP_ENTRY, GRAPHITRON_AST_REFERENCE_FOR_ENTRY,
        GRAPHITRON_AST_FIELD_PATH_ENTRY, GRAPHITRON_AST_PATH_ENTRY,
        GRAPHITRON_AST_ARGMAPPING_PAIR_ENTRY, GRAPHITRON_AST_ARGMAPPING_UNPARSED_ENTRY));

    /** One relation's staged rows, by key, in the order its columns were given. */
    private record Staged(List<Field<?>> columns, Map<List<Object>, Object[]> byKey) {}

    private final Map<Table<?>, Staged> staged = new HashMap<>();

    /**
     * Stages {@code rows} for {@code target}, each holding {@code columns}' values in their order,
     * every column read off the element as a bind value. A key stated twice keeps the row stated
     * last, which is what the upsert these relations were written by did.
     *
     * @throws IllegalArgumentException where {@code target} is not one of {@link #RELATIONS}, where
     *         {@code columns} differ from those an earlier call staged it with, or where a column's
     *         value is not a bind value
     */
    <R extends Row> void add(Table<?> target, List<? extends Field<?>> columns, List<R> rows) {
        if (!RELATIONS.contains(target)) {
            throw new IllegalArgumentException(target.getName() + " is not a relation this stage writes; list it"
                + " in RELATIONS, or its rows never reach the store");
        }
        var at = staged.computeIfAbsent(target, t -> new Staged(List.copyOf(columns), new LinkedHashMap<>()));
        if (!at.columns().equals(columns)) {
            throw new IllegalArgumentException(target.getName() + " is staged as " + at.columns()
                + " and again as " + columns);
        }
        int[] key = target.getPrimaryKey().getFields().stream().mapToInt(columns::indexOf).toArray();
        for (R row : rows) {
            var fields = row.$fields();
            var values = new Object[columns.size()];
            for (int j = 0; j < values.length; j++) {
                if (!(fields.get(j) instanceof Param<?> bound)) {
                    throw new IllegalArgumentException("column " + columns.get(j).getName() + " of "
                        + target.getName() + " is " + fields.get(j) + ", which has no value to stage");
                }
                values[j] = bound.getValue();
            }
            var identifying = new ArrayList<>(key.length);
            for (int k : key) {
                identifying.add(values[k]);
            }
            at.byKey().put(identifying, values);
        }
    }

    /**
     * Makes {@code graph}'s rows of {@code sources}, the documents this reading opened, what was
     * staged: every relation filled, then pruned leaf to root, then merged root to leaf. A relation
     * nothing was staged for has every row of the slice deleted, there being nothing left to keep.
     *
     * <p>Every key between these relations deletes downstream, so a row whose identity changed takes
     * what hangs off it with it, and the merge writes it and them again.
     */
    void write(DSLContext dsl, String graph, Set<String> sources) {
        if (sources.isEmpty()) {
            return;
        }
        for (Table<?> relation : RELATIONS) {
            var at = staged.get(relation);
            if (at != null) {
                RuleText.fill(dsl, relation, relation.getPrimaryKey().getFields(), at.columns(),
                    new ArrayList<>(at.byKey().values()));
            }
        }
        for (Table<?> relation : RELATIONS.reversed()) {
            var opened = relation.field(GRAPHITRON_AST_TABLE_ENTRY.SOURCE_NAME).in(sources);
            var at = staged.get(relation);
            if (at == null) {
                dsl.deleteFrom(relation)
                    .where(relation.field(GRAPHITRON_AST_TABLE_ENTRY.GRAPH_NAME).eq(graph).and(opened))
                    .execute();
            } else {
                RuleText.prune(dsl, relation, identity(relation, at.columns()), opened, graph);
            }
        }
        for (Table<?> relation : RELATIONS) {
            var at = staged.get(relation);
            if (at != null) {
                var key = relation.getPrimaryKey().getFields();
                RuleText.merge(dsl, relation, key, identity(relation, at.columns()), at.columns(), graph);
            }
        }
    }

    /**
     * What a row of {@code relation} cannot change in place: its key, or every column it stages
     * where a unique key reaches outside the primary key. Such a relation, an element listed by its
     * application and index, holds a row whose index another element now occupies; matching on every
     * column deletes it before the merge, where an update on the key alone would meet the unique key
     * held by the row the merge has yet to reach.
     */
    private static List<? extends Field<?>> identity(Table<?> relation, List<Field<?>> columns) {
        var key = relation.getPrimaryKey().getFields();
        for (UniqueKey<?> unique : relation.getKeys()) {
            if (!key.containsAll(unique.getFields())) {
                return columns;
            }
        }
        return key;
    }

    /**
     * {@code tables} ordered so each comes after every other one of them it holds a foreign key to:
     * the order a merge inserts in and a prune, reversed, deletes in. Read off the catalog's foreign
     * keys rather than stated, so a key the DDL gains reorders the list without anyone listing it.
     */
    static List<Table<?>> parentsFirst(Collection<Table<?>> tables) {
        var present = Set.copyOf(tables);
        var sorted = new ArrayList<Table<?>>(tables.size());
        var placed = new HashSet<Table<?>>();
        for (Table<?> table : tables) {
            visit(table, present, placed, new HashSet<>(), sorted);
        }
        return List.copyOf(sorted);
    }

    private static void visit(Table<?> table, Set<Table<?>> present, Set<Table<?>> placed,
                              Set<Table<?>> visiting, List<Table<?>> sorted) {
        if (placed.contains(table) || !visiting.add(table)) {
            return;
        }
        for (var reference : table.getReferences()) {
            Table<?> parent = reference.getKey().getTable();
            if (!parent.equals(table) && present.contains(parent)) {
                visit(parent, present, placed, visiting, sorted);
            }
        }
        visiting.remove(table);
        placed.add(table);
        sorted.add(table);
    }
}
