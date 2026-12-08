package no.sikt.graphitron.model.derive;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONFIGURATION_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_HINT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_SITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SESSION_HANDLE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SUPPRESSED_DEFECT_CODE;
import static no.sikt.graphitron.model.Tables.LINT_RULE;
import static org.jooq.impl.DSL.selectOne;

/**
 * The store's verdict on a graph: every error-severity defect in its configuration, at the parameter
 * it is about, and every error-severity entry defect, each at the position it was written. A build
 * reads it before anything else judges the schema, so a graph the store refuses stops here and is
 * not classified at all; a warning-severity defect is no part of it, and is read beside it, by
 * {@link #rows(DSLContext, String, String)}, for the build to log.
 *
 * <p>The message is what the editor shows for the same row: the code's statement, the row's detail
 * after it, and the code itself, so the build and the editor never say two things about one defect.
 */
public final class EntryDefectVerdict {

    private EntryDefectVerdict() {}

    /** Every relation this component's statements name. */
    public static final Set<Table<?>> READS = Set.of(GRAPHITRON_ENTRY_DEFECT_SITE, GRAPHITRON_DEFECT_TYPE,
        GRAPHITRON_SESSION_HANDLE_MEMBER, GRAPHITRON_ENTRY_DEFECT_HINT,
        GRAPHITRON_CONFIGURATION_DEFECT, GRAPHITRON_DEFECT_DETAIL, GRAPHITRON_SUPPRESSED_DEFECT_CODE,
        LINT_RULE, DIAGNOSTIC);

    /**
     * One stored defect with what its message and position need, {@code hint} the suggestion
     * {@code graphitron_entry_defect_hint} ranks for it, or null. A configuration defect has no
     * position, type or field, and its coordinate is the parameter it is at, such as
     * {@code <tenantColumn>}.
     */
    public record Row(String code, String statement, String detail, String hint, String coordinate,
                      String typeName, String fieldName, SourceLocation location) {

        /** A defect with no suggestion. */
        public Row(String code, String statement, String detail, String coordinate,
                   String typeName, String fieldName, SourceLocation location) {
            this(code, statement, detail, null, coordinate, typeName, fieldName, location);
        }
    }

    /** The graph's error-severity defects, in document and position order. */
    public static List<Row> rows(DSLContext dsl, String graphName) {
        return rows(dsl, graphName, "error");
    }

    /**
     * The graph's defects of one severity, {@code error} or {@code warning}: its configuration's
     * first, by parameter, then its entries', in document and position order, each read alike, a
     * warning the author's {@code <lint>} configuration silences left out as the diagnostic view
     * leaves it out. A defect's detail is its parts joined in their order, as {@link #detail} words
     * them.
     */
    public static List<Row> rows(DSLContext dsl, String graphName, String severity) {
        var d = GRAPHITRON_ENTRY_DEFECT_SITE;
        var t = GRAPHITRON_DEFECT_TYPE;
        var c = GRAPHITRON_CONFIGURATION_DEFECT;
        var sc = GRAPHITRON_SUPPRESSED_DEFECT_CODE;
        var parts = parts(dsl, graphName);
        var out = new ArrayList<Row>(dsl.selectDistinct(c.CODE, t.STATEMENT, c.PLACE)
            .from(c)
            .join(t).on(t.CODE.eq(c.CODE))
            .where(c.GRAPH_NAME.eq(graphName), t.SEVERITY.eq(severity))
            .andNotExists(selectOne().from(sc).where(sc.GRAPH_NAME.eq(c.GRAPH_NAME), sc.CODE.eq(c.CODE)))
            .orderBy(c.PLACE, c.CODE)
            .fetch(r -> new Row(r.value1(), r.value2(),
                detail(dsl, r.value1(), parts.get(List.of(r.value3(), r.value1()))), r.value3(),
                null, null, null)));
        var h = GRAPHITRON_ENTRY_DEFECT_HINT;
        out.addAll(dsl.select(d.CODE, t.STATEMENT, d.COORDINATE, d.TYPE_NAME, d.FIELD_NAME,
                d.SOURCE_NAME, d.SOURCE_LINE, d.SOURCE_COLUMN, h.HINT)
            .from(d)
            .join(t).on(t.CODE.eq(d.CODE))
            .leftJoin(h).on(h.GRAPH_NAME.eq(d.GRAPH_NAME), h.SOURCE_NAME.eq(d.SOURCE_NAME),
                h.SOURCE_LINE.eq(d.SOURCE_LINE), h.SOURCE_COLUMN.eq(d.SOURCE_COLUMN), h.CODE.eq(d.CODE))
            .where(d.GRAPH_NAME.eq(graphName), t.SEVERITY.eq(severity), d.SUPPRESSED.isFalse())
            .orderBy(d.SOURCE_NAME, d.SOURCE_LINE, d.SOURCE_COLUMN, d.CODE)
            .fetch(r -> new Row(r.value1(), r.value2(),
                detail(dsl, r.value1(), parts.get(List.of(
                    r.value6() + ":" + r.value7() + ":" + r.value8(), r.value1()))),
                r.value9(), r.value3(), r.value4(), r.value5(),
                r.value6() == null || r.value7() == null
                    ? null
                    : new SourceLocation(r.value7(), r.value8(), r.value6()))));
        return out;
    }

