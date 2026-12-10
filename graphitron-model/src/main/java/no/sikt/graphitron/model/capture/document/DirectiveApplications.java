package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.derive.EntryDefects;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.SQLDataType;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURED_TAG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_ARGUMENT;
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
 * <p>{@code graphitron_directive_application} is the supertype, its {@code source} saying what each
 * row is read from: the authored applications, written by both stages, the configured tags, the
 * minted keys, the inherited tags and {@code @shareable}, {@code @nodeType}, and the vouchers'
 * {@code @inaccessible} and transport. Only the authored source has a subtype, holding the position
 * an author wrote the application at; every other source's rule fills a {@linkplain RuleText#source
 * stage of its own} that no relation backs, from which the supertype's and the arguments' stages are
 * derived. Each stage deletes the rows of its own slice the stages lack, leaf to root, and merges
 * root to leaf, so a row the reading states again unchanged is not written. The slice is the
 * definition's origin, whatever the source; a key this stage now states that the other wrote, a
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
     * What a directive is beyond its name: its origin, which its arguments and its applications
     * refer to, so a changed origin is a delete and an insert rather than an update
     * under them.
     */
    static final List<Field<?>> DIRECTIVE_IDENTITY = List.of(GRAPHITRON_DIRECTIVE.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE.DIRECTIVE_NAME, GRAPHITRON_DIRECTIVE.ORIGIN);

    /**
     * The directive stage's columns, which both slices' writers stage under, the stage table being
     * shared.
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

    /** The application's key, every source's stage but the transport's keyed by it too. */
    private static final List<Field<?>> APPLICATION_KEY = List.of(GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL);

    /**
     * What an application is beyond its key: its source and its definition's origin, which the authored
     * subtype and the arguments refer to, so a change of either is a delete and an insert.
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

    /** The configured tags' stage, of the {@code CONFIGURED} source. */
    private static final Table<?> CONFIGURED = RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "configured");

    /** The minted keys' stage, of the {@code NODE_KEY} source. */
    private static final Table<?> NODE_KEY = RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "node_key");

    /** The stage of the inherited tags and {@code @shareable}, of the {@code INHERITED} source, both writers filling it. */
    private static final Table<?> INHERITED = RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "inherited");

    /** The stage of {@code @nodeType}, of the {@code NODE_TYPE} source. */
    private static final Table<?> NODE_TYPE = RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "node_type");

    /** The stage of the issuing voucher fields' {@code @inaccessible}, of the {@code VOUCHER_FIELD} source. */
    private static final Table<?> VOUCHER_FIELD = RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "voucher_field");

    /** The accepting types' transport's stage, of the {@code VOUCHER_TRANSPORT} source. */
    private static final Table<?> VOUCHER_TRANSPORT =
        RuleText.source(GRAPHITRON_DIRECTIVE_APPLICATION, "voucher_transport");

    /** What an inherited application inherits, {@code tag} or {@code shareable}, as its rule names it. */
    private static final Field<String> INHERITED_NAME = field(name("INHERITED_NAME"), SQLDataType.VARCHAR);

    /** The inherited stage's columns, both writers staging under them. */
    private static final List<Field<?>> INHERITED_COLUMNS = List.of(GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL, INHERITED_NAME, GRAPHITRON_DIRECTIVE_APPLICATION.DEFINITION_ORIGIN);

    /** The accepting type a transport application sits on, as its rule names it. */
    private static final Field<String> TYPE_NAME = field(name("TYPE_NAME"), SQLDataType.VARCHAR);

    /** The field of the accepting type a transport application sits on, as its rule names it. */
    private static final Field<String> FIELD_NAME = field(name("FIELD_NAME"), SQLDataType.VARCHAR);

    /** The transport stage's columns, every one of them its key. */
    private static final List<Field<?>> TRANSPORT_COLUMNS = List.of(GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME,
        TYPE_NAME, FIELD_NAME, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
        GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL);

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
     * The directives the documents define, the AUTHORED slice: the rule's rows into
     * {@code graphitron_directive}'s stage, and the arguments into theirs. Then the stale rows go,
     * leaf to root: the arguments of this slice the stage lacks, and the directives of this slice the
     * stage lacks by name and origin, a directive taking its arguments and its applications by the
     * cascade. A name a
     * document now defines that the link brought in before is the one row of another origin this
     * deletes, the federation vocabulary standing down on that name in the same reading. Then the
     * stages are merged root to leaf.
     */
    static void definitions(DSLContext dsl, String graph) {
        var t = GRAPHITRON_DIRECTIVE;
        var arg = GRAPHITRON_DIRECTIVE_ARGUMENT;
        RuleText.fill(dsl, t, DIRECTIVE_KEY, DIRECTIVE_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_authored_rule", graph);
        RuleText.fill(dsl, arg, arg.getPrimaryKey().getFields(), ARGUMENT_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_argument_authored_rule", graph);

        RuleText.prune(dsl, arg, ARGUMENT_IDENTITY, arg.ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, t, DIRECTIVE_IDENTITY, t.ORIGIN.eq(AUTHORED).or(stated(t, DIRECTIVE_KEY)), graph);

        RuleText.merge(dsl, t, DIRECTIVE_KEY, DIRECTIVE_IDENTITY, DIRECTIVE_COLUMNS, graph);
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
        var nt = GRAPHITRON_DIRECTIVE_APPLICATION;
        RuleText.fill(dsl, au, AUTHORED_KEY, AUTHORED_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_authored_rule", graph);
        RuleText.fill(dsl, NODE_TYPE, APPLICATION_KEY, APPLICATION_KEY, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_node_type_rule", graph);
        RuleText.fill(dsl, INHERITED, APPLICATION_KEY, INHERITED_COLUMNS, GATHERER, AUTHORED_STAGE,
            "graphitron_directive_application_inherited_authored_rule", graph);
        var s = RuleText.staged(au).as("s");
        var n = RuleText.staged(NODE_TYPE).as("n");
        var i = RuleText.staged(INHERITED).as("i");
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
        RuleText.prune(dsl, au, AUTHORED_IDENTITY, au.DEFINITION_ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, t, APPLICATION_COLUMNS, t.DEFINITION_ORIGIN.eq(AUTHORED).or(stated(t, APPLICATION_KEY)),
            graph);

        RuleText.merge(dsl, t, APPLICATION_KEY, APPLICATION_COLUMNS, APPLICATION_COLUMNS, graph);
        RuleText.merge(dsl, au, AUTHORED_KEY, AUTHORED_IDENTITY, AUTHORED_COLUMNS, graph);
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
        var a = GRAPHITRON_DIRECTIVE_APPLICATION;
        RuleText.fill(dsl, au, AUTHORED_KEY, AUTHORED_COLUMNS, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_authored_federation_rule", graph);
        RuleText.fill(dsl, CONFIGURED, APPLICATION_KEY, APPLICATION_KEY, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_configured_rule", graph);
        RuleText.fill(dsl, NODE_KEY, APPLICATION_KEY, APPLICATION_KEY, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_node_key_rule", graph);
        RuleText.fill(dsl, INHERITED, APPLICATION_KEY, INHERITED_COLUMNS, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_inherited_rule", graph);
        RuleText.fill(dsl, VOUCHER_FIELD, APPLICATION_KEY, APPLICATION_KEY, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_voucher_field_rule", graph);
        RuleText.fill(dsl, VOUCHER_TRANSPORT, TRANSPORT_COLUMNS, TRANSPORT_COLUMNS, GATHERER, FEDERATION_STAGE,
            "graphitron_directive_application_voucher_transport_rule", graph);

        var s = RuleText.staged(au).as("s");
        var c = RuleText.staged(CONFIGURED).as("c");
        var k = RuleText.staged(NODE_KEY).as("k");
        var i = RuleText.staged(INHERITED).as("i");
        var x = RuleText.staged(VOUCHER_TRANSPORT).as("x");
        stageSupertype(dsl, dsl
            .select(at("s", au.GRAPH_NAME), at("s", au.COORDINATE), at("s", au.DIRECTIVE_NAME), at("s", au.ORDINAL),
                inline(AUTHORED), at("s", au.DEFINITION_ORIGIN))
            .from(s)
            .unionAll(minted(dsl, "c", CONFIGURED, "CONFIGURED"))
            .unionAll(minted(dsl, "k", NODE_KEY, "NODE_KEY"))
            .unionAll(inheritedRows(dsl, i))
            .unionAll(minted(dsl, "v", VOUCHER_FIELD, "VOUCHER_FIELD"))
            .unionAll(dsl
                .select(at("x", a.GRAPH_NAME), coordinate(at("x", TYPE_NAME), at("x", FIELD_NAME)),
                    at("x", a.DIRECTIVE_NAME), at("x", a.ORDINAL), inline("VOUCHER_TRANSPORT"), inline(FEDERATION))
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
                .select(at("c", a.GRAPH_NAME), at("c", a.COORDINATE), at("c", a.DIRECTIVE_NAME),
                    at("c", a.ORDINAL), inline("CONFIGURED"), inline(FEDERATION), inline("name"), tag.VALUE_SDL)
                .from(c)
                .join(tag).on(tag.GRAPH_NAME.eq(graph), tag.COORDINATE.eq(at("c", a.COORDINATE)),
                    tag.ORDINAL.eq(at("c", a.ORDINAL))))
            // A minted key's two arguments, as graphitron_minted_key states them.
            .unionAll(dsl
                .select(at("k", a.GRAPH_NAME), at("k", a.COORDINATE), at("k", a.DIRECTIVE_NAME),
                    at("k", a.ORDINAL), inline("NODE_KEY"), inline(FEDERATION), inline("fields"),
                    inline("\"").concat(key.FIELDS).concat(inline("\"")))
                .from(k)
                .join(key).on(key.GRAPH_NAME.eq(graph), key.TYPE_NAME.eq(at("k", a.COORDINATE)),
                    key.ORDINAL.eq(at("k", a.ORDINAL))))
            .unionAll(dsl
                .select(at("k", a.GRAPH_NAME), at("k", a.COORDINATE), at("k", a.DIRECTIVE_NAME),
                    at("k", a.ORDINAL), inline("NODE_KEY"), inline(FEDERATION), inline("resolvable"),
                    when(key.RESOLVABLE.isTrue(), inline("true")).otherwise(inline("false")))
                .from(k)
                .join(key).on(key.GRAPH_NAME.eq(graph), key.TYPE_NAME.eq(at("k", a.COORDINATE)),
                    key.ORDINAL.eq(at("k", a.ORDINAL))))
                // An inherited tag's name; @shareable takes none.
            .unionAll(inheritedArgs(dsl, i, graph))
            // The voucher's @requires names the voucher field, which the router fetches from the
            // issuing subgraph; @external on the voucher field itself takes none.
            .unionAll(dsl
                .select(at("x", a.GRAPH_NAME), coordinate(at("x", TYPE_NAME), at("x", FIELD_NAME)),
                    at("x", a.DIRECTIVE_NAME), at("x", a.ORDINAL), inline("VOUCHER_TRANSPORT"), inline(FEDERATION),
                    inline("fields"), inline("\"internalGraphitronVoucher\""))
                .from(x)
                .join(voucher).on(voucher.GRAPH_NAME.eq(graph),
                    voucher.TYPE_NAME.eq(at("x", TYPE_NAME)))
                .where(voucher.FIELD_NAME.ne(at("x", FIELD_NAME)))));

        var arg = GRAPHITRON_DIRECTIVE_APPLICATION_ARG;
        var t = GRAPHITRON_DIRECTIVE_APPLICATION;
        RuleText.prune(dsl, arg, ARG_IDENTITY, arg.DEFINITION_ORIGIN.eq(FEDERATION), graph);
        RuleText.prune(dsl, au, AUTHORED_IDENTITY, au.DEFINITION_ORIGIN.eq(FEDERATION), graph);
        RuleText.prune(dsl, t, APPLICATION_COLUMNS,
            t.DEFINITION_ORIGIN.eq(FEDERATION).or(stated(t, APPLICATION_KEY)), graph);

        RuleText.merge(dsl, t, APPLICATION_KEY, APPLICATION_COLUMNS, APPLICATION_COLUMNS, graph);
        RuleText.merge(dsl, au, AUTHORED_KEY, AUTHORED_IDENTITY, AUTHORED_COLUMNS, graph);
        RuleText.merge(dsl, arg, ARG_KEY, ARG_IDENTITY, ARG_COLUMNS, graph);
    }

    // ---------------------------------------------------------------------------------------
    // Shared
    // ---------------------------------------------------------------------------------------

    /** The supertype's stage, from the sources' staged rows. */
    private static void stageSupertype(DSLContext dsl, org.jooq.Select<?> rows) {
        RuleText.fill(dsl, GRAPHITRON_DIRECTIVE_APPLICATION, APPLICATION_KEY, APPLICATION_COLUMNS, rows);
    }

    /** A minted source's staged rows under {@code alias}, as the supertype's, of {@code source}. */
    private static org.jooq.Select<org.jooq.Record6<String, String, String, Integer, String, String>> minted(
            DSLContext dsl, String alias, Table<?> stage, String source) {
        return dsl
            .select(at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.GRAPH_NAME),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.COORDINATE),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.DIRECTIVE_NAME),
                at(alias, GRAPHITRON_DIRECTIVE_APPLICATION.ORDINAL), inline(source), inline(FEDERATION))
            .from(RuleText.staged(stage).as(alias));
    }

    /** The inherited source's staged rows under {@code i}, as the supertype's, of their own origin. */
    private static org.jooq.Select<org.jooq.Record6<String, String, String, Integer, String, String>> inheritedRows(
            DSLContext dsl, Table<?> i) {
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION;
        return dsl
            .select(at("i", ih.GRAPH_NAME), at("i", ih.COORDINATE), at("i", ih.DIRECTIVE_NAME), at("i", ih.ORDINAL),
                inline("INHERITED"), at("i", ih.DEFINITION_ORIGIN))
            .from(i);
    }

    /** An inherited tag's name argument, off the inherited source's staged rows under {@code i}. */
    private static org.jooq.Select<org.jooq.Record8<String, String, String, Integer, String, String, String, String>>
            inheritedArgs(DSLContext dsl, Table<?> i, String graph) {
        var ih = GRAPHITRON_DIRECTIVE_APPLICATION;
        var inherited = GRAPHITRON_INHERITED_DIRECTIVE;
        return dsl
            .select(at("i", ih.GRAPH_NAME), at("i", ih.COORDINATE), at("i", ih.DIRECTIVE_NAME),
                at("i", ih.ORDINAL), inline("INHERITED"), at("i", ih.DEFINITION_ORIGIN), inline("name"),
                inherited.VALUE_SDL)
            .from(i)
            .join(inherited).on(inherited.GRAPH_NAME.eq(graph),
                inherited.TYPE_NAME.eq(at("i", ih.COORDINATE)),
                inherited.DIRECTIVE_NAME.eq(at("i", INHERITED_NAME)),
                inherited.ORDINAL.eq(at("i", ih.ORDINAL)))
            .where(inherited.DIRECTIVE_NAME.eq("tag"));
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
