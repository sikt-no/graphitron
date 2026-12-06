package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.derive.EntryDefects;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_CODE_REFERENCE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE_OVERLOAD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CODE_REFERENCE_RESOLUTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERROR_HANDLER_SOURCE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_VALUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ELEMENT_FIELD;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.when;

/**
 * The writer of {@code graphitron_code_reference}: every written Java code reference, where it sits
 * and what it names, by name; then the methods the classpath answers for it.
 *
 * <p>A step of the graphitron anchor, which runs after the classpath has been read and declares
 * {@code code} upstream of it. Where a reference sits is climbed from the transcription: the value's
 * holder is the applied argument at any depth, the argument's parent the application, and the
 * application's parent the element. The {@code @externalField} default, the field's own name where
 * no method is written, is applied here once, so a rule judging a reference reads it off the row.
 *
 * <p>Keyed by the reference's names, its application and what it was written under in it, so an
 * edit above it in the file changes no row; where it was written rides along for a defect to point
 * at, through a copy of the entry's key that the entry's delete nulls rather than deleting the row.
 * Then {@code graphitron_code_reference_overload}, each method a reference's name denotes, and from
 * it {@code graphitron_code_reference_resolution}, each reference's one method. Last, the stage
 * writes its own defects, a resolution the directive cannot call, from
 * {@code graphitron_code_reference_entry_defect_rule}.
 *
 * <p>A reference resolves only where the count off its overloads is one: the class is the one the
 * graph resolves the name to in {@code code_classpath_class}, the first entry on its classpath
 * declaring it, and the count is per reference, so a name two overloads answer resolves to none,
 * which the entry defects report. Staged: a row the reading derives again unchanged is not written,
 * and one it no longer derives goes.
 */
final class GraphitronCodeReferences {

    private GraphitronCodeReferences() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var r = GRAPHITRON_AST_CODE_REFERENCE_ENTRY;
        var v = GRAPHQL_AST_VALUE_ENTRY;
        var arg = GRAPHQL_AST_ENTRY.as("arg");
        var da = GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
        var an = GRAPHQL_AST_ENTRY.as("an");
        var el = GRAPHQL_AST_ELEMENT_ENTRY;
        var app = GRAPHQL_DIRECTIVE_APPLICATION;
        var ef = GRAPHQL_ELEMENT_FIELD;
        var t = GRAPHITRON_CODE_REFERENCE;

        // The names the reference was written under, spelled: the argument, its index in the
        // argument's list, its index in a path below it.
        Field<String> owner = r.ARGUMENT_NAME
            .concat(when(r.ARGUMENT_INDEX.isNotNull(),
                inline(".").concat(r.ARGUMENT_INDEX.cast(String.class))).otherwise(inline("")))
            .concat(when(r.PATH_INDEX.isNotNull(),
                inline(".path.").concat(r.PATH_INDEX.cast(String.class))).otherwise(inline("")));
        Field<String> kind = when(r.ARGUMENT_INDEX.isNull(), inline("ROOT"))
            .when(r.ARGUMENT_NAME.eq("path"), inline("PATH_ELEMENT"))
            .when(r.ARGUMENT_NAME.eq("fields"), inline("ORDER_FIELD_PATH"))
            .when(r.ARGUMENT_NAME.eq("routes"), inline("ROUTE_PATH"));
        // The one site whose omitted method has a default: an @externalField names its field.
        Field<String> namedMethod = coalesce(r.METHOD,
            when(da.NAME.eq("externalField"), ef.FIELD_NAME));

