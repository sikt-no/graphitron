package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURED_TAG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_CONFIGURED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_NODE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_NODE_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_VOUCHER_TRANSPORT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INHERITED_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MINTED_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION_ARG;
import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.replace;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * The graph's directives and the applications of them, as two stages of the graphitron gatherer's
 * anchor phase split by the origin of the definition applied: {@code directive-applications} writes
 * what a document defines and the applications of it, {@code federation-applications} the
 * applications of what the federation link brings in.
 *
 * <p>An application is written once the facts it states are there. One of a directive a document
 * defines needs the element it sits on and the definition, so {@code directive-applications} runs
 * after the expansion and, for the {@code @nodeType} graphitron applies, after the nodes; the readers
 * after it read those applications resolved. One of a directive the link brings in needs the name the
 * graph sees it by and whether it repeats, which only {@link FederationVocabulary} knows, once the
 * link's imports are chosen from the minted sources themselves; so {@code federation-applications}
 * runs after it, and nothing upstream of it reads those rows.
 *
 * <p>{@code graphitron_directive_application} is the supertype, with a subtype per source each
 * referring to what it is read from: the authored applications, written by both stages, the
 * configured tags, the minted keys, the inherited tags and {@code @shareable}, {@code @nodeType}, and
 * the vouchers' {@code @inaccessible} and transport. Each stage stages its subtypes, derives the
 * supertype's and the arguments' stages from them, deletes the rows of its own slice the stages lack,
 * leaf to root, and merges root to leaf, so a row the reading states again unchanged is not written.
 * The slice is the definition's origin; a key this stage now states that the other wrote, a
 * directive a document has just come to define, is the one row of the other slice it deletes.
 */
public final class DirectiveApplications {

    private DirectiveApplications() {}

    /** The gatherer whose folders this class's rules are read from. */
    private static final String GATHERER = "graphitron";
    private static final String AUTHORED_STAGE = "directive-applications";
    private static final String FEDERATION_STAGE = "federation-applications";

    private static final String AUTHORED = "AUTHORED";
    private static final String FEDERATION = "FEDERATION";

    /** The directive's key. */
    static final List<Field<?>> DIRECTIVE_KEY =
        List.of(GRAPHITRON_DIRECTIVE.GRAPH_NAME, GRAPHITRON_DIRECTIVE.DIRECTIVE_NAME);

    /**
     * What a directive is beyond its name: its origin, which its subtype, its arguments and its
     * applications refer to, so a changed origin is a delete and an insert rather than an update
     * under them.
     */
    static final List<Field<?>> DIRECTIVE_IDENTITY = List.of(GRAPHITRON_DIRECTIVE.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE.ORIGIN);

    /**
     * The directive stage's columns, which both slices' writers stage under, the stage table being
     * shared; each subtype's stage carries them too, the supertype's being derived from it.
     */
    static final List<Field<?>> DIRECTIVE_COLUMNS = List.of(GRAPHITRON_DIRECTIVE.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE.ORIGIN, GRAPHITRON_DIRECTIVE.REPEATABLE,
        GRAPHITRON_DIRECTIVE.DESCRIPTION);

    /** The argument stage's columns, both slices' writers staging under them. */
    static final List<Field<?>> ARGUMENT_COLUMNS = List.of(GRAPHITRON_DIRECTIVE_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_ARGUMENT.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_ARGUMENT.ARGUMENT_NAME,
        GRAPHITRON_DIRECTIVE_ARGUMENT.ORIGIN, GRAPHITRON_DIRECTIVE_ARGUMENT.ORDINAL,
        GRAPHITRON_DIRECTIVE_ARGUMENT.TYPE_SDL, GRAPHITRON_DIRECTIVE_ARGUMENT.NAMED_TYPE,
        GRAPHITRON_DIRECTIVE_ARGUMENT.IS_LIST, GRAPHITRON_DIRECTIVE_ARGUMENT.ITEM_NON_NULL,
        GRAPHITRON_DIRECTIVE_ARGUMENT.DEFAULT_VALUE_SDL, GRAPHITRON_DIRECTIVE_ARGUMENT.DESCRIPTION);

    private static final List<Field<?>> ARGUMENT_IDENTITY = List.of(GRAPHITRON_DIRECTIVE_ARGUMENT.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_ARGUMENT.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_ARGUMENT.ARGUMENT_NAME,
        GRAPHITRON_DIRECTIVE_ARGUMENT.ORIGIN);

