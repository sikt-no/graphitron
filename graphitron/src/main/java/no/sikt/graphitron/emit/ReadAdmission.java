package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * Which reads of rows the store loads, as the store states them: one verdict per producer whose loading
 * it decides ({@code graphitron_occurrence_read}), every producer over participants a discriminator
 * tells apart, at a root or under an object, and every other child {@code SELECT}, with each
 * {@link Exclusion} that holds for it ({@code graphitron_occurrence_read_exclusion}). A read is loaded
 * where none holds. Which it selects, one type's projection or participants, is no part of the verdict
 * ({@link PageValues.Selection}). Every site deciding such a read asks this answer and nothing else:
 * the root read ({@link RootQuery}, through {@link DiscriminatedPageQuery#admits}), the keyed page of a
 * child connection ({@link ChildLoadQuery}), the launchers that step aside for both, the projection flip
 * and the participants the walk no longer reads ({@link DiscriminatedPageQuery#pageOnlyParticipants}).
 * The store's own refusal of a voucher-guarded connection it does not load ({@code
 * VOUCHER_GUARD_TARGET_UNSUPPORTED}) reads the same rows, so the two cannot disagree.
 *
 * <p>A child lifted off the records a root producer hands its object, a write's payload field among
 * them, is no read this answer decides: its lift ({@link LiftQuery#children}) is its verdict. Bound to
 * one table it is a lookup and has no verdict here; over participants it has one, never admitted.
 *
 * <p>The verdicts are the {@code occurrence-read-admissions} stage's; this class maps its rows and
 * decides nothing. Each read excluded stays on the schema walk.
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
        /**
         * Under an object, one record rather than a list or a connection, which the store loads with the
         * inline single child: the store answers a single child absent exactly when its read finds no
         * row, and a split field answers as its inline form.
         */
        SINGLE_RECORD,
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
         * A read marked {@code @tenantFanOut}, run once on each tenant's key the request may see.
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
     * told apart by a discriminator, its field, and every reason it is not loaded, none where it is.
     */
    public record Verdict(String coordinate, boolean root, boolean discriminated, String parentType, String fieldName,
                          Set<Exclusion> exclusions) {
        public Verdict {
            Objects.requireNonNull(coordinate, "coordinate");
            exclusions = exclusions.isEmpty() ? Set.of() : java.util.Collections.unmodifiableSet(EnumSet.copyOf(exclusions));
        }

        public boolean admitted() {
            return exclusions.isEmpty();
        }
    }

    /** The verdict of every read whose loading the store decides, by occurrence. */
    public static Map<String, Verdict> read(StoreHandle store) {
        var r = GRAPHITRON_OCCURRENCE_READ;
        var e = GRAPHITRON_OCCURRENCE_READ_EXCLUSION;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var discriminated = exists(selectOne().from(x).where(x.GRAPH_NAME.eq(p.GRAPH_NAME),
            x.COORDINATE.eq(p.COORDINATE), x.RECOGNIZED_BY.eq("DISCRIMINATOR")));
        var exclusions = multiset(select(e.EXCLUSION).from(e)
                .where(e.GRAPH_NAME.eq(r.GRAPH_NAME), e.COORDINATE.eq(r.COORDINATE)))
            .convertFrom(rows -> rows.map(row -> Exclusion.valueOf(row.value1())));
        var out = new LinkedHashMap<String, Verdict>();
        store.dsl()
            .select(r.COORDINATE, p.START, f.TYPE_NAME, f.FIELD_NAME, exclusions, field(discriminated))
            .from(r)
            .join(p).on(p.GRAPH_NAME.eq(r.GRAPH_NAME), p.COORDINATE.eq(r.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(r.GRAPH_NAME.eq(store.graphName()))
            .orderBy(r.COORDINATE)
            .forEach(row -> out.put(row.value1(), new Verdict(row.value1(), "ROOT".equals(row.value2()),
                Boolean.TRUE.equals(row.value6()), row.value3(), row.value4(), Set.copyOf(row.value5()))));
        return out;
    }
}
