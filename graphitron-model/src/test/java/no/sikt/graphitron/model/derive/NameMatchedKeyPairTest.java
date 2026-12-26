package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_MATCHED_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The two ends a routine write's carrier reaches the hop behind {@code sql_name_matched_key_column}
 * from, at a coordinate no author wrote a path at: where the routine field's own path lands, and the
 * table its payload data field's target binds. How the pairing itself keys a function's result to
 * a table is claimed in {@code scenarios/name-matched-key-pairing}.
 *
 * <p>The carrier is the reason the pairing is its own relation rather than an arm of the authored
 * hop view: a payload carrier's data field declares no {@code @reference}, so the authored view's
 * population never reaches it, and the two would otherwise each carry a copy of the rule. The
 * schema is {@code defects/routine-carrier-hop}, whose header names what each mutation field is
 * there for; every hop it holds is read once, whole, so a payload that should name no hop cannot
 * hide behind a filter.
 */
class NameMatchedKeyPairTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String DOCUMENT = "defects/routine-carrier-hop";

    private static List<String> carrierHops;

    private static List<String> authoredHops;

    @BeforeAll
    static void read() {
        carrierHops = FACTS.read(DOCUMENT, graph ->
            carrierHops(graph.handle().dsl(), graph.handle().graphName()));
        authoredHops = FACTS.read(DOCUMENT, graph ->
            authoredNameMatchedHops(graph.handle().dsl(), graph.handle().graphName()));
    }

    /**
     * The population the authored hop view cannot reach: the data field carries no {@code @reference},
     * so the hop runs from where the routine field's path lands to the table the data field's target
     * binds; and a payload two routines return is two hops, one per producing field, each departing
     * from its own routine's result, so neither is a candidate for the other's coordinate.
     */
    @Test
    void aRoutineCarrierNamesTheHopItsDataFieldWillTake() {
        assertThat(carrierHops).contains(
            "Mutation.noteFilm RentFilmPayload.rental create_secure_note->rental",
            "Mutation.rentFilm RentFilmPayload.rental rent_film->rental");
    }

    /**
     * The chained form is the other spelling and it is the authored view's row, not this one's. The
     * producing field carrying {@code @reference} returns the terminus table type rather than a
     * payload, so a row here would name a hop this seat does not take; a DML carrier's data field
     * re-reads through the write's own target, not out of a function.
     */
    @Test
    void onlyARoutinePayloadIsACarrier() {
        assertThat(carrierHops)
            .as("every carrier hop the graph holds: none for the chained form or the delete")
            .containsExactly(
                "Mutation.noteFilm RentFilmPayload.rental create_secure_note->rental",
                "Mutation.noteRental NotePayload.rental create_secure_note->rental",
                "Mutation.rentFilm RentFilmPayload.rental rent_film->rental");
        // The join path's step from the chained form's routine result to rental.
        assertThat(authoredHops).contains("rent_film->rental");
    }

    /**
     * The two ends are stated even where the pairing comes up short, which is where the carrier
     * parts company with the pairing's rule: create_secure_note's result keys none of rental, as the
     * pairing document claims. The departure is the one the producing field names, so the ends exist
     * at a coordinate; the pairing exists only where the whole key is there.
     *
     * <p>That split is what puts the refusal where it can be reported. The pairing says nothing,
     * because a catalog has nothing to say about two tables nobody asked to connect, and the hop
     * carries the coordinate a diagnostic needs in order to say which key column is missing from
     * a join this author asked for.
     */
    @Test
    void aDepartureThatCannotKeyTheArrivalIsStillTheHop() {
        assertThat(carrierHops)
            .contains("Mutation.noteRental NotePayload.rental create_secure_note->rental");
    }

    /**
     * Every carrier hop the fixture graph holds, one string per row: the producing field, the data
     * field, where the producing field's routine path lands and the table the data field's target
     * binds, the table its re-read keys on whether or not it finds a start there. Asserted whole so a
     * payload that should name no hop cannot hide behind a filter.
     */
    private static List<String> carrierHops(DSLContext dsl, String graph) {
        var j = GRAPHITRON_JOIN_PATH;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var pr = GRAPHITRON_PRODUCER;
        var co = GRAPHITRON_OCCURRENCE.as("data_occurrence");
        var cf = GRAPHITRON_FIELD.as("data_field");
        var ft = GRAPHITRON_FIELD_TARGET;
        var tt = GRAPHITRON_TABLETYPE;
        return dsl.selectDistinct(f.TYPE_NAME, f.FIELD_NAME, cf.TYPE_NAME, cf.FIELD_NAME, j.TARGET_TABLE,
                tt.TABLE_NAME)
            .from(j)
            .join(o).on(o.GRAPH_NAME.eq(j.GRAPH_NAME), o.COORDINATE.eq(j.COORDINATE),
                o.KIND.eq("FIELD"))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(pr).on(pr.GRAPH_NAME.eq(f.GRAPH_NAME), pr.TYPE_NAME.eq(f.TYPE_NAME),
                pr.FIELD_NAME.eq(f.FIELD_NAME), pr.KIND.eq("ROUTINE"))
            .join(co).on(co.GRAPH_NAME.eq(o.GRAPH_NAME), co.PARENT_COORDINATE.eq(o.COORDINATE))
            .join(cf).on(cf.GRAPH_NAME.eq(co.GRAPH_NAME), cf.COORDINATE.eq(co.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(cf.GRAPH_NAME), ft.TYPE_NAME.eq(cf.TYPE_NAME),
                ft.FIELD_NAME.eq(cf.FIELD_NAME))
            .join(tt).on(tt.GRAPH_NAME.eq(ft.GRAPH_NAME), tt.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
            .where(j.GRAPH_NAME.eq(graph))
            .orderBy(f.TYPE_NAME, f.FIELD_NAME)
            .fetch()
            .map(row -> row.value1() + "." + row.value2() + " " + row.value3() + "." + row.value4()
                + " " + lower(row.value5()) + "->" + lower(row.value6()));
    }

    /** The join path's name-matched steps, so a case can say which of the two relations answered. */
    private static List<String> authoredNameMatchedHops(DSLContext dsl, String graph) {
        var s = GRAPHITRON_JOIN_PATH_STEP;
        var mk = GRAPHITRON_JOIN_PATH_STEP_MATCHED_KEY;
        return dsl.select(s.FROM_TABLE, s.TO_TABLE)
            .from(s)
            .join(mk).on(mk.GRAPH_NAME.eq(s.GRAPH_NAME), mk.COORDINATE.eq(s.COORDINATE),
                mk.TARGET_TYPE.eq(s.TARGET_TYPE), mk.POSITION.eq(s.POSITION))
            .where(s.GRAPH_NAME.eq(graph))
            .orderBy(s.FROM_TABLE, s.TO_TABLE)
            .fetch()
            .map(row -> lower(row.get(s.FROM_TABLE)) + "->" + lower(row.get(s.TO_TABLE)));
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(java.util.Locale.ROOT);
    }
}
