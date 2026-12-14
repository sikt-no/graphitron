package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_DEFERRAL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SERVICE_RECORD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET_FILTER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_PARAMETER_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_producer} and its subtypes, the start, the call and the result,
 * the result's connection subtype and its facets with it: which
 * occurrences execute something and produce a result, from the stage's rule file for each, each
 * staged, pruned and merged; and {@code graphitron_occurrence_call} for each producer's call, the
 * supertype the call is a subtype of too.
 *
 * <p>The {@code occurrence-producers} stage, ahead of {@link OccurrenceDepths}, whose sources read
 * the producers, what they produce and the service calls' fills. The rules read the field-keyed
 * producer relations through each occurrence's declared field and nothing the depths write, so the
 * whole graph is written at once. Of the call relations this stage owns the service, write and root
 * routine calls' rows, each kind its prune's slice; the condition and expression calls' are
 * {@link OccurrenceConditions}' and {@link OccurrenceExpressions}'.
 */
public final class OccurrenceProducers {

    private OccurrenceProducers() {}

    /** This stage, whose folder holds its rule files. */
    private static final String STAGE = "occurrence-producers";

    /**
     * The stage: the producers and their service, write and root routine calls, the calls' fills,
     * what they produce, the classes those calls build their input objects into and where each
     * member's value lands, then the generated scalar components landing at a call not rendered from
     * the store yet, then the defects its facts break.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        write(dsl, graph);
        OccurrenceCallParameters.writeServices(dsl, graph);
        OccurrenceCallParameters.writeWrites(dsl, graph);
        OccurrenceCallParameters.writeRoutines(dsl, graph);
        writeResults(dsl, graph);
        // The classes the service, write and routine calls build their input objects into, ahead of
        // the depth loop, which reads a record's table off them for its fields.
        OccurrenceBuilds.write(dsl, graph, OccurrenceBuilds.SERVICE);
        OccurrenceValueSlots.write(dsl, graph, OccurrenceValueSlots.MEMBER, OccurrenceBuilds.SERVICE);
        // The tables whose record a service takes each occurrence as, by a parameter or a bean member,
        // once both bindings are, for the node id decisions and the claims of the later stages.
        var sr = GRAPHITRON_OCCURRENCE_SERVICE_RECORD;
        var serviceRecordKey = List.of(sr.GRAPH_NAME, sr.COORDINATE, sr.TABLE_SOURCE_NAME, sr.TABLE_SCHEMA,
            sr.TABLE_NAME);
        stage(dsl, sr, serviceRecordKey, serviceRecordKey, "graphitron_occurrence_service_record_rule", graph);
        // The generated scalar components landing at a call not rendered from the store yet, off the
        // routine calls this stage now holds, for the later stages' generated scalar defects.
        var d = GRAPHITRON_ARGMAPPING_LANDING_DEFERRAL;
        var deferralKey = List.of(d.GRAPH_NAME, d.COORDINATE, d.DIRECTIVE_NAME, d.ORDINAL, d.OWNER, d.TARGET_KIND,
            d.TARGET_NAME, d.CALL_COORDINATE);
        stage(dsl, d, deferralKey, deferralKey, "graphitron_argmapping_landing_deferral_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.PRODUCERS, EntryDefects.SERVICE_SHAPES,
            EntryDefects.SERVICE_SOURCES, EntryDefects.SERVICE_RETURNS, EntryDefects.FACETS);
    }

    /**
     * States the producers, then their calls' candidates, the calls and methods they take and the
     * producers' subtypes; {@link #writeResults} states what they
     * produce once the calls are filled. Each relation is staged and merged before the next rule
     * reads it, so no rule reads a row this reading no longer states.
     */
    private static void write(DSLContext dsl, String graph) {
        // A producer whose kind changed is deleted, its subtypes with it, and inserted again: a
        // subtype row names its producer's kind.
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var producerKey = List.of(p.GRAPH_NAME, p.COORDINATE);
        var producerIdentity = List.of(p.GRAPH_NAME, p.COORDINATE, p.KIND);
        var producerColumns = List.of(p.GRAPH_NAME, p.COORDINATE, p.KIND, p.START);
        RuleText.fill(dsl, p, producerKey, producerColumns, "graphitron", STAGE, "graphitron_occurrence_producer_rule",
            graph);
        RuleText.prune(dsl, p, producerIdentity, noCondition(), graph);
        RuleText.merge(dsl, p, producerKey, producerIdentity, producerColumns, graph);
        // The calls' candidates, stored before the pin and the fills read them.
        candidates(dsl, graph, SERVICE, STAGE, "graphitron_occurrence_call_candidate_rule");
        // The arguments each service call sees, once its candidates say which occurrences make one,
        // before the fills weigh them.
        arguments(dsl, graph, SERVICE, STAGE, "graphitron_occurrence_call_argument_rule", SERVICE);
        // The arguments a service call's open parameters could take by type, at each candidate, which
        // the parameter rule reads at the method the call takes.
        var a = GRAPHITRON_OCCURRENCE_CALL_PARAMETER_CANDIDATE;
        stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE, a.CALL, a.METHOD_SOURCE_NAME, a.METHOD_CLASS_NAME,
                a.METHOD_NAME, a.METHOD_DESCRIPTOR, a.POSITION, a.ARGUMENT_COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.CALL, a.METHOD_SOURCE_NAME, a.METHOD_CLASS_NAME, a.METHOD_NAME,
                a.METHOD_DESCRIPTOR, a.POSITION, a.PARAMETER_NAME, a.ARGUMENT_COORDINATE),
            "graphitron_occurrence_call_parameter_candidate_rule", graph);
        // The calls and the methods they take, before the subtypes that are calls as well as producers;
        // a service's only, a condition's call waiting on the bindings. A service call has the one
        // candidate its reference resolves to, and takes it.
        takeOnly(dsl, graph, SERVICE);
        var s = GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
        stage(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.KIND, s.CALL, s.CALL_KIND, s.CONSTRUCTOR_SOURCE_NAME,
                s.CONSTRUCTOR_CLASS_NAME, s.CONSTRUCTOR_DESCRIPTOR, s.VALIDATES, s.OWNS_TRANSACTIONS),
            "graphitron_occurrence_producer_service_rule", graph);
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        stage(dsl, r, List.of(r.GRAPH_NAME, r.COORDINATE),
            List.of(r.GRAPH_NAME, r.COORDINATE, r.KIND, r.ROUTINE_SOURCE_NAME, r.TABLE_SCHEMA, r.ROUTINE_NAME),
            "graphitron_occurrence_producer_routine_rule", graph);
        var n = GRAPHITRON_OCCURRENCE_PRODUCER_NODE;
        stage(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.KIND, n.ARGUMENT_COORDINATE),
            "graphitron_occurrence_producer_node_rule", graph);
        var pw = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        stage(dsl, pw, List.of(pw.GRAPH_NAME, pw.COORDINATE),
            List.of(pw.GRAPH_NAME, pw.COORDINATE, pw.KIND, pw.MATCHES, pw.HANDS, pw.TABLE_SOURCE_NAME, pw.TABLE_SCHEMA,
                pw.TABLE_NAME),
            "graphitron_occurrence_producer_write_rule", graph);
        // The columns each write's RETURNING carries, off the writes just stated: the written table's
        // primary key, and the key of a node whose id is encoded off the written row.
        var wr = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
        stage(dsl, wr, List.of(wr.GRAPH_NAME, wr.COORDINATE, wr.COLUMN_NAME),
            List.of(wr.GRAPH_NAME, wr.COORDINATE, wr.COLUMN_NAME, wr.TABLE_SOURCE_NAME, wr.TABLE_SCHEMA,
                wr.TABLE_NAME),
            "graphitron_occurrence_producer_write_returning_rule", graph);
        // A write's call and a root routine's, read off the producer, since neither pins a method.
        calls(dsl, graph, "WRITE", STAGE, "graphitron_occurrence_write_call_rule");
        calls(dsl, graph, "ROUTINE", STAGE, "graphitron_occurrence_routine_call_rule");
        // The arguments those calls see, read off the calls just stated.
        arguments(dsl, graph, "WRITE", STAGE, "graphitron_occurrence_producer_call_argument_rule", "WRITE");
        arguments(dsl, graph, "ROUTINE", STAGE, "graphitron_occurrence_producer_call_argument_rule", "ROUTINE");
        // The parameter list of what each service and root routine call makes, once both are pinned,
        // and of each write, its field's arguments, before any of their fills reads it.
        declaredParameters(dsl, graph, SERVICE, STAGE, "graphitron_occurrence_call_declared_parameter_rule", SERVICE);
        declaredParameters(dsl, graph, "ROUTINE", STAGE, "graphitron_occurrence_call_declared_parameter_rule",
            "ROUTINE");
        declaredParameters(dsl, graph, "WRITE", STAGE, "graphitron_occurrence_write_declared_parameter_rule");
    }

    /** The call kind of a service producer's call, and of its candidates and method. */
    private static final String SERVICE = "SERVICE";

    private static final List<Field<?>> CANDIDATE_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.CALL,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_SOURCE_NAME, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_CLASS_NAME,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_NAME, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_DESCRIPTOR);

    /** The columns every candidate rule names, in order. */
    private static final List<Field<?>> CANDIDATE_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.CALL,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_CLASS_NAME, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_NAME,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.METHOD_DESCRIPTOR,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.APPLICATION_COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.APPLICATION_DIRECTIVE, GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.APPLICATION_ORDINAL,
        GRAPHITRON_OCCURRENCE_CALL_CANDIDATE.APPLICATION_OWNER);

    private static final List<Field<?>> CALL_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL.COORDINATE, GRAPHITRON_OCCURRENCE_CALL.CALL);

    /** The columns every call rule names, in order. */
    private static final List<Field<?>> CALL_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL.COORDINATE, GRAPHITRON_OCCURRENCE_CALL.CALL,
        GRAPHITRON_OCCURRENCE_CALL.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL.APPLICATION_COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL.APPLICATION_DIRECTIVE, GRAPHITRON_OCCURRENCE_CALL.APPLICATION_ORDINAL,
        GRAPHITRON_OCCURRENCE_CALL.APPLICATION_OWNER);

    private static final List<Field<?>> METHOD_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_METHOD.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_METHOD.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_METHOD.CALL);

    /** The columns every method rule names, in order. */
    private static final List<Field<?>> METHOD_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_METHOD.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_METHOD.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_METHOD.CALL,
        GRAPHITRON_OCCURRENCE_CALL_METHOD.CALL_KIND, GRAPHITRON_OCCURRENCE_CALL_METHOD.METHOD_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_CALL_METHOD.METHOD_CLASS_NAME, GRAPHITRON_OCCURRENCE_CALL_METHOD.METHOD_NAME,
        GRAPHITRON_OCCURRENCE_CALL_METHOD.METHOD_DESCRIPTOR);

    /**
     * Stages the call candidates of {@code callKind} from {@code stage}'s rule file {@code rule}: the
     * slice of the relation that kind's stage owns, so a candidate the rule no longer states goes
     * before the pin weighs it.
     */
    static void candidates(DSLContext dsl, String graph, String callKind, String stage, String rule) {
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        RuleText.stage(dsl, k, CANDIDATE_KEY, CANDIDATE_COLUMNS, k.CALL_KIND.eq(callKind), "graphitron", stage, rule,
            graph);
    }

    /**
     * Stages the calls of {@code callKind} from {@code stage}'s rule file {@code rule}, the kind's
     * slice, so a call the rule no longer states goes, its fills and the method it pinned with it,
     * before anything reads the method it pinned last time. {@code parameters} bind {@code ?2} and on.
     */
    static void calls(DSLContext dsl, String graph, String callKind, String stage, String rule,
                      Object... parameters) {
        var c = GRAPHITRON_OCCURRENCE_CALL;
        RuleText.stage(dsl, c, CALL_KEY, CALL_COLUMNS, c.CALL_KIND.eq(callKind), "graphitron", stage, rule,
            withGraph(graph, parameters));
    }

    /**
     * Writes the calls of {@code callKind} and the methods they take where every candidate of the kind
     * is the one its call takes, the kind's candidate rule offering a call no more than one: each
     * candidate is a method row, and its call the supertype row. The kind's slice of both.
     */
    static void takeOnly(DSLContext dsl, String graph, String callKind) {
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        RuleText.fill(dsl, GRAPHITRON_OCCURRENCE_CALL_METHOD, METHOD_KEY, METHOD_COLUMNS,
            dsl.select(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.CALL_KIND, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME,
                    k.METHOD_NAME, k.METHOD_DESCRIPTOR)
                .from(k)
                .where(k.GRAPH_NAME.eq(graph), k.CALL_KIND.eq(callKind)));
        take(dsl, graph, callKind);
    }

    /**
     * Writes the calls of {@code callKind} and the methods they take where the kind chooses among its
     * candidates: {@code stage}'s rule file {@code rule} states the method each call takes, a candidate,
     * and the call is its supertype row. The kind's slice of both.
     */
    static void take(DSLContext dsl, String graph, String callKind, String stage, String rule) {
        RuleText.fill(dsl, GRAPHITRON_OCCURRENCE_CALL_METHOD, METHOD_KEY, METHOD_COLUMNS, "graphitron", stage, rule,
            graph);
        take(dsl, graph, callKind);
    }

    /**
     * Derives the staged methods' calls from the candidates they are, with the application each came
     * from; prunes the kind's methods, then its calls, that the reading no longer states, so a call
     * that goes takes what hangs off it; and merges the calls, then the methods.
     */
    private static void take(DSLContext dsl, String graph, String callKind) {
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        var c = GRAPHITRON_OCCURRENCE_CALL;
        var m = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        var s = RuleText.staged(m).as("s");
        RuleText.fill(dsl, c, CALL_KEY, CALL_COLUMNS,
            dsl.select(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.CALL_KIND, k.APPLICATION_COORDINATE,
                    k.APPLICATION_DIRECTIVE, k.APPLICATION_ORDINAL, k.APPLICATION_OWNER)
                .from(s)
                .join(k).on(k.GRAPH_NAME.eq(staged("GRAPH_NAME")), k.COORDINATE.eq(staged("COORDINATE")),
                    k.CALL.eq(staged("CALL")),
                    k.METHOD_SOURCE_NAME.eq(staged("METHOD_SOURCE_NAME")),
                    k.METHOD_CLASS_NAME.eq(staged("METHOD_CLASS_NAME")),
                    k.METHOD_NAME.eq(staged("METHOD_NAME")),
                    k.METHOD_DESCRIPTOR.eq(staged("METHOD_DESCRIPTOR"))));
        RuleText.prune(dsl, m, METHOD_KEY, m.CALL_KIND.eq(callKind), graph);
        RuleText.prune(dsl, c, CALL_KEY, c.CALL_KIND.eq(callKind), graph);
        RuleText.merge(dsl, c, CALL_KEY, CALL_KEY, CALL_COLUMNS, graph);
        RuleText.merge(dsl, m, METHOD_KEY, METHOD_KEY, METHOD_COLUMNS, graph);
    }

    /** A column of the staged methods, under the alias {@link #take(DSLContext, String, String)} gives them. */
    private static Field<String> staged(String column) {
        return DSL.field(DSL.name("s", column), String.class);
    }

    private static final List<Field<?>> ARGUMENT_KEY = List.of(GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.CALL_KIND,
        GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.ARGUMENT_COORDINATE);

    /** The columns every call argument rule names, in order. */
    private static final List<Field<?>> ARGUMENT_COLUMNS = List.of(GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.COORDINATE, GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.CALL_KIND,
        GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.ARGUMENT_COORDINATE, GRAPHITRON_OCCURRENCE_CALL_ARGUMENT.LANDED);

    /**
     * Stages the arguments the calls of {@code callKind} see, from {@code stage}'s rule file
     * {@code rule}, the kind's slice, so the rules binding those calls read this reading's set.
     * {@code parameters} bind {@code ?2} and on.
     */
    static void arguments(DSLContext dsl, String graph, String callKind, String stage, String rule,
                          Object... parameters) {
        var a = GRAPHITRON_OCCURRENCE_CALL_ARGUMENT;
        RuleText.stage(dsl, a, ARGUMENT_KEY, ARGUMENT_COLUMNS, a.CALL_KIND.eq(callKind), "graphitron", stage, rule,
            withGraph(graph, parameters));
    }

    private static final List<Field<?>> DECLARED_PARAMETER_KEY = List.of(
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.GRAPH_NAME, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.CALL, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.POSITION);

    /** The declared parameter's columns, which its merge writes. */
    private static final List<Field<?>> DECLARED_PARAMETER_COLUMNS = List.of(
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.GRAPH_NAME, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.CALL, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.CALL_KIND,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.POSITION, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.DECLARED_IN,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.PARAMETER_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.TAKES_MANY,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.TAKES_INPUT_OBJECT,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.EXTRACTION,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SCHEMA,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_TABLE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SOURCE_REF,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SCHEMA_REF,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_TABLE_REF);

    /**
     * The columns every declared parameter rule names, in order: the declared parameter's, with the
     * class a JAVA or SQL declaration states among them, which the stage table carries and the class
     * subtype is read off.
     */
    private static final List<Field<?>> DECLARED_PARAMETER_RULE_COLUMNS = List.of(
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.GRAPH_NAME, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.CALL, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.CALL_KIND,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.POSITION, GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.DECLARED_IN,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.PARAMETER_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.DECLARED_CLASS,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.ELEMENT_CLASS,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.TAKES_MANY,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.ELEMENT_STATED,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.TAKES_INPUT_OBJECT,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.EXTRACTION,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.TAKES_TABLE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SOURCE_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SCHEMA,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_TABLE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SOURCE_REF,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_SCHEMA_REF,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER.RECORD_TABLE_REF);

    private static final List<Field<?>> DECLARED_CLASS_KEY = List.of(
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.CALL,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.POSITION);

    /** The class subtype's columns, in the order {@link #declaredParameters} reads them off the stage. */
    private static final List<Field<?>> DECLARED_CLASS_COLUMNS = List.of(
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.COORDINATE,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.CALL,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.CALL_KIND,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.POSITION,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.DECLARED_CLASS,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.ELEMENT_CLASS,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.ELEMENT_STATED,
        GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS.TAKES_TABLE);

    /**
     * Stages the parameter lists of the calls of {@code callKind}, what each pinned, from
     * {@code stage}'s rule file {@code rule}, the kind's slice, so the rules binding those calls read
     * this reading's list: the declared parameters, and the class each JAVA or SQL declaration
     * states, read off the same staged rows, a write's declaration stating none. Pruned leaf to root,
     * merged root to leaf. {@code parameters} bind {@code ?2} and on.
     */
    static void declaredParameters(DSLContext dsl, String graph, String callKind, String stage, String rule,
                                   Object... parameters) {
        var d = GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER;
        var c = GRAPHITRON_OCCURRENCE_CALL_DECLARED_PARAMETER_CLASS;
        RuleText.fill(dsl, d, DECLARED_PARAMETER_KEY, DECLARED_PARAMETER_RULE_COLUMNS, "graphitron", stage, rule,
            withGraph(graph, parameters));
        RuleText.fill(dsl, c, DECLARED_CLASS_KEY, DECLARED_CLASS_COLUMNS, dsl
            .select(DECLARED_CLASS_COLUMNS.stream().map(OccurrenceProducers::staged).toList())
            .from(RuleText.staged(d).as("s"))
            .where(staged(d.DECLARED_IN).in("JAVA", "SQL")));
        RuleText.prune(dsl, c, DECLARED_CLASS_KEY, c.CALL_KIND.eq(callKind), graph);
        RuleText.prune(dsl, d, DECLARED_PARAMETER_KEY, d.CALL_KIND.eq(callKind), graph);
        RuleText.merge(dsl, d, DECLARED_PARAMETER_KEY, DECLARED_PARAMETER_KEY, DECLARED_PARAMETER_COLUMNS, graph);
        RuleText.merge(dsl, c, DECLARED_CLASS_KEY, DECLARED_CLASS_KEY, DECLARED_CLASS_COLUMNS, graph);
    }

    /** {@code column}, by its name, of a stage table under the alias {@code s}. */
    private static <T> Field<T> staged(Field<T> column) {
        return DSL.field(DSL.name("s", column.getName()), column.getDataType());
    }

    private static Object[] withGraph(String graph, Object... parameters) {
        var all = new Object[1 + parameters.length];
        all[0] = graph;
        System.arraycopy(parameters, 0, all, 1, parameters.length);
        return all;
    }

    /**
     * States what the producers produce, after their calls are pinned and filled: a service's result
     * reads the method its call pinned. Then, off the results just written, what fills each
     * connection a result builds, the @asFacet fields each faceted one's arguments reach, and the facets
     * it surfaces from them.
     */
    private static void writeResults(DSLContext dsl, String graph) {
        // A result whose shape changed is deleted, its connection and facets with it, and inserted
        // again: a connection row names its result's shape.
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var resultKey = List.of(r.GRAPH_NAME, r.COORDINATE);
        var resultIdentity = List.of(r.GRAPH_NAME, r.COORDINATE, r.SHAPE);
        var resultColumns = List.of(r.GRAPH_NAME, r.COORDINATE, r.SHAPE, r.CLASS_NAME, r.TABLE_SOURCE_NAME,
            r.TABLE_SCHEMA, r.TABLE_NAME, r.CLASS_SOURCE_REF, r.CLASS_NAME_REF);
        RuleText.fill(dsl, r, resultKey, resultColumns, "graphitron", STAGE,
            "graphitron_occurrence_producer_result_rule", graph);
        RuleText.prune(dsl, r, resultIdentity, noCondition(), graph);
        RuleText.merge(dsl, r, resultKey, resultIdentity, resultColumns, graph);
        var c = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SHAPE, c.CONNECTION_TYPE_NAME, c.COUNTS, c.FACETED),
            "graphitron_occurrence_producer_connection_rule", graph);
        // The @asFacet fields each faceted connection's arguments reach, which the facets keep and place.
        var ff = GRAPHITRON_OCCURRENCE_PRODUCER_FACET_FILTER;
        stage(dsl, ff, List.of(ff.GRAPH_NAME, ff.COORDINATE, ff.FILTER_COORDINATE),
            List.of(ff.GRAPH_NAME, ff.COORDINATE, ff.FILTER_COORDINATE, ff.FILTER_ARGUMENT_NAME, ff.ARGUMENT_ORDINAL,
                ff.FACET_TYPE_NAME, ff.FACET_NAME, ff.FACET_ORDINAL),
            "graphitron_occurrence_producer_facet_filter_rule", graph);
        var f = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        stage(dsl, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.FACET_NAME),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.FACET_NAME, f.POSITION, f.FILTER_ARGUMENT_NAME,
                f.FILTER_COORDINATE, f.FACET_TYPE_NAME),
            "graphitron_occurrence_producer_facet_rule", graph);
        var e = GRAPHITRON_OCCURRENCE_PRODUCER_EMPTY;
        stage(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.EMPTY),
            "graphitron_occurrence_producer_empty_rule", graph);
    }

    /** Stages {@code target}, this stage its one writer, from the stage's rule file {@code rule}. */
    private static void stage(DSLContext dsl, Table<?> target, List<? extends Field<?>> key,
                              List<? extends Field<?>> columns, String rule, String graph) {
        RuleText.stage(dsl, target, key, columns, noCondition(), "graphitron", STAGE, rule, graph);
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