    /**
     * The details of the graph's defects, each defect's parts in their order under its place and
     * code. A defect two stages raised is one finding, so a part both word alike is read once.
     */
    public static Map<List<String>, List<String>> parts(DSLContext dsl, String graphName) {
        var g = GRAPHITRON_DEFECT_DETAIL;
        var joined = new LinkedHashMap<List<String>, LinkedHashSet<String>>();
        dsl.select(g.PLACE, g.CODE, g.DETAIL)
            .from(g)
            .where(g.GRAPH_NAME.eq(graphName))
            .orderBy(g.PLACE, g.CODE, g.STAGE, g.PART)
            .forEach(r -> joined.computeIfAbsent(List.of(r.value1(), r.value2()), k -> new LinkedHashSet<>())
                .add(r.value3()));
        var out = new LinkedHashMap<List<String>, List<String>>();
        joined.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return out;
    }

    /**
     * What a message quotes after a defect's statement: its parts joined in their order, or null where
     * it has none. A disabled id's defect names ids, joined as a list; an unknown one's adds the ids
     * that may be disabled, so a retired id meets its successor there.
     */
    public static String detail(DSLContext dsl, String code, List<String> parts) {
        if (parts == null || parts.isEmpty()) {
            return null;
        }
        if (!code.startsWith("DISABLED_RULE_")) {
            return String.join("; ", parts);
        }
        var ids = String.join(", ", parts);
        if (!"DISABLED_RULE_UNKNOWN".equals(code)) {
            return ids;
        }
        var t = GRAPHITRON_DEFECT_TYPE;
        return ids + "; the lint rules are "
            + String.join(", ", dsl.select(LINT_RULE.RULE_ID).from(LINT_RULE).orderBy(LINT_RULE.RULE_ID)
                .fetch(LINT_RULE.RULE_ID))
            + ", and the warning codes "
            + String.join(", ", dsl.select(t.CODE).from(t).where(t.SEVERITY.eq("warning")).orderBy(t.CODE)
                .fetch(t.CODE));
    }

    /**
     * The details of the defect a row of the {@code diagnostic} view is about, as a field correlated
     * on that row: the parts of the written entry's defect at the row's position or of the
     * configuration's at its parameter, in their order, a part two stages word alike read once. Empty
     * on every other arm, a module defect's message carrying its one detail already.
     */
    public static Field<List<String>> diagnosticParts() {
        var g = GRAPHITRON_DEFECT_DETAIL;
        var c = GRAPHITRON_CONFIGURATION_DEFECT;
        Field<String> place = DSL.when(DIAGNOSTIC.SOURCE.eq(DSL.inline("configuration")),
                DSL.field(DSL.select(c.PLACE).from(c)
                    .where(c.GRAPH_NAME.eq(DIAGNOSTIC.GRAPH_NAME), c.CODE.eq(DIAGNOSTIC.DEFECT_CODE))
                    .limit(DSL.inline(1))))
            .otherwise(DIAGNOSTIC.FILE.concat(DSL.inline(":"), DIAGNOSTIC.SOURCE_LINE.cast(String.class),
                DSL.inline(":"), DIAGNOSTIC.SOURCE_COLUMN.cast(String.class)));
        return DSL.multiset(DSL.select(g.DETAIL)
                .from(g)
                .where(g.GRAPH_NAME.eq(DIAGNOSTIC.GRAPH_NAME), g.CODE.eq(DIAGNOSTIC.DEFECT_CODE),
                    g.PLACE.eq(place),
                    DIAGNOSTIC.SOURCE.in(DSL.inline("schema"), DSL.inline("configuration")))
                .orderBy(g.STAGE, g.PART))
            .convertFrom(rows -> List.copyOf(new LinkedHashSet<>(rows.map(r -> r.value1()))));
    }

