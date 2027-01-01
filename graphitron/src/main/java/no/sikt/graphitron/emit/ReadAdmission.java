package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.selectOne;

/**
 * Which reads of rows the store loads, as the store states them ({@code graphitron_occurrence_read}):
 * every producer over participants a discriminator tells apart, a select or a lookup at a root or under
 * an object, and every other child {@code SELECT}. Each is loaded; one the store could not load is
 * refused before generation, so no accepted graph holds one back. Which it selects, one type's
 * projection or participants, is no part of the answer ({@link PageValues.Selection}). Every site
 * deciding such a read asks this answer and nothing else: the root read ({@link RootQuery}, through
 * {@link DiscriminatedPageQuery#admits}), the keyed page of a child connection ({@link ChildLoadQuery}),
 * the launchers that step aside for both, and the participants the walk no longer reads
 * ({@link DiscriminatedPageQuery#pageOnlyParticipants}).
 *
 * <p>Every child taking keys off its parent's value to query by is a read stated here, whatever the
 * parent's value is: a row graphitron selected, records a producer handed over, a write's payload
 * field among them, or an object whose member hands them. A child looked up by {@code @lookupKey}
 * arguments is one, loaded with its keys read beside its parents' ({@link ChildLoadQuery.Shape#KEYED_LIST}).
 *
 * <p>The reads are the {@code occurrence-read-admissions} stage's; this class maps its rows and decides
 * nothing.
 */
public final class ReadAdmission {

    private ReadAdmission() {}

    /**
     * One read: its occurrence, whether it starts at a root, whether its participants are told apart by
     * a discriminator, and its field.
     */
    public record Verdict(String coordinate, boolean root, boolean discriminated, String parentType, String fieldName) {
        public Verdict {
            Objects.requireNonNull(coordinate, "coordinate");
        }
    }

    /** Every read the store loads, by occurrence. */
    public static Map<String, Verdict> read(StoreHandle store) {
        var r = GRAPHITRON_OCCURRENCE_READ;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var discriminated = exists(selectOne().from(x).where(x.GRAPH_NAME.eq(p.GRAPH_NAME),
            x.COORDINATE.eq(p.COORDINATE), x.RECOGNIZED_BY.eq("DISCRIMINATOR")));
        var out = new LinkedHashMap<String, Verdict>();
        store.dsl()
            .select(r.COORDINATE, p.START, f.TYPE_NAME, f.FIELD_NAME, field(discriminated))
            .from(r)
            .join(p).on(p.GRAPH_NAME.eq(r.GRAPH_NAME), p.COORDINATE.eq(r.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(r.GRAPH_NAME.eq(store.graphName()))
            .orderBy(r.COORDINATE)
            .forEach(row -> out.put(row.value1(), new Verdict(row.value1(), "ROOT".equals(row.value2()),
                Boolean.TRUE.equals(row.value5()), row.value3(), row.value4())));
        return out;
    }
}
