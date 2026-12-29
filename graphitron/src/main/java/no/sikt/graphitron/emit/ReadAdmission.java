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
 * <p>Every child taking keys off its parent's value to query by is a read this answer decides, whatever
 * the parent's value is: a row graphitron selected, records a producer handed over, a write's payload
 * field among them, or an object whose member hands them.
 *
 * <p>The verdicts are the {@code occurrence-read-admissions} stage's; this class maps its rows and
 * decides nothing. Each read excluded stays on the schema walk.
 */
public final class ReadAdmission {

    private ReadAdmission() {}

    /** Why a read is not loaded by the store. */
    public enum Exclusion {
        /**
         * It is read by lookup keys, or is a lookup taking no keys off its parent's value, whose keys the
         * keyed page does not read.
         */
        LOOKUP,
        /** Its rows are a routine's, deferred as a polymorphic return. */
        ROUTINE,
        /**
         * Under an object, rows of participants each on a table of its own, an interface or union no
         * discriminator tells apart, which no page reads off one table.
         */
        TABLE_PARTICIPANTS,
        /**
         * Under an object, one record of a nullable field off a row graphitron selected rather than a
         * list or a connection, other than a row of participants a discriminator tells apart, which the store loads with the inline single child: the
         * store answers a single child absent exactly when its read finds no row, the walk also where the
         * row it reaches holds nothing, and a split field answers as its inline form. A non-null field is
         * never answered absent, and a row of participants a discriminator tells apart is absent only
         * where its read finds none, so the two rules agree on both and they are loaded.
         */
        SINGLE_RECORD,
        /**
         * A {@code @pivot}'s row, one record per parent aggregated over the rows its path reaches, which no
         * page the store loads reads.
         */
        PIVOT,
        /**
         * No key the parent's value is read by: no source key column is stated, off the parent's columns
         * or through a member. A parent with no primary key is keyed on its path's first key, and one
         * whose path starts with a step carrying a condition is refused; what stays here is a producer no
         * source-key rule states, such as a path stepping through a routine under such a parent, a handed
         * record whose path finds no start, or a source over several tables.
         */
        KEY,
        /**
         * A path ending in a table-valued routine's rows, read as a type bound to no table, whose
         * projection the keyed page does not select. A path stepping on from the routine to a table is
         * loaded, the routine called per row it departs.
         */
        ROUTINE_STEP,
        /**
         * A connection routed by the tenant its parent's row names, where that column is not among the
         * columns the parent is batched by, so no key the page is handed names the tenant: a path of
         * several hops off a global table whose first hop carries the tenant.
         */
        TENANT_SLOT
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