    /** The statement of the defect type a row of the {@code diagnostic} view names, correlated on it. */
    public static Field<String> diagnosticStatement() {
        var t = GRAPHITRON_DEFECT_TYPE;
        return DSL.field(DSL.select(t.STATEMENT).from(t).where(t.CODE.eq(DIAGNOSTIC.DEFECT_CODE)));
    }

    /**
     * A {@code diagnostic} row's message as the build words the defect: its {@code parts}, joined by
     * {@link #detail}, quoted after the code's {@code statement} where the view's message holds it,
     * and before what the view adds after it, the suggestion and the stale-module clause. One defect
     * is one diagnostic however many things it names, and the editor, the MCP server and the build
     * word it alike. A row with no defect code, or a defect with no parts, keeps its message.
     */
    public static String message(DSLContext dsl, String code, String statement, String message,
                                 List<String> parts) {
        if (code == null || statement == null) {
            return message;
        }
        var detail = detail(dsl, code, parts);
        if (detail == null) {
            return message;
        }
        int at = message.indexOf(statement);
        if (at < 0) {
            return message + " (" + detail + ")";
        }
        at += statement.length();
        return message.substring(0, at) + " (" + detail + ")" + message.substring(at);
    }

    /**
     * What an unknown {@code $session} member's message adds: the members the graph's handle does
     * offer, so the author can pick one.
     */
    public static String offeredMembers(DSLContext dsl, String graphName) {
        var m = GRAPHITRON_SESSION_HANDLE_MEMBER;
        var offered = dsl.selectDistinct(m.MEMBER_NAME)
            .from(m)
            .where(m.GRAPH_NAME.eq(graphName))
            .orderBy(m.MEMBER_NAME)
            .fetch(m.MEMBER_NAME);
        return "The handle offers " + (offered.isEmpty() ? "no members." : String.join(", ", offered) + ".");
    }

    /**
     * What an unresolved projection's message adds: the key columns it could have meant, the rows of
     * {@code graphitron_entry_defect_key_column} the defect was raised from, in key order.
     */
    public static String keyColumns(DSLContext dsl, String graphName, Row row) {
        var k = no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
        var n = no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
        if (row.location() == null) {
            return null;
        }
        var columns = dsl.selectDistinct(n.BOUND, n.POSITION, n.COLUMN_NAME)
            .from(k)
            .join(n).on(n.GRAPH_NAME.eq(k.GRAPH_NAME), n.COORDINATE.eq(k.LANDING_COORDINATE),
                n.BOUND.eq(k.BOUND), n.POSITION.eq(k.POSITION))
            .where(k.GRAPH_NAME.eq(graphName), k.CODE.eq(row.code()),
                k.SOURCE_NAME.eq(row.location().getSourceName()), k.SOURCE_LINE.eq(row.location().getLine()),
                k.SOURCE_COLUMN.eq(row.location().getColumn()))
            .orderBy(n.BOUND, n.POSITION)
            .fetch(n.COLUMN_NAME);
        return columns.isEmpty() ? null : "open it with one of them: " + String.join(", ", columns);
    }

    /** The build error one defect becomes, with nothing more to say about it. */
    public static ValidationError error(Row row) {
        return error(row, null);
    }

    /**
     * The build error one defect becomes: the statement, the detail in parentheses where there is
     * one, an explanation the caller found out about the detail where it has one, and the code in
     * brackets, prefixed as the walk prefixes a field's or a type's error, attached to the
     * configuration parameter where the defect is the configuration's, or to the schema where it is
     * about none of these.
     */
    public static ValidationError error(Row row, String explanation) {
        var rejection = Rejection.structural((row.detail() == null
            ? row.statement()
            : row.statement() + " (" + row.detail() + ")")
            + (row.hint() == null ? "" : row.hint())
            + (explanation == null ? "" : " " + explanation) + " [" + row.code() + "]");
        if (row.fieldName() != null) {
            return ValidationError.forField(row.coordinate(), rejection, row.location());
        }
        if (row.typeName() != null) {
            return ValidationError.forType(row.typeName(), rejection, row.location());
        }
        if (row.location() == null && row.coordinate() != null) {
            return new ValidationError(row.coordinate(), rejection, null);
        }
        return new ValidationError("<schema>", rejection, row.location());
    }
}
