package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import no.sikt.graphitron.model.tables.GraphitronTabletype;
import no.sikt.graphitron.model.tables.SqlColumn;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_IS_PRIMARY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NODE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NODE_METADATA;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectCount;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.upper;
import static org.jooq.impl.DSL.val;

/**
 * The capture-cadence writer of {@code graphitron_node_keycolumn}: which catalog columns carry a
 * node type's identity, in the order an id is built from them.
 *
 * <p>Three populations answer and they are tried in a fixed order: the columns an author pinned on
 * {@code @node(keyColumns:)}, the ones the bound table's generated class publishes, and the bound
 * table's own primary key. Only one answers for a given type. The order is the author's contract
 * first, because a pinned key is a published wire format that whatever the generator emits does not
 * move, and the catalog's own key last, because it is the default rather than a statement anyone
 * made.
 *
 * <p>A tier that applies and fails to resolve yields nothing rather than falling through, which is
 * the one rule here worth stating twice. An author who pinned columns and misspelled one has made
 * an error, and quietly encoding ids against the primary key instead would publish a wire format
 * they never asked for and would do it silently. The anti-join against
 * {@code graphitron_ast_node_keycolumn_entry} is where that author is told. The same all-or-nothing
 * applies within a tier: a key list with a hole would decode values into the wrong positions, so a
 * single unresolved position drops the whole tuple.
 *
 * <p>Both of the first two tiers carry authored spellings meeting a catalog name, so both fold to
 * resolve, against the column's SQL name and against its generated field name alike. The third
 * needs no fold, reading catalog rows on both sides.
 *
 * <p>Then, from the key columns just written, {@code graphitron_node_key_is_primary}: the nodes whose
 * key is exactly their table's primary key, from its own rule; and last the stage's defects, a pinned
 * key the table's class publishes otherwise under the same type id.
 *
 * <p>Runs as a stage of the graphitron gatherer after {@link Nodes}, whose rows every tier here
 * stands on. Stated here rather than inside the gatherer so the seeding harness makes the same call.
 */
public final class NodeKeyColumns {

