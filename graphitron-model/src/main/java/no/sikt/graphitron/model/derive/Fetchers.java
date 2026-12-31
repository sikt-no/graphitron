package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERRORS_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FETCHER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_MUTATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_SERVICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SERVICE_HOLDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_READER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_SCHEMA_REACH;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_fetcher}: its producer side and what each kind of producer runs, with the
 * errors fields a root producer's outcome catches into, the results they make through
 * {@link Results}, and the reader side that reads them, each staged from its rule, pruned of what
 * the reading no longer states and merged.
 *
 * <p>First the types the schema reaches, through {@link TypeSchemaReach}: a field nothing reaches is one
 * nothing in the schema leads to, and has no producer and no fetcher, whatever is written on it. The
 * producers are staged from their candidates, {@code graphitron_producer_candidate}, which are
 * stored next: the producer each field would have if anything reached it, kept where its type is
 * reached.
 *
 * <p>The fetcher is the supertype of the producer and the reader, its side the column identifying
 * which, and each side is a slice of it staged on its own: the producers before the results, which
 * read them, and the readers after. Each side's fetchers are derived from its staged subtype rows.
 * The rules read the field targets, the resolved bindings and the type backings the stages before
 * it write, and each producer subtype's rule reads the producers just merged. Last, the defects
 * those facts break, through {@link EntryDefects#FETCHERS}.
 */
public final class Fetchers {

    private Fetchers() {}

    private static final String PRODUCER = "PRODUCER";
    private static final String READER = "READER";

    public static void derive(DSLContext dsl, String graph) {
        // The types the schema reaches, a fact of the types the result rule and the producers read,
        // so it comes before anything they gate.
        TypeSchemaReach.derive(dsl, graph);

        // The producer each field would have if anything reached it, stored once so the producers
        // below are staged from a table rather than by evaluating the rule again.
        stage(dsl, GRAPHITRON_PRODUCER_CANDIDATE, "graphitron_producer_candidate_rule", graph);

        // The errors fields, a fact of the field whoever returns its type, ahead of the outcomes.
        stage(dsl, GRAPHITRON_ERRORS_FIELD, "graphitron_errors_field_rule", graph);

        producers(dsl, graph);

        // What each kind runs, off the producers just merged: a write's @mutation applications first,
        // which the write's rule reads for the write and for the table the application names.
        stage(dsl, GRAPHITRON_PRODUCER_MUTATION, "graphitron_producer_mutation_rule", graph);
        stage(dsl, GRAPHITRON_PRODUCER_WRITE, "graphitron_producer_write_rule", graph);
        stage(dsl, GRAPHITRON_PRODUCER_ROUTINE, "graphitron_producer_routine_rule", graph);
        stage(dsl, GRAPHITRON_PRODUCER_SERVICE, "graphitron_producer_service_rule", graph);
        // The object an instance service method runs on, off the service producers just merged.
        stage(dsl, GRAPHITRON_SERVICE_HOLDER, "graphitron_service_holder_rule", graph);
        stage(dsl, GRAPHITRON_PRODUCER_OUTCOME, "graphitron_producer_outcome_rule", graph);

        // The results the producers make, flowing down through the fields that read them.
        Results.derive(dsl, graph);

        readers(dsl, graph);

        EntryDefects.derive(dsl, graph, EntryDefects.FETCHERS, EntryDefects.WRITES, EntryDefects.WRITE_SHAPES,
            EntryDefects.ROUTINE_WRITE_PAYLOADS, EntryDefects.OUTCOMES);
    }

    /**
     * The producer side: a candidate on a type the schema reaches is a producer, and its fetcher is
     * derived from the staged producer. A producer whose kind changed is pruned and merged again, so
     * the subtype row naming its old kind goes by the cascade. A field that was a reader and is a
     * producer now is the one row pruned across the slice: its reader fetcher names the side the
     * merge is about to state, and its reader row goes with it.
     */
    private static void producers(DSLContext dsl, String graph) {
        var c = GRAPHITRON_PRODUCER_CANDIDATE;
        var reach = GRAPHITRON_TYPE_SCHEMA_REACH;
        var p = GRAPHITRON_PRODUCER;
        var f = GRAPHITRON_FETCHER;
        var key = List.of(p.GRAPH_NAME, p.TYPE_NAME, p.FIELD_NAME);
        var identity = List.of(p.GRAPH_NAME, p.TYPE_NAME, p.FIELD_NAME, p.KIND);
        var columns = List.of(p.GRAPH_NAME, p.TYPE_NAME, p.FIELD_NAME, p.SIDE, p.KIND);
        RuleText.fill(dsl, p, key, columns, dsl
            .select(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME, inline(PRODUCER, p.SIDE), c.KIND)
            .from(c)
            .where(c.GRAPH_NAME.eq(graph))
            .andExists(selectOne().from(reach)
                .where(reach.GRAPH_NAME.eq(c.GRAPH_NAME), reach.TYPE_NAME.eq(c.TYPE_NAME))));
        fetchers(dsl, p);
        var staged = RuleText.staged(f).as("p");
        RuleText.prune(dsl, p, identity, noCondition(), graph);
        RuleText.prune(dsl, f, List.of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME, f.SIDE),
            f.SIDE.eq(PRODUCER).or(exists(selectOne().from(staged)
                .where(f.TYPE_NAME.eq(field(name("p", "TYPE_NAME"), String.class)),
                    f.FIELD_NAME.eq(field(name("p", "FIELD_NAME"), String.class))))),
            graph);
        mergeFetchers(dsl, graph);
        RuleText.merge(dsl, p, key, identity, columns, graph);
    }

    /** The reader side, off the results: every other field of a type holding one reads it. */
    private static void readers(DSLContext dsl, String graph) {
        var r = GRAPHITRON_READER;
        var f = GRAPHITRON_FETCHER;
        var key = List.of(r.GRAPH_NAME, r.TYPE_NAME, r.FIELD_NAME);
        var columns = List.of(r.GRAPH_NAME, r.TYPE_NAME, r.FIELD_NAME, r.SIDE, r.READS);
        RuleText.fill(dsl, r, key, columns, "graphitron", "fetchers", "graphitron_reader_rule", graph);
        fetchers(dsl, r);
        RuleText.prune(dsl, r, key, noCondition(), graph);
        RuleText.prune(dsl, f, List.of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME, f.SIDE), f.SIDE.eq(READER),
            graph);
        mergeFetchers(dsl, graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
    }

    /** Stages one side's fetchers from {@code side}'s staged rows, which carry the fetcher's columns. */
    private static void fetchers(DSLContext dsl, Table<?> side) {
        var f = GRAPHITRON_FETCHER;
        RuleText.fill(dsl, f, List.of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME), fetcherColumns(), dsl
            .select(at(f.GRAPH_NAME), at(f.TYPE_NAME), at(f.FIELD_NAME), at(f.SIDE))
            .from(RuleText.staged(side).as("s")));
    }

    /**
     * Merges the staged fetchers. The side is part of the identity, since the subtypes key to it:
     * a fetcher whose side changed has been pruned and is inserted again.
     */
    private static void mergeFetchers(DSLContext dsl, String graph) {
        var f = GRAPHITRON_FETCHER;
        RuleText.merge(dsl, f, List.of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME),
            List.of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME, f.SIDE), fetcherColumns(), graph);
    }

    private static List<Field<?>> fetcherColumns() {
        var f = GRAPHITRON_FETCHER;
        return List.<Field<?>>of(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME, f.SIDE);
    }

    /** {@code column} of a staged side, which names the fetcher's columns as the fetcher does. */
    private static <T> Field<T> at(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }

    /**
     * Stages {@code target} from {@code rule}, a file of the stage whose select list names the
     * target's columns in their order: a relation this stage alone writes, keyed by its primary key.
     */
    private static void stage(DSLContext dsl, Table<?> target, String rule, String graph) {
        RuleText.stage(dsl, target, target.getPrimaryKey().getFields(), List.of(target.fields()),
            noCondition(), "graphitron", "fetchers", rule, graph);
    }
}
