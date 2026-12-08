package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_AUTHORED;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * The directives the graph's documents define and the applications of them, as the
 * {@code directive-applications} stage of the graphitron gatherer's anchor phase.
 *
 * <p>The definitions come first: the AUTHORED slice of {@code graphitron_directive}, its subtype
 * {@code graphitron_directive_authored} and their arguments, read from what the documents define,
 * the bundled vocabulary and the specification documents included. {@link FederationVocabulary}
 * writes the FEDERATION slice once the link's imports are chosen.
 */
public final class DirectiveApplications {

    private DirectiveApplications() {}

    /** The gatherer and stage whose folder this stage's rules are read from. */
    private static final String GATHERER = "graphitron";
    private static final String STAGE = "directive-applications";

    private static final String AUTHORED = "AUTHORED";

    /** The directive's key. */
    static final List<Field<?>> DIRECTIVE_KEY =
        List.of(GRAPHITRON_DIRECTIVE.GRAPH_NAME, GRAPHITRON_DIRECTIVE.DIRECTIVE_NAME);

    /**
     * What a directive is beyond its name: its origin, which its subtype and its arguments refer to,
     * so a changed origin is a delete and an insert rather than an update under them.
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

    private static final List<Field<?>> AUTHORED_KEY =
        List.of(GRAPHITRON_DIRECTIVE_AUTHORED.GRAPH_NAME, GRAPHITRON_DIRECTIVE_AUTHORED.DIRECTIVE_NAME);

    /** The stage: the definitions the documents state, then the applications of them. */
    public static void authored(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        definitions(dsl, graph);
        MacroExpansion.directives(dsl, graph, touchedAt);
    }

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
        RuleText.fill(dsl, a, DIRECTIVE_KEY, DIRECTIVE_COLUMNS, GATHERER, STAGE,
            "graphitron_directive_authored_rule", graph);
        RuleText.fill(dsl, t, DIRECTIVE_KEY, DIRECTIVE_COLUMNS, dsl
            .select(at(t.GRAPH_NAME), at(t.DIRECTIVE_NAME), at(t.ORIGIN), at(t.REPEATABLE), at(t.DESCRIPTION))
            .from(RuleText.staged(a).as("a")));
        RuleText.fill(dsl, arg, arg.getPrimaryKey().getFields(), ARGUMENT_COLUMNS, GATHERER, STAGE,
            "graphitron_directive_argument_authored_rule", graph);

        RuleText.prune(dsl, arg, ARGUMENT_IDENTITY, arg.ORIGIN.eq(AUTHORED), graph);
        RuleText.prune(dsl, a, AUTHORED_KEY, noCondition(), graph);
        var stated = selectOne().from(RuleText.staged(t).as("k"))
            .where(field(name("k", t.GRAPH_NAME.getName()), String.class).eq(t.GRAPH_NAME),
                field(name("k", t.DIRECTIVE_NAME.getName()), String.class).eq(t.DIRECTIVE_NAME));
        RuleText.prune(dsl, t, DIRECTIVE_IDENTITY, t.ORIGIN.eq(AUTHORED).or(exists(stated)), graph);

        RuleText.merge(dsl, t, DIRECTIVE_KEY, DIRECTIVE_IDENTITY, DIRECTIVE_COLUMNS, graph);
        RuleText.merge(dsl, a, AUTHORED_KEY, AUTHORED_KEY, AUTHORED_KEY, graph);
        RuleText.merge(dsl, arg, arg.getPrimaryKey().getFields(), ARGUMENT_IDENTITY, ARGUMENT_COLUMNS, graph);
    }

    /** {@code column} of the stage read under the alias {@code a}, by name. */
    private static <T> Field<T> at(Field<T> column) {
        return field(name("a", column.getName()), column.getDataType());
    }
}
