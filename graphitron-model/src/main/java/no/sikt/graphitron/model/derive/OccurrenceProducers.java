package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_CANDIDATE_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_WRITTEN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_producer} and its subtypes, the start, the call and the result,
 * the result's connection subtype and its facets with it: which
 * occurrences execute something and produce a result, from the stage's rule file for each, marking
 * what this reading states; and {@code graphitron_occurrence_call} for each producer's call, the supertype
 * the call is a subtype of too.
 *
 * <p>The {@code occurrence-producers} stage, ahead of {@link OccurrenceDepths}, whose sources read
 * the producers, what they produce and the service calls' fills. The rules read the field-keyed
 * producer relations through each occurrence's declared field and nothing the depths write, so the
 * whole graph is written at once. Of the call relations this stage owns the service calls' rows; the
 * condition calls' are {@link OccurrenceBindings}'.
 */
public final class OccurrenceProducers {

    private OccurrenceProducers() {}

    /**
     * The stage: the producers and their service, write and root routine calls, the calls' fills,
     * what they produce, the sweep, the classes those calls build their input objects into and where
     * each member's value lands, then the defects its facts break.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        write(dsl, graph, touchedAt);
        OccurrenceCallParameters.writeServices(dsl, graph, touchedAt);
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "SERVICE");
        OccurrenceCallParameters.writeWrites(dsl, graph, touchedAt);
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "WRITE");
        OccurrenceCallParameters.writeRoutines(dsl, graph, touchedAt);
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "ROUTINE");
        writeResults(dsl, graph, touchedAt);
        sweep(dsl, graph, touchedAt);
        // The classes the service, write and routine calls build their input objects into, ahead of
        // the depth loop, which reads a record's table off them for its fields.
        OccurrenceBuilds.write(dsl, graph, touchedAt, OccurrenceBuilds.SERVICE);
        OccurrenceBuilds.sweep(dsl, graph, touchedAt, OccurrenceBuilds.SERVICE);
        OccurrenceValueSlots.write(dsl, graph, touchedAt, OccurrenceValueSlots.MEMBER, OccurrenceBuilds.SERVICE);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.PRODUCERS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.SERVICE_SHAPES);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.SERVICE_SOURCES);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.SERVICE_RETURNS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.FACETS);
    }

    /**
     * States the producers, then their starts, their calls' candidates, what fills each candidate's
     * parameters, and the calls and methods they pin; {@link #writeResults} states what they produce
     * once the calls are filled.
     */
    private static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A producer whose kind changed keeps its key, and a subtype row naming the old kind would hold
        // the update back: a subtype row whose producer the rule no longer states with that kind goes
        // first, and every other is left as it is.
        for (Table<?> t : List.of(GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE, GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE,
                GRAPHITRON_OCCURRENCE_PRODUCER_NODE, GRAPHITRON_OCCURRENCE_PRODUCER_WRITE)) {
            RuleText.sweep(dsl, t, List.of(t.field("COORDINATE"), t.field("KIND")), org.jooq.impl.DSL.noCondition(),
                "graphitron", "occurrence-producers", "graphitron_occurrence_producer_rule", graph, touchedAt);
        }
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        write(dsl, p, List.of(p.GRAPH_NAME, p.COORDINATE),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.KIND, p.START, p.TOUCHED_AT),
            "graphitron_occurrence_producer_rule", graph, touchedAt);
        // The calls' candidates, stored before the pin and the fills read them; a candidate this
        // reading no longer states goes now, or the pin would weigh it.
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        write(dsl, k, List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME,
                k.METHOD_NAME, k.METHOD_DESCRIPTOR),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.CALL_KIND, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME,
                k.METHOD_NAME, k.METHOD_DESCRIPTOR, k.APPLICATION_COORDINATE, k.APPLICATION_DIRECTIVE,
                k.APPLICATION_ORDINAL, k.TOUCHED_AT),
            "graphitron_occurrence_call_candidate_rule", graph, touchedAt);
        sweepCandidates(dsl, graph, touchedAt, "SERVICE");
        // What fills each candidate's parameters, stored before the pin weighs it: the fills an author
        // wrote, the arguments a parameter could take by type, then each position's fill, which reads
        // the two. Each is swept as soon as it is stated, or the next would read a stale row.
        var w = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_WRITTEN;
        write(dsl, w, List.of(w.GRAPH_NAME, w.COORDINATE, w.CALL, w.METHOD_SOURCE_NAME, w.METHOD_CLASS_NAME,
                w.METHOD_NAME, w.METHOD_DESCRIPTOR, w.POSITION, w.FILL, w.FILL_VALUE),
            List.of(w.GRAPH_NAME, w.COORDINATE, w.CALL, w.METHOD_SOURCE_NAME, w.METHOD_CLASS_NAME, w.METHOD_NAME,
                w.METHOD_DESCRIPTOR, w.POSITION, w.PARAMETER_NAME, w.FILL, w.FILL_VALUE, w.TOUCHED_AT),
            "graphitron_occurrence_call_parameter_written_rule", graph, touchedAt);
        sweep(dsl, w, graph, touchedAt);
        var a = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_CANDIDATE;
        write(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE, a.CALL, a.METHOD_SOURCE_NAME, a.METHOD_CLASS_NAME,
                a.METHOD_NAME, a.METHOD_DESCRIPTOR, a.POSITION, a.ARGUMENT_COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.CALL, a.METHOD_SOURCE_NAME, a.METHOD_CLASS_NAME, a.METHOD_NAME,
                a.METHOD_DESCRIPTOR, a.POSITION, a.PARAMETER_NAME, a.ARGUMENT_COORDINATE, a.TOUCHED_AT),
            "graphitron_occurrence_call_parameter_candidate_rule", graph, touchedAt);
        sweep(dsl, a, graph, touchedAt);
        var f = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE_FILL;
        write(dsl, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.CALL, f.METHOD_SOURCE_NAME, f.METHOD_CLASS_NAME,
                f.METHOD_NAME, f.METHOD_DESCRIPTOR, f.POSITION),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.CALL, f.METHOD_SOURCE_NAME, f.METHOD_CLASS_NAME, f.METHOD_NAME,
                f.METHOD_DESCRIPTOR, f.POSITION, f.PARAMETER_NAME, f.FILL, f.LANDING_COORDINATE, f.CONTEXT_KEY,
                f.SESSION_MEMBER, f.TOUCHED_AT),
            "graphitron_occurrence_call_candidate_fill_rule", graph, touchedAt);
        sweep(dsl, f, graph, touchedAt);
        // The calls and the methods they pin, before the subtypes that are calls as well as producers;
        // a service's only, a condition's call waiting on the bindings.
        var c = GRAPHITRON_OCCURRENCE_CALL;
        write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL), CALL_COLUMNS, "graphitron_occurrence_call_rule",
            graph, touchedAt);
        var m = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        write(dsl, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL, m.CALL_KIND, m.METHOD_SOURCE_NAME, m.METHOD_CLASS_NAME,
                m.METHOD_NAME, m.METHOD_DESCRIPTOR, m.TOUCHED_AT),
            "graphitron_occurrence_call_method_rule", graph, touchedAt);
        // Every service call is stated by now, so one this reading did not mark is stale; it goes
        // before the fills and results read the method it pinned last time.
        sweepCalls(dsl, graph, touchedAt, "SERVICE");
        var s = GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
        write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.KIND, s.CALL, s.CALL_KIND, s.CONSTRUCTOR_SOURCE_NAME,
                s.CONSTRUCTOR_CLASS_NAME, s.CONSTRUCTOR_DESCRIPTOR, s.VALIDATES, s.OWNS_TRANSACTIONS, s.TOUCHED_AT),
            "graphitron_occurrence_producer_service_rule", graph, touchedAt);
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        write(dsl, r, List.of(r.GRAPH_NAME, r.COORDINATE),
            List.of(r.GRAPH_NAME, r.COORDINATE, r.KIND, r.ROUTINE_SOURCE_NAME, r.TABLE_SCHEMA, r.ROUTINE_NAME,
                r.TOUCHED_AT),
            "graphitron_occurrence_producer_routine_rule", graph, touchedAt);
        var n = GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
        write(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.KIND, n.ARGUMENT_COORDINATE, n.TOUCHED_AT),
            "graphitron_occurrence_producer_node_rule", graph, touchedAt);
        var pw = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        write(dsl, pw, List.of(pw.GRAPH_NAME, pw.COORDINATE),
            List.of(pw.GRAPH_NAME, pw.COORDINATE, pw.KIND, pw.MATCHES, pw.HANDS, pw.TABLE_SOURCE_NAME, pw.TABLE_SCHEMA,
                pw.TABLE_NAME, pw.TOUCHED_AT),
            "graphitron_occurrence_producer_write_rule", graph, touchedAt);
        // A write's call and a root routine's, read off the producer, since neither pins a method.
        write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL), CALL_COLUMNS,
            "graphitron_occurrence_write_call_rule", graph, touchedAt);
        sweepCalls(dsl, graph, touchedAt, "WRITE");
        write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL), CALL_COLUMNS,
            "graphitron_occurrence_routine_call_rule", graph, touchedAt);
        sweepCalls(dsl, graph, touchedAt, "ROUTINE");
    }

    /** The columns every call rule of the stage names, in order. */
    private static final List<Field<?>> CALL_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL.COORDINATE, GRAPHITRON_OCCURRENCE_CALL.CALL,
        GRAPHITRON_OCCURRENCE_CALL.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL.APPLICATION_COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL.APPLICATION_DIRECTIVE, GRAPHITRON_OCCURRENCE_CALL.APPLICATION_ORDINAL,
        GRAPHITRON_OCCURRENCE_CALL.TOUCHED_AT);

    /**
     * States what the producers produce, after their calls are pinned and filled: a service's result
     * reads the method its call pinned. Then, off the results just written, what fills each
     * connection a result builds, and the facets each faceted one surfaces.
     */
    private static void writeResults(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A result's shape is updated in place, and a connection row naming the old shape would hold
        // the update back. Only the facets reference the connection rows, and the same stage states
        // both again right after the results, so the graph's go first.
        var c = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        dsl.deleteFrom(c).where(c.GRAPH_NAME.eq(graph)).execute();
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        write(dsl, r, List.of(r.GRAPH_NAME, r.COORDINATE),
            List.of(r.GRAPH_NAME, r.COORDINATE, r.SHAPE, r.CLASS_NAME, r.TABLE_SOURCE_NAME, r.TABLE_SCHEMA,
                r.TABLE_NAME, r.CLASS_SOURCE_REF, r.CLASS_NAME_REF, r.TOUCHED_AT),
            "graphitron_occurrence_producer_result_rule", graph, touchedAt);
        write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SHAPE, c.CONNECTION_TYPE_NAME, c.COUNTS, c.FACETED, c.TOUCHED_AT),
            "graphitron_occurrence_producer_connection_rule", graph, touchedAt);
        var f = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        write(dsl, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.FACET_NAME),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.FACET_NAME, f.POSITION, f.FILTER_ARGUMENT_NAME,
                f.FILTER_COORDINATE, f.FACET_TYPE_NAME, f.TOUCHED_AT),
            "graphitron_occurrence_producer_facet_rule", graph, touchedAt);
        var e = GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
        write(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.EMPTY, e.TOUCHED_AT),
            "graphitron_occurrence_producer_empty_rule", graph, touchedAt);
    }

    /**
     * Deletes the producer rows this reading did not mark, subtypes before the producer they hang on;
     * the service calls went as soon as they were all stated.
     */
    private static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        for (Table<?> t : List.of(GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE,
                GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE, GRAPHITRON_OCCURRENCE_PRODUCER_NODE,
                GRAPHITRON_OCCURRENCE_PRODUCER_WRITE,
                GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY, GRAPHITRON_OCCURRENCE_PRODUCER_FACET,
                GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION, GRAPHITRON_OCCURRENCE_PRODUCER_RESULT,
                GRAPHITRON_OCCURRENCE_PRODUCER)) {
            dsl.deleteFrom(t)
                .where(t.field("GRAPH_NAME", String.class).eq(graph))
                .and(t.field("TOUCHED_AT", LocalDateTime.class).ne(touchedAt))
                .execute();
        }
    }

    /**
     * Deletes the call candidates of {@code callKind} this reading did not mark, once the kind's rule
     * has refreshed them: a candidate the rule no longer states goes before the pin weighs it.
     */
    static void sweepCandidates(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        dsl.deleteFrom(k)
            .where(k.GRAPH_NAME.eq(graph), k.CALL_KIND.eq(callKind), k.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /** Deletes the rows of {@code target} this reading did not mark. */
    private static void sweep(DSLContext dsl, Table<?> target, String graph, LocalDateTime touchedAt) {
        dsl.deleteFrom(target)
            .where(target.field("GRAPH_NAME", String.class).eq(graph))
            .and(target.field("TOUCHED_AT", LocalDateTime.class).ne(touchedAt))
            .execute();
    }

    /** Writes {@code target} from the stage's rule file {@code rule}, keyed by {@code key}. */
    private static void write(DSLContext dsl, Table<?> target, List<? extends Field<?>> key,
                              List<? extends Field<?>> columns, String rule, String graph, LocalDateTime touchedAt) {
        RuleText.write(dsl, target, key, columns, "graphitron", "occurrence-producers", rule, graph, touchedAt);
    }

    /**
     * Deletes the calls of {@code callKind} this reading did not mark, the method before the call it
     * pins; each stage owning a kind of call sweeps its own.
     */
    static void sweepCalls(DSLContext dsl, String graph, LocalDateTime touchedAt, String callKind) {
        for (Table<?> t : List.of(GRAPHITRON_OCCURRENCE_CALL_METHOD, GRAPHITRON_OCCURRENCE_CALL,
                GRAPHITRON_OCCURRENCE_CALL_CANDIDATE)) {
            dsl.deleteFrom(t)
                .where(t.field("GRAPH_NAME", String.class).eq(graph))
                .and(t.field("CALL_KIND", String.class).eq(callKind))
                .and(t.field("TOUCHED_AT", LocalDateTime.class).ne(touchedAt))
                .execute();
        }
    }

    /** Whether the occurrence at {@code coordinate} sits at {@code depth}; any, where it is null. */
    static org.jooq.Condition atDepth(Field<String> graph, Field<String> coordinate, Integer depth) {
        if (depth == null) {
            return org.jooq.impl.DSL.noCondition();
        }
        var o = GRAPHITRON_OCCURRENCE;
        return org.jooq.impl.DSL.exists(selectOne().from(o)
            .where(o.GRAPH_NAME.eq(graph), o.COORDINATE.eq(coordinate), o.DEPTH.eq(depth)));
    }
}
