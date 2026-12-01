package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.derive.EntryDefects;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_FEDERATION;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * The writer of the graph's composed vocabulary: the federation definitions its link brings in under
 * the names the graph sees, the directives it declares with their arguments, and the federation
 * types, as the set of {@code graphitron_type} the link adds.
 *
 * <p>The last step of the graphitron-ast anchor, after the link's imports, since what a definition
 * is called depends on them and the imports on what the mint applied. Every graph gets its directives,
 * a graph with no link its written ones alone. Marked and swept per graph on the reading's instant.
 * The federation types are elements like any other, of origin {@code FEDERATION} in
 * {@code graphitron_type}: this step marks and sweeps them, and {@link MacroExpansion}'s sweep
 * leaves them be. A name an author or the mint holds stays theirs.
 */
final class FederationVocabulary {

    private FederationVocabulary() {}

    static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        definitions(dsl, graph, touchedAt);
        directives(dsl, graph, touchedAt);
        arguments(dsl, graph, touchedAt);
        types(dsl, graph, touchedAt);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.FEDERATION_VOCABULARY);
    }

    private static void definitions(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_FEDERATION_DEFINITION;
        // Not upserted: a local name is unique in the graph, and an import alias handed on gives a
        // local name to another definition, which an upsert on the name would meet as a conflict.
        // So the rows the rule no longer states go first, then the rows it states that are not
        // there; a row the rule still states is left as it is.
        List<Field<?>> stated = List.of(t.GRAPH_NAME, t.NAME, t.LOCAL_NAME, t.KIND, t.SOURCE_NAME, t.VERSION);
        var rule = RuleText.table("graphitron", "federation-vocabulary", "graphitron_federation_definition_rule",
            graph, touchedAt).as("r");
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .andNotExists(selectOne().from(rule).where(RuleText.sameRow(stated, t, "r")))
            .execute();
        var present = t.as("present");
        List<Field<?>> written = new java.util.ArrayList<>(stated);
        written.add(t.TOUCHED_AT);
        dsl.insertInto(t).columns(written)
            .select(select(RuleText.columns(written, "r")).from(rule)
                .whereNotExists(selectOne().from(present)
                    .where(present.GRAPH_NAME.eq(graph)).and(RuleText.sameRow(stated, present, "r"))))
            .execute();
    }

    private static void directives(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_DIRECTIVE;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.DIRECTIVE_NAME, t.ORIGIN, t.REPEATABLE, t.DESCRIPTION, t.TOUCHED_AT),
            "graphitron", "federation-vocabulary", "graphitron_directive_rule", graph, touchedAt);
        // A directive the graph stopped declaring takes its arguments by cascade.
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    private static void arguments(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_DIRECTIVE_ARGUMENT;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.DIRECTIVE_NAME, t.ARGUMENT_NAME, t.ORDINAL, t.TYPE_SDL, t.NAMED_TYPE,
                t.NON_NULL, t.IS_LIST, t.ITEM_NON_NULL, t.DEFAULT_VALUE_SDL, t.DESCRIPTION,
                t.TOUCHED_AT),
            "graphitron", "federation-vocabulary", "graphitron_directive_argument_rule", graph, touchedAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    private static void types(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var f = GRAPHITRON_TYPE_FEDERATION;
        var e = GRAPHITRON_ELEMENT;
        var t = GRAPHITRON_TYPE;
        // A federation type this stage wrote before takes this reading's mark; a name the author or
        // a macro holds stays theirs.
        var owned = GRAPHITRON_TYPE.as("owned");
        dsl.update(e)
            .set(e.TOUCHED_AT, touchedAt)
            .where(e.GRAPH_NAME.eq(graph))
            .and(exists(selectOne().from(f)
                .where(f.GRAPH_NAME.eq(e.GRAPH_NAME), f.COORDINATE.eq(e.COORDINATE))))
            .and(exists(selectOne().from(owned)
                .where(owned.GRAPH_NAME.eq(e.GRAPH_NAME), owned.COORDINATE.eq(e.COORDINATE),
                    owned.ORIGIN.eq("FEDERATION"))))
            .execute();
        dsl.insertInto(e)
            .columns(e.GRAPH_NAME, e.COORDINATE, e.ELEMENT_KIND, e.TOUCHED_AT)
            .select(dsl.select(f.GRAPH_NAME, f.COORDINATE, inline("NAMED_TYPE"), val(touchedAt, e.TOUCHED_AT))
                .from(f)
                .where(f.GRAPH_NAME.eq(graph))
                .and(notExists(selectOne().from(e)
                    .where(e.GRAPH_NAME.eq(f.GRAPH_NAME)).and(e.COORDINATE.eq(f.COORDINATE)))))
            .execute();
        dsl.insertInto(t)
            .columns(t.GRAPH_NAME, t.TYPE_NAME, t.KIND, t.ORIGIN, t.DESCRIPTION)
            .select(dsl.select(f.GRAPH_NAME, f.TYPE_NAME, f.KIND, inline("FEDERATION"),
                    f.DESCRIPTION)
                .from(f)
                .where(f.GRAPH_NAME.eq(graph))
                .and(notExists(selectOne().from(t)
                    .where(t.GRAPH_NAME.eq(f.GRAPH_NAME)).and(t.TYPE_NAME.eq(f.TYPE_NAME)))))
            .execute();
        // The federation types this reading no longer imports, type before element.
        var stale = dsl.select(t.COORDINATE)
            .from(t)
            .join(e).on(e.GRAPH_NAME.eq(t.GRAPH_NAME), e.COORDINATE.eq(t.COORDINATE))
            .where(t.GRAPH_NAME.eq(graph), t.ORIGIN.eq("FEDERATION"), e.TOUCHED_AT.ne(touchedAt))
            .fetchSet(t.COORDINATE);
        if (!stale.isEmpty()) {
            dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.COORDINATE.in(stale)).execute();
            dsl.deleteFrom(e).where(e.GRAPH_NAME.eq(graph)).and(e.COORDINATE.in(stale)).execute();
        }
    }
}