    private static final List<Field<?>> AUTHORED_DIRECTIVE_KEY =
        List.of(GRAPHITRON_DIRECTIVE_AUTHORED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_AUTHORED.DIRECTIVE_NAME);

    /** The application's key, every subtype but the transport keyed by it too. */
    private static final List<Field<?>> APPLICATION_KEY = List.of(GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL);

    /**
     * What an application is beyond its key: its source and its definition's origin, which its subtype
     * and its arguments refer to, so a change of either is a delete and an insert.
     */
    private static final List<Field<?>> APPLICATION_COLUMNS = List.of(
        GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME, GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE,
        GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL,
        GRAPHITRON_DIRECTIVE_APPLICATION.SOURCE, GRAPHITRON_DIRECTIVE_APPLICATION.DEFINITION_ORIGIN);

    private static final List<Field<?>> AUTHORED_COLUMNS = List.of(
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.COORDINATE,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.ORDINAL,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.DEFINITION_ORIGIN,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.SOURCE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.SOURCE_LINE,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.SOURCE_COLUMN);

    private static final List<Field<?>> AUTHORED_KEY = List.of(
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.COORDINATE,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.ORDINAL);

    private static final List<Field<?>> AUTHORED_IDENTITY = List.of(
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.COORDINATE,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.ORDINAL,
        GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED.DEFINITION_ORIGIN);

    /** The inherited subtype's columns, both writers staging under them. */
    private static final List<Field<?>> INHERITED_COLUMNS = List.of(
        GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.COORDINATE,
        GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.ORDINAL,
        GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.INHERITED_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED.DEFINITION_ORIGIN);

    private static final List<Field<?>> INHERITED_IDENTITY = INHERITED_COLUMNS;

    private static final List<Field<?>> ARG_KEY = List.of(GRAPHITRON_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.ORDINAL, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME);

    private static final List<Field<?>> ARG_IDENTITY = List.of(GRAPHITRON_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.ORDINAL, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.SOURCE, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DEFINITION_ORIGIN);

    private static final List<Field<?>> ARG_COLUMNS = List.of(GRAPHITRON_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.ORDINAL, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.SOURCE,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DEFINITION_ORIGIN,
        GRAPHITRON_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME, GRAPHITRON_DIRECTIVE_APPLICATION_ARG.VALUE_SDL);

    /**
     * The {@code directive-applications} stage: the definitions the documents state, the applications
     * of them, and the defects judging those.
     */
    public static void authored(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        definitions(dsl, graph);
        authoredApplications(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.DIRECTIVE_APPLICATIONS);
    }

    /**
     * The {@code federation-applications} stage: the applications of what the link brings in, and the
     * defects judging the voucher transport among them.
     */
    public static void federation(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        federationApplications(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.FEDERATION_APPLICATIONS);
    }

    // ---------------------------------------------------------------------------------------
    // The definitions a document states
    // ---------------------------------------------------------------------------------------

