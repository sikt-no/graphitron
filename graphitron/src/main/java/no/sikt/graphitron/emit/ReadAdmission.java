package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION_PART;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectCount;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * Which reads of rows the store loads: one verdict per producing occurrence whose participants are
 * recognised by a discriminator, at a root or under an object, and per other child {@code SELECT},
 * whatever it selects; a child lookup by keys over no discriminator is no read the keyed page takes. Which it selects, one type's
 * projection or participants, is no part of the verdict ({@link PageValues.Selection}). Every site
 * deciding such a read asks this answer and nothing else: the root read
 * ({@link RootQuery}, through {@link DiscriminatedPageQuery#admits}), the keyed page of a child
 * connection ({@link ChildLoadQuery}), the launchers that step aside for both, the projection flip
 * and the participants the walk no longer reads ({@link DiscriminatedPageQuery#pageOnlyParticipants}).
 *
 * <p>The verdict is the query's: one {@code CASE} over the stored facts names the {@link Exclusion}
 * that holds first, or none, and this class maps its rows. A read is admitted where it is a
 * {@code SELECT} with no lookup keys and no routine, and, under an object, where it is in a shape the
 * keyed page loads. That shape is a connection with no facets and no {@code @orderBy} argument, whose
 * condition method, where it has one and takes the batch's keys, takes them by its parent table's
 * primary key, run on any connection but one per tenant in turn (a routed one too, its loader named by
 * the response path and the tenant or vouched-for set routing it), keyed on the parent's columns
 * ({@code graphitron_occurrence_producer_lift}, read {@code COLUMNS} off its source, with a key
 * constraint), whose lift starts at its one hop, and read at the one occurrence of its field. Each
 * child read outside that shape is refused a load for one named {@link Exclusion} and stays on the
 * schema walk. A connection over discriminated participants a voucher routes is never left to the
 * walk, whose joined-table route would read it on the caller's own connection: the store refuses one
 * outside that shape at its {@code @requiresVoucher}
 * marker ({@code VOUCHER_GUARD_TARGET_UNSUPPORTED}, raised by the {@code occurrence-routes} stage), its
 * rule stating these exclusions over the same facts.
 */
public final class ReadAdmission {

    private ReadAdmission() {}

    /** Why a read is not loaded by the store. */
    public enum Exclusion {
        /** It is a lookup, whose keys the keyed page does not read, and the store refuses on a discriminated table. */
        LOOKUP,
        /** Its rows are a routine's, deferred as a polymorphic return. */
        ROUTINE,
        /**
         * Under an object, rows of participants each on a table of its own, an interface or union no
         * discriminator tells apart, which no page reads off one table.
         */
        TABLE_PARTICIPANTS,
        /** Under an object, a list or one record rather than a connection. */
        NOT_A_CONNECTION,
        /** A connection filling facets, which the keyed page does not count per parent yet. */
        FACETED,
        /** A connection the client orders through an {@code @orderBy} argument. */
        ORDER_BY,
        /**
         * A field whose condition method takes the keys of the batch ({@code $parentKeys}) where the
         * lift's key is not its parent table's primary key, the key the page holds the batch by. Any
         * other condition method, stated on the table the participants share (a child binds that table
         * alone), is called inside each parent's page: the field's own {@code @condition}, its
         * arguments' and input fields' and the comparisons they write, handed the batch's keys where it
         * takes them.
         */
        CONDITION,
        /**
         * A connection marked {@code @tenantFanOut}, run once on each tenant's key the request may see.
         * One routed by its parent's tenant or its parent entity's voucher is loaded, its loader named by
         * the response path and what routes it.
         */
        SCATTERED,
        /**
         * No key the parent's row is read by: no lift read off the parent's columns, as where the
         * parent's table has no primary key, or no key constraint.
         */
        KEY,
        /** A path stepping through a table-valued routine, whose rows the keyed page does not join to. */
        ROUTINE_STEP,
        /**
         * A connection routed by the tenant its parent's row names, where that column is not among the
         * columns the parent is batched by, so no key the page is handed names the tenant: a path of
         * several hops off a global table whose first hop carries the tenant.
         */
        TENANT_SLOT,
        /**
         * A field read at several occurrences, under a type with no table reached from several places.
         * Its fetcher is wired once per field, and which occurrence a fetch serves is its coordinate
         * down from the nearest table-bound type, which graphql-java hands the fetcher only as the
         * execution path; each occurrence's key, hop and page are their own, so the fetcher would have to
         * pick one by reading the path back into a coordinate before it could name a loader. It is
         * loaded only where it is read at one.
         */
        SHARED_FIELD
    }

    /**
     * One producer's verdict: its occurrence, whether it starts at a root, whether its participants are
     * told apart by a discriminator, its field, and {@code null} where it is admitted or the reason it
     * is not.
     */
    public record Verdict(String coordinate, boolean root, boolean discriminated, String parentType, String fieldName,
                          Exclusion exclusion) {
        public Verdict {
            Objects.requireNonNull(coordinate, "coordinate");
        }

        public boolean admitted() {
            return exclusion == null;
        }
    }

    /** The verdict of every producer over discriminated participants and of every child read of rows, by occurrence. */
    public static Map<String, Verdict> read(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var cn = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var cs = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var pk = SQL_PRIMARY_KEY;
        var oc = GRAPHITRON_OCCURRENCE_CONNECTION;
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var sr = GRAPHITRON_JOIN_PATH_STEP_ROUTINE;
        var lc = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
        var vp = GRAPHITRON_OCCURRENCE_CONNECTION_PART;
        var ts = GRAPHITRON_OCCURRENCE_TENANT_SLOT;
        var p2 = GRAPHITRON_OCCURRENCE_PRODUCER.as("admission_sibling");
        var o2 = GRAPHITRON_OCCURRENCE.as("admission_sibling_occurrence");
        var discriminated = selectOne().from(x).where(x.GRAPH_NAME.eq(p.GRAPH_NAME), x.COORDINATE.eq(p.COORDINATE),
            x.RECOGNIZED_BY.eq("DISCRIMINATOR"));
        Field<String> exclusion = when(p.KIND.eq("LOOKUP").or(exists(selectOne().from(lk)
                    .where(lk.GRAPH_NAME.eq(p.GRAPH_NAME), lk.COORDINATE.eq(p.COORDINATE)))),
                inline(Exclusion.LOOKUP.name()))
            .when(p.KIND.ne("SELECT"), inline(Exclusion.ROUTINE.name()))
            .when(p.START.eq("ROOT"), inline((String) null))
            .when(exists(selectOne().from(x).where(x.GRAPH_NAME.eq(p.GRAPH_NAME), x.COORDINATE.eq(p.COORDINATE)))
                .and(notExists(discriminated)), inline(Exclusion.TABLE_PARTICIPANTS.name()))
            .when(cn.COORDINATE.isNull(), inline(Exclusion.NOT_A_CONNECTION.name()))
            .when(cn.FACETED.isTrue(), inline(Exclusion.FACETED.name()))
            .when(exists(selectOne().from(ch).where(ch.GRAPH_NAME.eq(p.GRAPH_NAME), ch.COORDINATE.eq(p.COORDINATE),
                ch.KIND.eq("ENUM_VALUE"))), inline(Exclusion.ORDER_BY.name()))
            // A condition method taking the batch's keys by another key than the one the page holds them by.
            .when(exists(selectOne().from(cs)
                .where(cs.GRAPH_NAME.eq(p.GRAPH_NAME), cs.COORDINATE.eq(p.COORDINATE), cs.TAKES_PARENT_KEYS.isTrue(),
                    notExists(selectOne().from(pk)
                        .where(pk.SOURCE_NAME.eq(kr.KEY_SOURCE_NAME), pk.TABLE_SCHEMA.eq(kr.KEY_SCHEMA),
                            pk.TABLE_NAME.eq(kr.KEY_TABLE), pk.CONSTRAINT_NAME.eq(kr.KEY_CONSTRAINT))))),
                inline(Exclusion.CONDITION.name()))
            .when(exists(selectOne().from(oc).where(oc.GRAPH_NAME.eq(p.GRAPH_NAME), oc.COORDINATE.eq(p.COORDINATE),
                oc.OUTCOME.eq("SCATTER"))), inline(Exclusion.SCATTERED.name()))
            .when(exists(selectOne().from(sr).where(sr.GRAPH_NAME.eq(p.GRAPH_NAME), sr.COORDINATE.eq(p.COORDINATE))),
                inline(Exclusion.ROUTINE_STEP.name()))
            // Routed by the parent's row, and the key the parent is batched by holds no column naming its tenant.
            .when(exists(selectOne().from(oc).where(oc.GRAPH_NAME.eq(p.GRAPH_NAME), oc.COORDINATE.eq(p.COORDINATE),
                    oc.OUTCOME.eq("ROUTED")))
                .and(notExists(selectOne().from(vp).where(vp.GRAPH_NAME.eq(p.GRAPH_NAME),
                    vp.COORDINATE.eq(p.COORDINATE), vp.PART.eq("VOUCHED_FOR"))))
                .and(notExists(selectOne().from(ts).where(ts.GRAPH_NAME.eq(p.GRAPH_NAME),
                    ts.PRODUCER_COORDINATE.eq(p.COORDINATE), ts.KIND.eq("PARENT_ROW")))),
                inline(Exclusion.TENANT_SLOT.name()))
            // The key's columns as the lift stores them: none where it is read off no columns of the parent.
            .when(notExists(selectOne().from(lc).where(lc.GRAPH_NAME.eq(p.GRAPH_NAME), lc.COORDINATE.eq(p.COORDINATE))),
                inline(Exclusion.KEY.name()))
            .when(field(selectCount().from(p2)
                .join(o2).on(o2.GRAPH_NAME.eq(p2.GRAPH_NAME), o2.COORDINATE.eq(p2.COORDINATE))
                .where(p2.GRAPH_NAME.eq(p.GRAPH_NAME), p2.START.eq("CHILD"),
                    o2.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE))).gt(1), inline(Exclusion.SHARED_FIELD.name()))
            .else_(inline((String) null));
        var out = new LinkedHashMap<String, Verdict>();
        store.dsl()
            .select(p.COORDINATE, p.START, f.TYPE_NAME, f.FIELD_NAME, exclusion, field(exists(discriminated)))
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(cn).on(cn.GRAPH_NAME.eq(p.GRAPH_NAME), cn.COORDINATE.eq(p.COORDINATE))
            .leftJoin(kr).on(kr.GRAPH_NAME.eq(p.GRAPH_NAME), kr.COORDINATE.eq(p.COORDINATE))
            // Every read over discriminated participants, and every other child select.
            .where(p.GRAPH_NAME.eq(store.graphName()), exists(discriminated)
                .or(p.START.eq("CHILD").and(p.KIND.eq("SELECT"))))
            .orderBy(p.COORDINATE)
            .forEach(row -> out.put(row.value1(), new Verdict(row.value1(), "ROOT".equals(row.value2()),
                Boolean.TRUE.equals(row.value6()), row.value3(), row.value4(),
                row.value5() == null ? null : Exclusion.valueOf(row.value5()))));
        return out;
    }
}