        // Aliased to the target's names, so the fill below reads each by the column it fills.
        var site = dsl.select(r.GRAPH_NAME, el.COORDINATE, da.NAME.as(t.DIRECTIVE_NAME.getName()),
                app.ORDINAL, owner.as(t.OWNER.getName()), kind.as(t.KIND.getName()),
                r.SOURCE_NAME, r.SOURCE_LINE, r.SOURCE_COLUMN, ef.TYPE_NAME, ef.FIELD_NAME,
                r.CLASS_NAME, namedMethod.as(t.NAMED_METHOD.getName()))
            .from(r)
            .join(v).on(v.GRAPH_NAME.eq(r.GRAPH_NAME), v.SOURCE_NAME.eq(r.SOURCE_NAME),
                v.SOURCE_LINE.eq(r.SOURCE_LINE), v.SOURCE_COLUMN.eq(r.SOURCE_COLUMN))
            .join(arg).on(arg.GRAPH_NAME.eq(v.GRAPH_NAME), arg.SOURCE_NAME.eq(v.SOURCE_NAME),
                arg.SOURCE_LINE.eq(v.HOLDER_LINE), arg.SOURCE_COLUMN.eq(v.HOLDER_COLUMN))
            .join(da).on(da.GRAPH_NAME.eq(arg.GRAPH_NAME), da.SOURCE_NAME.eq(arg.SOURCE_NAME),
                da.SOURCE_LINE.eq(arg.PARENT_LINE), da.SOURCE_COLUMN.eq(arg.PARENT_COLUMN))
            .join(an).on(an.GRAPH_NAME.eq(da.GRAPH_NAME), an.SOURCE_NAME.eq(da.SOURCE_NAME),
                an.SOURCE_LINE.eq(da.SOURCE_LINE), an.SOURCE_COLUMN.eq(da.SOURCE_COLUMN))
            .join(el).on(el.GRAPH_NAME.eq(an.GRAPH_NAME), el.SOURCE_NAME.eq(an.SOURCE_NAME),
                el.SOURCE_LINE.eq(an.PARENT_LINE), el.SOURCE_COLUMN.eq(an.PARENT_COLUMN))
            // The application anchored: where it was written names its directive and ordinal.
            .join(app).on(app.GRAPH_NAME.eq(da.GRAPH_NAME), app.SOURCE_NAME.eq(da.SOURCE_NAME),
                app.SOURCE_LINE.eq(da.SOURCE_LINE), app.SOURCE_COLUMN.eq(da.SOURCE_COLUMN))
            .leftJoin(ef).on(ef.GRAPH_NAME.eq(el.GRAPH_NAME), ef.COORDINATE.eq(el.COORDINATE))
            .where(r.GRAPH_NAME.eq(graph))
            // A method a fields element of an ordering names is refused, SORT_KEY_METHOD, so it is no
            // reference anything resolves.
            .and(r.ARGUMENT_INDEX.isNull().or(r.ARGUMENT_NAME.ne("fields")).or(r.PATH_INDEX.isNotNull()))
            .asTable("site");

        // The written references, the copy of the entry's key beside where each was written.
        var columns = List.<Field<?>>of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.KIND,
            t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TYPE_NAME, t.FIELD_NAME,
            t.CLASS_NAME, t.NAMED_METHOD,
            t.ENTRY_GRAPH_REF, t.ENTRY_SOURCE_REF, t.ENTRY_LINE_REF, t.ENTRY_COLUMN_REF);
        RuleText.fill(dsl, t, t.getPrimaryKey().getFields(), columns, dsl.selectDistinct(
                site.field(t.GRAPH_NAME), site.field(t.COORDINATE),
                site.field(t.DIRECTIVE_NAME), site.field(t.ORDINAL),
                site.field(t.OWNER), site.field(t.KIND),
                site.field(t.SOURCE_NAME), site.field(t.SOURCE_LINE),
                site.field(t.SOURCE_COLUMN), site.field(t.TYPE_NAME),
                site.field(t.FIELD_NAME), site.field(t.CLASS_NAME),
                site.field(t.NAMED_METHOD),
                site.field(t.GRAPH_NAME), site.field(t.SOURCE_NAME),
                site.field(t.SOURCE_LINE), site.field(t.SOURCE_COLUMN))
            .from(site));
        RuleText.prune(dsl, t, t.getPrimaryKey().getFields(), noCondition(), graph);
        RuleText.merge(dsl, t, t.getPrimaryKey().getFields(), t.getPrimaryKey().getFields(), columns, graph);

        overloads(dsl, graph);
        resolutions(dsl, graph);

        handlerSources(dsl, graph);

        // Last, the stage's own codes: a reference resolving to no one method or to one its
        // directive cannot call, overloads disagreeing in shape, and a service holder nothing builds.
        EntryDefects.derive(dsl, graph, EntryDefects.CODE_REFERENCES);
    }

    /**
     * Each method a reference's name denotes on the class the graph resolves it to, from its rule,
     * off the references just merged: the overload set every candidate rule, the resolution and the
     * call parameter tables read. Staged, so an overload no reference names any longer loses its row.
     */
    private static void overloads(DSLContext dsl, String graph) {
        var t = GRAPHITRON_CODE_REFERENCE_OVERLOAD;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.DESCRIPTOR,
                t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME),
            noCondition(), "graphitron", "code-references", "graphitron_code_reference_overload_rule", graph);
    }

    /**
     * Each reference's one method, its one overload where it has exactly one, from its rule, off the
     * overloads just merged. Staged, so a reference whose name came to answer none or several loses
     * its row.
     */
    private static void resolutions(DSLContext dsl, String graph) {
        var t = GRAPHITRON_CODE_REFERENCE_RESOLUTION;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.DESCRIPTOR,
                t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME),
            noCondition(), "graphitron", "code-references", "graphitron_code_reference_resolution_rule", graph);
    }

    /**
     * The class backing each {@code @error} handler's fields, from its rule: a class the graph
     * resolves, or graphql-java's contract. Staged, so a handler whose class the graph no longer
     * resolves loses its row.
     */
    private static void handlerSources(DSLContext dsl, String graph) {
        var t = GRAPHITRON_ERROR_HANDLER_SOURCE;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.KIND, t.CLASS_NAME,
                t.CLASS_SOURCE_NAME),
            noCondition(), "graphitron", "code-references", "graphitron_error_handler_source_rule", graph);
    }
}