    /**
     * The directives the documents define, the AUTHORED slice, staged subtype first: the rule's rows
     * into {@code graphitron_directive_authored}'s stage, the supertype's derived from them, and the
     * arguments from theirs. Then the stale rows go, leaf to root: the arguments of this slice the
     * stage lacks, the subtype's, and the directives of this slice the stage lacks by name and
     * origin, a directive taking its arguments and its applications by the cascade. A name a
     * document now defines that the link brought in before is the one row of another origin this
     * deletes, the federation vocabulary standing down on that name in the same reading. Then the
     * stages are merged root to leaf.
     */
    static void definitions(DSLContext dsl, String graph) {
        var t = GRAPHITRON_DIRECTIVE;
        var a = GRAPHITRON_DIRECTIVE_AUTHORED;
        var arg = GRAPHITRON_DIRECTIVE_ARGUMENT;
        RuleText.fill(dsl, a, DIRECTIVE_KEY, DIRECTIVE_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_authored_rule", graph);
        RuleText.fill(dsl, t, DIRECTIVE_KEY, DIRECTIVE_COLUMNS, dsl
            .select(at("a", t.GRAPH_NAME), at("a", t.DIRECTIVE_NAME), at("a", t.ORIGIN), at("a", t.REPEATABLE),
                at("a", t.DESCRIPTION))
            .from(RuleText.staged(a).as("a")));
        RuleText.fill(dsl, arg, arg.getPrimaryKey().getFields(), ARGUMENT_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_argument_authored_rule", graph);

        RuleText.prune(dsl, arg, ARGUMENT_IDENTITY, arg.ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, a, AUTHORED_DIRECTIVE_KEY, noCondition(), graph);
        RuleText.prune(dsl, t, DIRECTIVE_IDENTITY, t.ORIGIN.eq(AUTHORED).or(stated(t, DIRECTIVE_KEY)), graph);

        RuleText.merge(dsl, t, DIRECTIVE_KEY, DIRECTIVE_IDENTITY, DIRECTIVE_COLUMNS, graph);
        RuleText.merge(dsl, a, AUTHORED_DIRECTIVE_KEY, AUTHORED_DIRECTIVE_KEY, AUTHORED_DIRECTIVE_KEY, graph);
        RuleText.merge(dsl, arg, arg.getPrimaryKey().getFields(), ARGUMENT_IDENTITY, ARGUMENT_COLUMNS, graph);
    }

    // ---------------------------------------------------------------------------------------
    // The applications of a definition a document states
    // ---------------------------------------------------------------------------------------

    /**
     * The applications of a directive a document defines: the authored ones and graphitron's
     * {@code @nodeType}, with their arguments, the authored ones' as written and {@code @nodeType}'s
     * the node's wire type id.
     */
    private static void authoredApplications(DSLContext dsl, String graph) {
        var au = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
        var nt = GRAPHITRON_DIRECTIVE_APPLICATION_NODE_TYPE;
        RuleText.fill(dsl, au, AUTHORED_KEY, AUTHORED_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_authored_rule", graph);
        RuleText.fill(dsl, nt, keyOf(nt), keyOf(nt), GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_node_type_rule", graph);
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED;
        RuleText.fill(dsl, ih, keyOf(ih), INHERITED_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_inherited_authored_rule", graph);
        var s = RuleText.staged(au).as("s");
        var n = RuleText.staged(nt).as("n");
        var i = RuleText.staged(ih).as("i");
        stageSupertype(dsl, dsl
            .select(at("s", au.GRAPH_NAME), at("s", au.COORDINATE), at("s", au.DIRECTIVE_NAME), at("s", au.ORDINAL),
                inline(AUTHORED), at("s", au.DEFINITION_ORIGIN))
            .from(s)
            .unionAll(dsl
                .select(at("n", nt.GRAPH_NAME), at("n", nt.COORDINATE), at("n", nt.DIRECTIVE_NAME), at("n", nt.ORDINAL),
                    inline("NODE_TYPE"), inline(AUTHORED))
                .from(n))
            .unionAll(inheritedRows(dsl, i)));
        var w = GRAPHQL_DIRECTIVE_APPLICATION_ARG;
        var node = GRAPHITRON_NODE;
        RuleText.fill(dsl, GRAPHITRON_DIRECTIVE_APPLICATION_ARG, ARG_KEY, ARG_COLUMNS, dsl
            .select(w.GRAPH_NAME, w.COORDINATE, w.DIRECTIVE_NAME, w.ORDINAL, inline(AUTHORED),
                at("s", au.DEFINITION_ORIGIN), w.DIRECTIVE_ARGUMENT_NAME, w.VALUE_SDL)
            .from(s)
            .join(w).on(w.GRAPH_NAME.eq(graph), w.COORDINATE.eq(at("s", au.COORDINATE)),
                w.DIRECTIVE_NAME.eq(at("s", au.DIRECTIVE_NAME)), w.ORDINAL.eq(at("s", au.ORDINAL)))
            .unionAll(dsl
                .select(at("n", nt.GRAPH_NAME), at("n", nt.COORDINATE), at("n", nt.DIRECTIVE_NAME),
                    at("n", nt.ORDINAL), inline("NODE_TYPE"), inline(AUTHORED), inline("typeId"),
                    quoted(node.TYPE_ID))
                .from(n)
                .join(node).on(node.GRAPH_NAME.eq(graph),
                    node.TYPE_NAME.eq(at("n", nt.COORDINATE))))
            .unionAll(inheritedArgs(dsl, i, graph)));

        var arg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
        var t = GRAPHITRON_DIRECTIVE_APPLICATION;
        RuleText.prune(dsl, arg, ARG_IDENTITY, arg.DEFINITION_ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, nt, keyOf(nt), noCondition(), graph);
        RuleText.prune(dsl, ih, INHERITED_IDENTITY, ih.DEFINITION_ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, au, AUTHORED_IDENTITY, au.DEFINITION_ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, t, APPLICATION_COLUMNS, t.DEFINITION_ORIGIN.eq(AUTHORED).or(stated(t, APPLICATION_KEY)),
            graph);

        RuleText.merge(dsl, t, APPLICATION_KEY, APPLICATION_COLUMNS, APPLICATION_COLUMNS, graph);
        RuleText.merge(dsl, au, AUTHORED_KEY, AUTHORED_IDENTITY, AUTHORED_COLUMNS, graph);
        RuleText.merge(dsl, nt, keyOf(nt), keyOf(nt), keyOf(nt), graph);
        RuleText.merge(dsl, ih, keyOf(ih), INHERITED_IDENTITY, INHERITED_COLUMNS, graph);
        RuleText.merge(dsl, arg, ARG_KEY, ARG_IDENTITY, ARG_COLUMNS, graph);
    }

    // ---------------------------------------------------------------------------------------
    // The applications of a definition the link brings in
    // ---------------------------------------------------------------------------------------

    /**
     * The applications of a directive the federation link brings in, each source under the name the
     * graph sees the directive by: the authored ones, the configured tags, the minted keys, the
     * inherited tags and {@code @shareable}, and the vouchers' {@code @inaccessible} and transport,
     * with their arguments.
     */
    private static void federationApplications(DSLContext dsl, String graph) {
        var au = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
        var cf = GRAPHITRON_DIRECTIVE_APPLICATION_CONFIGURED;
        var nk = GRAPHITRON_DIRECTIVE_APPLICATION_NODE_KEY;
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED;
        var vf = GRAPHITRON_DIRECTIVE_APPLICATION_VOUCHER_FIELD;
        var vt = GRAPHITRON_DIRECTIVE_APPLICATION_VOUCHER_TRANSPORT;
        RuleText.fill(dsl, au, AUTHORED_KEY, AUTHORED_COLUMNS, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_authored_federation_rule", graph);
        RuleText.fill(dsl, cf, keyOf(cf), keyOf(cf), GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_configured_rule", graph);
        RuleText.fill(dsl, nk, keyOf(nk), keyOf(nk), GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_node_key_rule", graph);
        RuleText.fill(dsl, ih, keyOf(ih), INHERITED_COLUMNS, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_inherited_rule", graph);
        RuleText.fill(dsl, vf, keyOf(vf), keyOf(vf), GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_voucher_field_rule", graph);
        var transportColumns = List.<Field<?>>of(vt.GRAPH_NAME, vt.TYPE_NAME, vt.FIELD_NAME, vt.DIRECTIVE_NAME,
            vt.ORDINAL);
        RuleText.fill(dsl, vt, vt.getPrimaryKey().getFields(), transportColumns, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_voucher_transport_rule", graph);

        var s = RuleText.staged(au).as("s");
        var c = RuleText.staged(cf).as("c");
        var k = RuleText.staged(nk).as("k");
        var i = RuleText.staged(ih).as("i");
        var v = RuleText.staged(vf).as("v");
        var x = RuleText.staged(vt).as("x");
        stageSupertype(dsl, dsl
            .select(at("s", au.GRAPH_NAME), at("s", au.COORDINATE), at("s", au.DIRECTIVE_NAME), at("s", au.ORDINAL),
                inline(AUTHORED), at("s", au.DEFINITION_ORIGIN))
            .from(s)
            .unionAll(minted(dsl, "c", cf, "CONFIGURED"))
            .unionAll(minted(dsl, "k", nk, "NODE_KEY"))
            .unionAll(inheritedRows(dsl, i))
            .unionAll(minted(dsl, "v", vf, "VOUCHER_FIELD"))
            .unionAll(dsl
                .select(at("x", vt.GRAPH_NAME), coordinate(at("x", vt.TYPE_NAME), at("x", vt.FIELD_NAME)),
                    at("x", vt.DIRECTIVE_NAME), at("x", vt.ORDINAL), inline("VOUCHER_TRANSPORT"), inline(FEDERATION))
                .from(x)));

        var w = GRAPHQL_DIRECTIVE_APPLICATION_ARG;
        var tag = GRAPHITRON_CONFIGURED_TAG;
        var key = GRAPHITRON_MINTED_KEY;
        var voucher = GRAPHITRON_VOUCHER_FIELD;
        RuleText.fill(dsl, GRAPHITRON_DIRECTIVE_APPLICATION_ARG, ARG_KEY, ARG_COLUMNS, dsl
            // An authored application's arguments as written.
            .select(w.GRAPH_NAME, w.COORDINATE, w.DIRECTIVE_NAME, w.ORDINAL, inline(AUTHORED),
                at("s", au.DEFINITION_ORIGIN), w.DIRECTIVE_ARGUMENT_NAME, w.VALUE_SDL)
            .from(s)
            .join(w).on(w.GRAPH_NAME.eq(graph), w.COORDINATE.eq(at("s", au.COORDINATE)),
                w.DIRECTIVE_NAME.eq(at("s", au.DIRECTIVE_NAME)), w.ORDINAL.eq(at("s", au.ORDINAL)))
            // A configured tag's name.
            .unionAll(dsl
                .select(at("c", cf.GRAPH_NAME), at("c", cf.COORDINATE), at("c", cf.DIRECTIVE_NAME),
                    at("c", cf.ORDINAL), inline("CONFIGURED"), inline(FEDERATION), inline("name"), tag.VALUE_SDL)
                .from(c)
                .join(tag).on(tag.GRAPH_NAME.eq(graph), tag.COORDINATE.eq(at("c", cf.COORDINATE)),
                    tag.ORDINAL.eq(at("c", cf.ORDINAL))))
            // A minted key's two arguments, as graphitron_minted_key states them.
            .unionAll(dsl
                .select(at("k", nk.GRAPH_NAME), at("k", nk.COORDINATE), at("k", nk.DIRECTIVE_NAME),
                    at("k", nk.ORDINAL), inline("NODE_KEY"), inline(FEDERATION), inline("fields"),
                    inline("\"").concat(key.FIELDS).concat(inline("\"")))
                .from(k)
                .join(key).on(key.GRAPH_NAME.eq(graph), key.TYPE_NAME.eq(at("k", nk.COORDINATE)),
                    key.ORDINAL.eq(at("k", nk.ORDINAL))))
            .unionAll(dsl
                .select(at("k", nk.GRAPH_NAME), at("k", nk.COORDINATE), at("k", nk.DIRECTIVE_NAME),
                    at("k", nk.ORDINAL), inline("NODE_KEY"), inline(FEDERATION), inline("resolvable"),
                    when(key.RESOLVABLE.isTrue(), inline("true")).otherwise(inline("false")))
                .from(k)
                .join(key).on(key.GRAPH_NAME.eq(graph), key.TYPE_NAME.eq(at("k", nk.COORDINATE)),
                    key.ORDINAL.eq(at("k", nk.ORDINAL))))
                // An inherited tag's name; @shareable takes none.
            .unionAll(inheritedArgs(dsl, i, graph))
            // The voucher's @requires names the voucher field, which the router fetches from the
            // issuing subgraph; @external on the voucher field itself takes none.
            .unionAll(dsl
                .select(at("x", vt.GRAPH_NAME), coordinate(at("x", vt.TYPE_NAME), at("x", vt.FIELD_NAME)),
                    at("x", vt.DIRECTIVE_NAME), at("x", vt.ORDINAL), inline("VOUCHER_TRANSPORT"), inline(FEDERATION),
                    inline("fields"), inline("\"internalGraphitronVoucher\""))
                .from(x)
                .join(voucher).on(voucher.GRAPH_NAME.eq(graph),
                    voucher.TYPE_NAME.eq(at("x", vt.TYPE_NAME)))
                .where(voucher.FIELD_NAME.ne(at("x", vt.FIELD_NAME)))));

        var arg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
        var t = GRAPHITRON_DIRECTIVE_APPLICATION;
        RuleText.prune(dsl, arg, ARG_IDENTITY, arg.DEFINITION_ORIGIN.eq(FEDERATION), graph);
        RuleText.prune(dsl, ih, INHERITED_IDENTITY, ih.DEFINITION_ORIGIN.eq(FEDERATION), graph);
        for (Table<?> subtype : List.of(cf, nk, vf, vt)) {
            RuleText.prune(dsl, subtype, subtype.getPrimaryKey().getFields(), noCondition(), graph);
        }
        RuleText.prune(dsl, au, AUTHORED_IDENTITY, au.DEFINITION_ORIGIN.eq(FEDERATION), graph);
        RuleText.prune(dsl, t, APPLICATION_COLUMNS,
            t.DEFINITION_ORIGIN.eq(FEDERATION).or(stated(t, APPLICATION_KEY)), graph);

        RuleText.merge(dsl, t, APPLICATION_KEY, APPLICATION_COLUMNS, APPLICATION_COLUMNS, graph);
        RuleText.merge(dsl, au, AUTHORED_KEY, AUTHORED_IDENTITY, AUTHORED_COLUMNS, graph);
        RuleText.merge(dsl, cf, keyOf(cf), keyOf(cf), keyOf(cf), graph);
        RuleText.merge(dsl, nk, keyOf(nk), keyOf(nk), keyOf(nk), graph);
        RuleText.merge(dsl, ih, keyOf(ih), INHERITED_IDENTITY, INHERITED_COLUMNS, graph);
        RuleText.merge(dsl, vf, keyOf(vf), keyOf(vf), keyOf(vf), graph);
        RuleText.merge(dsl, vt, vt.getPrimaryKey().getFields(), transportColumns, transportColumns, graph);
        RuleText.merge(dsl, arg, ARG_KEY, ARG_IDENTITY, ARG_COLUMNS, graph);
    }

    // ---------------------------------------------------------------------------------------
    // Shared
    // ---------------------------------------------------------------------------------------

    /** The supertype's stage, from the subtypes' staged rows. */
    private static void stageSupertype(DSLContext dsl, org.jooq.Select<?> rows) {
        RuleText.fill(dsl, GRAPHITRON_DIRECTIVE_APPLICATION, APPLICATION_KEY, APPLICATION_COLUMNS, rows);
    }

    /** A minted subtype's staged rows under {@code alias}, as the supertype's, of {@code source}. */
    private static org.jooq.Select<org.jooq.Record6<String, String, String, Integer, String, String>> minted(
            DSLContext dsl, String alias, Table<?> subtype, String source) {
        return dsl
            .select(at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL), inline(source), inline(FEDERATION))
            .from(RuleText.staged(subtype).as(alias));
    }

    /** The inherited subtype's staged rows under {@code i}, as the supertype's, of their own origin. */
    private static org.jooq.Select<org.jooq.Record6<String, String, String, Integer, String, String>> inheritedRows(
            DSLContext dsl, Table<?> i) {
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED;
        return dsl
            .select(at("i", ih.GRAPH_NAME), at("i", ih.COORDINATE), at("i", ih.DIRECTIVE_NAME), at("i", ih.ORDINAL),
                inline("INHERITED"), at("i", ih.DEFINITION_ORIGIN))
            .from(i);
    }

    /** An inherited tag's name argument, off the inherited subtype's staged rows under {@code i}. */
    private static org.jooq.Select<org.jooq.Record8<String, String, String, Integer, String, String, String, String>>
            inheritedArgs(DSLContext dsl, Table<?> i, String graph) {
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION_INHERITED;
        var inherited = GRAPHITRON_INHERITED_DIRECTIVE;
        return dsl
            .select(at("i", ih.GRAPH_NAME), at("i", ih.COORDINATE), at("i", ih.DIRECTIVE_NAME),
                at("i", ih.ORDINAL), inline("INHERITED"), at("i", ih.DEFINITION_ORIGIN), inline("name"),
                inherited.VALUE_SDL)
            .from(i)
            .join(inherited).on(inherited.GRAPH_NAME.eq(graph),
                inherited.TYPE_NAME.eq(at("i", ih.COORDINATE)),
                inherited.DIRECTIVE_NAME.eq(at("i", ih.INHERITED_NAME)),
                inherited.ORDINAL.eq(at("i", ih.ORDINAL)))
            .where(inherited.DIRECTIVE_NAME.eq("tag"));
    }

    /** A subtype's key, the four columns it shares with the supertype. */
    private static List<Field<?>> keyOf(Table<?> subtype) {
        return List.of(subtype.field("GRAPH_NAME"), subtype.field("COORDINATE"), subtype.field("DIRECTIVE_NAME"),
            subtype.field("ORDINAL"));
    }

    /** Whether {@code target}'s stage holds a row at {@code target}'s row's {@code key}. */
    private static Condition stated(Table<?> target, List<Field<?>> key) {
        Condition same = noCondition();
        for (var column : key) {
            same = same.and(condition("{0} = {1}", field(name("k", column.getName())),
                target.field(column.getName())));
        }
        return exists(selectOne().from(RuleText.staged(target).as("k")).where(same));
    }

    /** {@code type.field}, as the transport's generated coordinate spells it. */
    private static Field<String> coordinate(Field<String> type, Field<String> fieldName) {
        return type.concat(inline(".")).concat(fieldName);
    }

    /** A string as an SDL string literal, its backslashes and quotes escaped. */
    private static Field<String> quoted(Field<String> value) {
        return inline("\"").concat(replace(replace(value, inline("\\"), inline("\\\\")), inline("\""),
            inline("\\\""))).concat(inline("\""));
    }

    /** {@code column} of the stage read under {@code alias}, by name. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }
}