    private NodeKeyColumns() {}

    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME,
        GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME, GRAPHITRON_NODE_KEYCOLUMN.POSITION,
        GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_ORIGIN,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME, GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME);

    /**
     * The key and the column a position names, which a node id's key column holds it to: a position
     * whose column changed is deleted, what hangs off it with it, and inserted again.
     */
    private static final List<Field<?>> IDENTITY = List.of(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME,
        GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME, GRAPHITRON_NODE_KEYCOLUMN.POSITION,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME, GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME);

    /**
     * Stages the graph's node key columns, each tier inserting into the stage in turn so the last
     * reads which types an earlier one answered for, then the nodes keyed by their table's primary
     * key; see the class javadoc.
     */
    public static void derive(DSLContext dsl, String graphName) {
        var k = GRAPHITRON_NODE_KEYCOLUMN;
        var key = k.getPrimaryKey().getFields();
        RuleText.fill(dsl, k, key, COLUMNS, List.of());
        pinned(dsl, graphName);
        published(dsl, graphName);
        primaryKey(dsl, graphName);
        RuleText.prune(dsl, k, IDENTITY, noCondition(), graphName);
        RuleText.merge(dsl, k, key, IDENTITY, COLUMNS, graphName);
        var p = GRAPHITRON_NODE_KEY_IS_PRIMARY;
        RuleText.stage(dsl, p, p.getPrimaryKey().getFields(), List.of(p.GRAPH_NAME, p.TYPE_NAME),
            noCondition(), "graphitron", "node-key-columns", "graphitron_node_key_is_primary_rule",
            graphName);
        EntryDefects.derive(dsl, graphName, EntryDefects.NODE_KEY_COLUMN_PARTS);
    }

    /**
     * The author's tier. Applies to any node whose {@code @node} named columns, and answers only
     * where every one of them resolves; the count comparison is what makes a partly resolving list
     * yield nothing at all.
     */
    private static void pinned(DSLContext dsl, String graphName) {
        var a = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
        var e = GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY;
        var b = GRAPHITRON_TABLETYPE;
        var c = SQL_COLUMN;
        dsl.insertInto(RuleText.staged(GRAPHITRON_NODE_KEYCOLUMN))
            .columns(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME, GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.POSITION, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.COLUMN_ORIGIN,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA, GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME)
            .select(dsl
                .select(a.GRAPH_NAME, a.COORDINATE, e.POSITION, c.COLUMN_NAME, val("SDL_PINNED"),
                    b.TABLE_SOURCE_NAME, b.TABLE_SCHEMA, b.TABLE_NAME)
                .from(a)
                .join(e).on(e.GRAPH_NAME.eq(a.GRAPH_NAME), e.SOURCE_NAME.eq(a.SOURCE_NAME),
                    e.APPLICATION_LINE.eq(a.SOURCE_LINE), e.APPLICATION_COLUMN.eq(a.SOURCE_COLUMN))
                .join(GRAPHITRON_NODE)
                .on(GRAPHITRON_NODE.GRAPH_NAME.eq(a.GRAPH_NAME),
                    GRAPHITRON_NODE.TYPE_NAME.eq(a.COORDINATE))
                .join(b).on(b.GRAPH_NAME.eq(a.GRAPH_NAME), b.TYPE_NAME.eq(a.COORDINATE))
                .join(c).on(c.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME),
                    c.TABLE_SCHEMA.eq(b.TABLE_SCHEMA), c.TABLE_NAME.eq(b.TABLE_NAME))
                .and(folds(c, e.COLUMN_REF))
                .where(a.GRAPH_NAME.eq(graphName))
                .and(a.DIRECTIVE_NAME.eq("node"))
                .and(everyPositionResolves(a.GRAPH_NAME, a.COORDINATE)))
            .execute();
    }

    /**
     * The generated class's tier, for a node whose {@code @node} pinned nothing. A metadata row is
     * metadata the catalog found usable, so its presence is the whole test.
     */
    private static void published(DSLContext dsl, String graphName) {
        var k = SQL_NODE_KEY_COLUMN;
        var m = SQL_NODE_METADATA;
        var b = GRAPHITRON_TABLETYPE;
        var c = SQL_COLUMN;
        var n = GRAPHITRON_NODE;
        dsl.insertInto(RuleText.staged(GRAPHITRON_NODE_KEYCOLUMN))
            .columns(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME, GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.POSITION, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.COLUMN_ORIGIN,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA, GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME)
            .select(dsl
                .select(n.GRAPH_NAME, n.TYPE_NAME, k.POSITION, c.COLUMN_NAME, val("JOOQ_METADATA"),
                    b.TABLE_SOURCE_NAME, b.TABLE_SCHEMA, b.TABLE_NAME)
                .from(n)
                .join(b).on(b.GRAPH_NAME.eq(n.GRAPH_NAME), b.TYPE_NAME.eq(n.TYPE_NAME))
                .join(m).on(m.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME),
                    m.TABLE_SCHEMA.eq(b.TABLE_SCHEMA), m.TABLE_NAME.eq(b.TABLE_NAME))
                .join(k).on(k.SOURCE_NAME.eq(m.SOURCE_NAME), k.TABLE_SCHEMA.eq(m.TABLE_SCHEMA),
                    k.TABLE_NAME.eq(m.TABLE_NAME))
                .join(c).on(c.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME),
                    c.TABLE_SCHEMA.eq(b.TABLE_SCHEMA), c.TABLE_NAME.eq(b.TABLE_NAME))
                .and(folds(c, k.COLUMN_NAME))
                .where(n.GRAPH_NAME.eq(graphName))
                .and(resolvesUniquely(b, k.COLUMN_NAME))
                .and(everyPublishedPositionResolves(b))
                .and(pinnedNothing(n.GRAPH_NAME, n.TYPE_NAME)))
            .execute();
    }

    /**
     * The catalog's own tier, for a node no earlier one staged a row for. Reads catalog rows on both
     * sides, so it needs no fold and cannot half-resolve; a table with no primary key simply has no
     * rows here, which is the state a node over a routine result or a view reaches.
     */
    private static void primaryKey(DSLContext dsl, String graphName) {
        var pk = SQL_PRIMARY_KEY;
        var cc = SQL_CONSTRAINT_COLUMN;
        var b = GRAPHITRON_TABLETYPE;
        var n = GRAPHITRON_NODE;
        dsl.insertInto(RuleText.staged(GRAPHITRON_NODE_KEYCOLUMN))
            .columns(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME, GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.POSITION, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.COLUMN_ORIGIN,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME,
                GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA, GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME)
            .select(dsl
                .select(n.GRAPH_NAME, n.TYPE_NAME, cc.POSITION, cc.COLUMN_NAME,
                    val("CATALOG_PRIMARY_KEY"),
                    b.TABLE_SOURCE_NAME, b.TABLE_SCHEMA, b.TABLE_NAME)
                .from(n)
                .join(b).on(b.GRAPH_NAME.eq(n.GRAPH_NAME), b.TYPE_NAME.eq(n.TYPE_NAME))
                .join(pk).on(pk.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME),
                    pk.TABLE_SCHEMA.eq(b.TABLE_SCHEMA), pk.TABLE_NAME.eq(b.TABLE_NAME))
                .join(cc).on(cc.SOURCE_NAME.eq(pk.SOURCE_NAME),
                    cc.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA), cc.TABLE_NAME.eq(pk.TABLE_NAME),
                    cc.CONSTRAINT_NAME.eq(pk.CONSTRAINT_NAME))
                .where(n.GRAPH_NAME.eq(graphName))
                .and(pinnedNothing(n.GRAPH_NAME, n.TYPE_NAME))
                .and(notExists(selectOne().from(RuleText.staged(GRAPHITRON_NODE_KEYCOLUMN).as("answered"))
                    .where(field(name("answered", "GRAPH_NAME"), String.class).eq(n.GRAPH_NAME),
                        field(name("answered", "TYPE_NAME"), String.class).eq(n.TYPE_NAME)))))
            .execute();
    }

    /**
     * An authored spelling meeting a catalog column, matched against the column's SQL name and its
     * generated field name alike. Both are what a consumer sees, so an author naming either has
     * named the column, which is the convention every crossing of this kind in the schema uses.
     */
    private static Condition folds(SqlColumn c, Field<String> written) {
        return c.COLUMN_NAME_UPPER.eq(upper(written)).or(c.JOOQ_NAME_UPPER.eq(upper(written)));
    }

    /**
     * True where exactly one column of the bound table answers to the spelling. Matching on two
     * names means two columns can answer to one, a table carrying both a {@code filmid} and a
     * {@code film_id} whose generated name folds the same way, and a spelling two columns answer to
     * has not resolved. Declining is both the honest reading and the safe one: the alternative is
     * two rows at one position, which the key forbids, so an unlucky catalog would fail capture
     * rather than produce an answer anyone could act on.
     */
    private static Condition resolvesUniquely(GraphitronTabletype b, Field<String> written) {
        var c = SQL_COLUMN.as("fold_probe");
        return field(selectCount().from(c)
            .where(c.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(b.TABLE_SCHEMA),
                c.TABLE_NAME.eq(b.TABLE_NAME))
            .and(folds(c, written))).eq(val(1));
    }

    /**
     * True where the type's first {@code @node} application pinned no key columns at all, which is
     * what lets a later tier apply.
     */
    private static Condition pinnedNothing(Field<String> graph, Field<String> type) {
        var a = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.as("unpinned_application");
        var e = GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY.as("unpinned_probe");
        return notExists(selectOne().from(a)
            .join(e).on(e.GRAPH_NAME.eq(a.GRAPH_NAME), e.SOURCE_NAME.eq(a.SOURCE_NAME),
                e.APPLICATION_LINE.eq(a.SOURCE_LINE), e.APPLICATION_COLUMN.eq(a.SOURCE_COLUMN))
            .where(a.GRAPH_NAME.eq(graph), a.COORDINATE.eq(type), a.DIRECTIVE_NAME.eq("node")));
    }

    /**
     * True where every position the bound table's class publishes resolves to exactly one of its
     * columns, which is what keeps this tier from shipping a key tuple with a hole.
     *
     * <p>The catalog records only metadata it could use, each entry already the table's column, so
     * this holds wherever a metadata row exists. It is kept as the tier's all-or-nothing statement
     * over the same fold the author's tier uses: a position that went missing would ship the rest
     * of the tuple, which decodes values into the wrong positions and says nothing about it.
     *
     * <p>Failing here declines the whole tier and lets the primary key answer, where the author's
     * tier writes nothing at all in the same situation. The asymmetry is the point: a pinned key is
     * a contract someone asked for, and a generated constant that cannot be resolved is the same
     * kind of problem as one that is malformed, which the catalog does not record at all.
     */
    private static Condition everyPublishedPositionResolves(GraphitronTabletype b) {
        var k = SQL_NODE_KEY_COLUMN.as("published_probe");
        var written = field(selectCount().from(k)
            .where(k.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME), k.TABLE_SCHEMA.eq(b.TABLE_SCHEMA),
                k.TABLE_NAME.eq(b.TABLE_NAME)));
        var resolved = field(selectCount().from(k)
            .where(k.SOURCE_NAME.eq(b.TABLE_SOURCE_NAME), k.TABLE_SCHEMA.eq(b.TABLE_SCHEMA),
                k.TABLE_NAME.eq(b.TABLE_NAME))
            .and(resolvesUniquely(b, k.COLUMN_NAME)));
        return written.eq(resolved);
    }

    /**
     * True where every position the author pinned resolves to exactly one column of the bound table.
     * Counting both sides rather than testing each row is what makes the tier all-or-nothing: one
     * entry that matches nothing, or matches two columns, leaves the counts unequal and the whole
     * tuple goes unwritten. Equality therefore says more than that the tier answered. It says each
     * position resolves single-valuedly, which is what keeps the insert one row per position and is
     * why the join it guards needs no uniqueness test of its own.
     */
    private static Condition everyPositionResolves(Field<String> graph, Field<String> type) {
        var a = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.as("pinned_application");
        var e = GRAPHITRON_AST_NODE_KEYCOLUMN_ENTRY.as("pinned_probe");
        var b = GRAPHITRON_TABLETYPE.as("binding_probe");
        var written = field(selectCount().from(a)
            .join(e).on(e.GRAPH_NAME.eq(a.GRAPH_NAME), e.SOURCE_NAME.eq(a.SOURCE_NAME),
                e.APPLICATION_LINE.eq(a.SOURCE_LINE), e.APPLICATION_COLUMN.eq(a.SOURCE_COLUMN))
            .where(a.GRAPH_NAME.eq(graph), a.COORDINATE.eq(type), a.DIRECTIVE_NAME.eq("node")));
        var resolved = field(selectCount()
            .from(a)
            .join(e).on(e.GRAPH_NAME.eq(a.GRAPH_NAME), e.SOURCE_NAME.eq(a.SOURCE_NAME),
                e.APPLICATION_LINE.eq(a.SOURCE_LINE), e.APPLICATION_COLUMN.eq(a.SOURCE_COLUMN))
            .join(b).on(b.GRAPH_NAME.eq(a.GRAPH_NAME), b.TYPE_NAME.eq(a.COORDINATE))
            .where(a.GRAPH_NAME.eq(graph), a.COORDINATE.eq(type), a.DIRECTIVE_NAME.eq("node"))
            .and(resolvesUniquely(b, e.COLUMN_REF)));
        return written.eq(resolved);
    }
}
