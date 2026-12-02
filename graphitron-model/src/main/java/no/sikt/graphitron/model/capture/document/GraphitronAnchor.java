package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record3;
import org.jooq.Select;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_INPUT_VALUE_DEPRECATED_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_INPUT_FIELD_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEPRECATED;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_DECLARATION;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.val;

/**
 * Derives graphitron's own anchors from the rows the same reading wrote.
 *
 * <p>The sibling of the anchoring step in {@link GraphQLAstCapture}: each anchor staged from
 * selects, run once the corpus has been read because what a directive is cannot be settled by any
 * one file. Nothing is read into Java and written back, and nothing is decided here.
 *
 * <h2>Deprecation, which is one fact with two markers</h2>
 *
 * <p>GraphQL forbids the deprecation directive on a directive definition and admits it on that
 * definition's arguments, so graphitron says the first with a token in the description and the
 * second with the directive GraphQL gives it. A consumer asking whether something is deprecated
 * should not have to know which of the two marked it, and these relations are what save it from
 * knowing: told apart by which relation a row is in rather than by a column, because no site
 * admits both.
 *
 * <p>The three deprecation relations differ in how far the resolution reaches. The
 * directive-argument one is the one thing the {@code graphql_} anchors deliberately do not offer:
 * a directive applied to a directive definition's own argument reaches no applied-directive anchor,
 * an argument of a definition not being a schema element and a coordinate for one being a spelling
 * the specification does not have. The input-field one does have such an anchor and is derived here
 * anyway, because that anchor carries the reason as the rendered literal and a reader taking it
 * from there would be re-reading SDL for the text.
 */
public final class GraphitronAnchor {

    private GraphitronAnchor() {}

    /**
     * graphitron's docstring deprecation marker: the token in a description, matched on a word
     * boundary so a mid-word occurrence such as {@code my@deprecated} does not mark anything.
     * The same expression the walk this replaces applies, and it is applied here rather than at a
     * reader because finding it is a decode and a decode belongs at capture.
     */
    private static final String DEPRECATED_TOKEN = "(?<![A-Za-z0-9])@deprecated\\b";

    /**
     * Makes {@code graph}'s graphitron anchors be what its rows now say: the three deprecations
     * staged as one, so a marker the reading finds again unchanged is not written and one the corpus
     * stopped carrying goes.
     */
    public static void write(DSLContext dsl, String graph) {
        var t = GRAPHITRON_DEPRECATED;
        List<Field<?>> columns = List.of(t.GRAPH_NAME, t.COORDINATE, t.REASON);
        RuleText.fill(dsl, t, t.getPrimaryKey().getFields(), columns, deprecatedDirectives(dsl, graph)
            .unionAll(deprecatedDirectiveArguments(dsl, graph))
            .unionAll(deprecatedInputFields(dsl, graph)));
        RuleText.prune(dsl, t, t.getPrimaryKey().getFields(), noCondition(), graph);
        RuleText.merge(dsl, t, t.getPrimaryKey().getFields(), t.getPrimaryKey().getFields(), columns, graph);
    }

    /**
     * A directive whose description carries the token. Read off {@code graphql_directive} rather
     * than off the definition entries, because the anchor beside it has already settled which of
     * several documents' declarations the corpus honours, and asking that question twice is how the
     * two would come to disagree.
     */
    private static Select<Record3<String, String, String>> deprecatedDirectives(DSLContext dsl, String graph) {
        var d = GRAPHQL_DIRECTIVE;
        var t = GRAPHITRON_DEPRECATED;
        return dsl
            .select(val(graph, t.GRAPH_NAME), concat(inline("@"), d.DIRECTIVE_NAME), d.DESCRIPTION)
            .from(d)
            .where(d.GRAPH_NAME.eq(graph))
            .and(d.DESCRIPTION.isNotNull())
            .and(condition("regexp_like({0}, {1})", d.DESCRIPTION, inline(DEPRECATED_TOKEN)));
    }

