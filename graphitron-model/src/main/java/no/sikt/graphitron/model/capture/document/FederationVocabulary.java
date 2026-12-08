package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.derive.EntryDefects;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_FEDERATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_DEFINITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_FEDERATION;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of the graph's composed federation vocabulary: the federation definitions its link
 * brings in under the names the graph sees, the directives of them with their arguments, as the
 * FEDERATION slice of {@code graphitron_directive} and its subtype, and the federation types, as the
 * set of {@code graphitron_type} the link adds.
 *
 * <p>After the link's imports, since what a definition is called depends on them and the imports on
 * what the mint applies. The directives a document defines are {@link DirectiveApplications}' slice,
 * written ahead of this one; a name a document defines stays the document's. The definitions, the
 * directives, their arguments and the types are staged, each written only where it changed. The federation types are elements like
 * any other, of origin {@code FEDERATION} in {@code graphitron_element} and {@code graphitron_type},
 * with a subtype of their own,
 * {@code graphitron_type_federation}: this step stages, deletes and merges that slice, and
 * {@link MacroExpansion} its own. A name an author or the mint holds stays theirs: this step leaves
 * it out, and where an author has just declared one this slice held, the expansion's stage, running
 * first, has already deleted the federation row it replaces.
 */
final class FederationVocabulary {

    private FederationVocabulary() {}

    static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        definitions(dsl, graph);
        directives(dsl, graph);
        arguments(dsl, graph);
        types(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.FEDERATION_VOCABULARY);
    }

    /**
     * The definitions, staged and never updated in place: a local name is unique in the graph, and an
     * import alias handed on gives a local name to another definition, which an update on the name
     * would meet as a conflict. So a row whose columns the reading no longer states is deleted before
     * the rows it states that are not there are inserted.
     */
    private static void definitions(DSLContext dsl, String graph) {
        var t = GRAPHITRON_FEDERATION_DEFINITION;
        List<Field<?>> stated = List.of(t.GRAPH_NAME, t.NAME, t.LOCAL_NAME, t.KIND, t.SOURCE_NAME, t.VERSION);
        RuleText.fill(dsl, t, t.getPrimaryKey().getFields(), stated, "graphitron", "federation-vocabulary",
            "graphitron_federation_definition_rule", graph);
        RuleText.prune(dsl, t, stated, noCondition(), graph);
        RuleText.merge(dsl, t, t.getPrimaryKey().getFields(), stated, stated, graph);
    }

    /**
     * The directives the link brings in, the FEDERATION slice of {@code graphitron_directive},
     * staged subtype first: the rule's rows into {@code graphitron_directive_federation}'s stage, the
     * supertype's derived from them; then this slice's stale rows deleted, the subtype going with its
     * directive by the cascade and an application of a directive the graph stopped declaring with it,
     * and the stages merged root to leaf. A definition {@link #definitions} replaced has already taken
     * its subtype row by the cascade, and the subtype's merge writes it again; the supertype row, and
     * so every application of it, stands.
     */
    private static void directives(DSLContext dsl, String graph) {
        var t = GRAPHITRON_DIRECTIVE;
        var f = GRAPHITRON_DIRECTIVE_FEDERATION;
        RuleText.fill(dsl, f, DirectiveApplications.DIRECTIVE_KEY, DirectiveApplications.DIRECTIVE_COLUMNS,
            "graphitron", "federation-vocabulary", "graphitron_directive_rule", graph);
        RuleText.fill(dsl, t, DirectiveApplications.DIRECTIVE_KEY, DirectiveApplications.DIRECTIVE_COLUMNS, dsl
            .select(at(t.GRAPH_NAME), at(t.DIRECTIVE_NAME), at(t.ORIGIN), at(t.REPEATABLE), at(t.DESCRIPTION))
            .from(RuleText.staged(f).as("f")));
        RuleText.prune(dsl, f, List.of(f.GRAPH_NAME, f.DIRECTIVE_NAME), noCondition(), graph);
        RuleText.prune(dsl, t, DirectiveApplications.DIRECTIVE_IDENTITY, t.ORIGIN.eq(FEDERATION), graph);
        RuleText.merge(dsl, t, DirectiveApplications.DIRECTIVE_KEY, DirectiveApplications.DIRECTIVE_IDENTITY,
            DirectiveApplications.DIRECTIVE_COLUMNS, graph);
        var subtype = List.<Field<?>>of(f.GRAPH_NAME, f.DIRECTIVE_NAME);
        RuleText.merge(dsl, f, subtype, subtype, subtype, graph);
    }

    /**
     * The arguments of the directives the link brings in, staged within the FEDERATION slice: an
     * argument the reading states again unchanged is not written, and one it no longer states goes.
     */
    private static void arguments(DSLContext dsl, String graph) {
        var t = GRAPHITRON_DIRECTIVE_ARGUMENT;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(), DirectiveApplications.ARGUMENT_COLUMNS,
            t.ORIGIN.eq(FEDERATION), "graphitron", "federation-vocabulary", "graphitron_directive_argument_rule",
            graph);
    }

    private static final List<Field<?>> TYPE_KEY = List.of(GRAPHITRON_TYPE.GRAPH_NAME, GRAPHITRON_TYPE.TYPE_NAME);

    /**
     * What a type is beyond its name, on {@link MacroExpansion}'s terms: a changed kind is a delete
     * and an insert.
     */
    private static final List<Field<?>> TYPE_IDENTITY = List.of(GRAPHITRON_TYPE.GRAPH_NAME,
        GRAPHITRON_TYPE.TYPE_NAME, GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.ORIGIN);

    /** The type stage's columns, {@link MacroExpansion}'s the same: the two share the stage table. */
    private static final List<Field<?>> TYPE_COLUMNS = List.of(GRAPHITRON_TYPE.GRAPH_NAME,
        GRAPHITRON_TYPE.TYPE_NAME, GRAPHITRON_TYPE.ORIGIN, GRAPHITRON_TYPE.KIND, GRAPHITRON_TYPE.DESCRIPTION);

    private static final List<Field<?>> ELEMENT_KEY =
        List.of(GRAPHITRON_ELEMENT.GRAPH_NAME, GRAPHITRON_ELEMENT.COORDINATE);

    /** The element stage's columns, {@link MacroExpansion}'s the same: the two share the stage table. */
    private static final List<Field<?>> ELEMENT_COLUMNS = List.of(GRAPHITRON_ELEMENT.GRAPH_NAME,
        GRAPHITRON_ELEMENT.COORDINATE, GRAPHITRON_ELEMENT.ELEMENT_KIND, GRAPHITRON_ELEMENT.ORIGIN);

    private static final List<Field<?>> FEDERATION_KEY =
        List.of(GRAPHITRON_TYPE_FEDERATION.GRAPH_NAME, GRAPHITRON_TYPE_FEDERATION.TYPE_NAME);

    private static final List<Field<?>> FEDERATION_COLUMNS = List.of(GRAPHITRON_TYPE_FEDERATION.GRAPH_NAME,
        GRAPHITRON_TYPE_FEDERATION.TYPE_NAME, GRAPHITRON_TYPE_FEDERATION.ORIGIN);

    /**
     * The federation types, the element family's {@code FEDERATION} slice, staged subtypes first: the
     * rule's rows into {@code graphitron_type_federation}'s stage, a name an author or the mint holds
     * left out, the type and element stages derived from them; then this slice's stale types and
     * elements deleted, a type's subtype going with it by the cascade, and the stages merged root to
     * leaf. Nothing outside the slice is read for deletion or written.
     */
    private static void types(DSLContext dsl, String graph) {
        var t = GRAPHITRON_TYPE;
        var e = GRAPHITRON_ELEMENT;
        RuleText.fill(dsl, GRAPHITRON_TYPE_FEDERATION, TYPE_KEY, TYPE_COLUMNS, "graphitron",
            "federation-vocabulary", "graphitron_type_federation_rule", graph);
        RuleText.fill(dsl, t, TYPE_KEY, TYPE_COLUMNS, dsl
            .select(at(t.GRAPH_NAME), at(t.TYPE_NAME), at(t.ORIGIN), at(t.KIND), at(t.DESCRIPTION))
            .from(RuleText.staged(GRAPHITRON_TYPE_FEDERATION).as("f")));
        RuleText.fill(dsl, e, ELEMENT_KEY, ELEMENT_COLUMNS, dsl
            .select(at(t.GRAPH_NAME), at(t.TYPE_NAME), inline("NAMED_TYPE"), at(t.ORIGIN))
            .from(RuleText.staged(GRAPHITRON_TYPE_FEDERATION).as("f")));
        RuleText.prune(dsl, t, TYPE_IDENTITY, t.ORIGIN.eq(FEDERATION), graph);
        RuleText.prune(dsl, e, ELEMENT_KEY, e.ORIGIN.eq(FEDERATION), graph);
        RuleText.merge(dsl, e, ELEMENT_KEY, ELEMENT_KEY, ELEMENT_COLUMNS, graph);
        RuleText.merge(dsl, t, TYPE_KEY, TYPE_IDENTITY, TYPE_COLUMNS, graph);
        RuleText.merge(dsl, GRAPHITRON_TYPE_FEDERATION, FEDERATION_KEY, FEDERATION_COLUMNS, FEDERATION_COLUMNS,
            graph);
    }

    private static final String FEDERATION = "FEDERATION";

    /** {@code column} of the federation stage read under the alias {@code f}, by name. */
    private static <T> Field<T> at(Field<T> column) {
        return field(name("f", column.getName()), column.getDataType());
    }
}