    /**
     * An argument of a declared directive carrying the native marker. Two parent hops resolve the
     * entry to its coordinate: the application's parent is the formal argument, and that argument's
     * parent is the definition that declares it, both recorded by the AST relations as positions in
     * one file. A reason the author omitted is stored as the empty string, the absence a reader
     * cares about being the absence of the row.
     */
    private static Select<Record3<String, String, String>> deprecatedDirectiveArguments(DSLContext dsl,
                                                                                    String graph) {
        var e = GRAPHITRON_AST_INPUT_VALUE_DEPRECATED_ENTRY;
        var a = GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
        var d = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        var applied = GRAPHQL_AST_ENTRY;
        var t = GRAPHITRON_DEPRECATED;
        return dsl
            .selectDistinct(val(graph, t.GRAPH_NAME),
                concat(inline("@"), d.NAME, inline("("), a.NAME, inline(":)")),
                coalesce(e.REASON, inline("")))
            .from(e)
            .join(applied)
            .on(applied.GRAPH_NAME.eq(e.GRAPH_NAME))
            .and(applied.SOURCE_NAME.eq(e.SOURCE_NAME))
            .and(applied.SOURCE_LINE.eq(e.SOURCE_LINE))
            .and(applied.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
            .join(a)
            .on(a.GRAPH_NAME.eq(applied.GRAPH_NAME))
            .and(a.SOURCE_NAME.eq(applied.SOURCE_NAME))
            .and(a.SOURCE_LINE.eq(applied.PARENT_LINE))
            .and(a.SOURCE_COLUMN.eq(applied.PARENT_COLUMN))
            .join(d)
            .on(d.GRAPH_NAME.eq(a.GRAPH_NAME))
            .and(d.SOURCE_NAME.eq(a.SOURCE_NAME))
            .and(d.SOURCE_LINE.eq(a.PARENT_LINE))
            .and(d.SOURCE_COLUMN.eq(a.PARENT_COLUMN))
            .where(e.GRAPH_NAME.eq(graph));
    }

    /**
     * A field of an input object carrying the native marker. One parent hop, where the argument arm
     * takes two: an input field's parent is the type declaring it, and that declaration carries the
     * type name the coordinate needs.
     *
     * <p>This coordinate does have an applied-directive anchor, unlike a directive definition's
     * argument, so the fact could be read from there. It is derived here because that anchor holds
     * the reason as the rendered literal and a reader taking it from there would be re-reading SDL
     * for the text. One decode, three resolutions, and no consumer parses anything.
     */
    private static Select<Record3<String, String, String>> deprecatedInputFields(DSLContext dsl,
                                                                             String graph) {
        var e = GRAPHITRON_AST_INPUT_VALUE_DEPRECATED_ENTRY;
        var f = GRAPHQL_AST_INPUT_FIELD_ENTRY;
        var applied = GRAPHQL_AST_ENTRY;
        var t = GRAPHITRON_DEPRECATED;
        return dsl
            .selectDistinct(val(graph, t.GRAPH_NAME),
                concat(f.TYPE_NAME, inline("."), f.NAME),
                coalesce(e.REASON, inline("")))
            .from(e)
            .join(applied)
            .on(applied.GRAPH_NAME.eq(e.GRAPH_NAME))
            .and(applied.SOURCE_NAME.eq(e.SOURCE_NAME))
            .and(applied.SOURCE_LINE.eq(e.SOURCE_LINE))
            .and(applied.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
            .join(f)
            .on(f.GRAPH_NAME.eq(applied.GRAPH_NAME))
            .and(f.SOURCE_NAME.eq(applied.SOURCE_NAME))
            .and(f.SOURCE_LINE.eq(applied.PARENT_LINE))
            .and(f.SOURCE_COLUMN.eq(applied.PARENT_COLUMN))
            .where(e.GRAPH_NAME.eq(graph));
    }
}
