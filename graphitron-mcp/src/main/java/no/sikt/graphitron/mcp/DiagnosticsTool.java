package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.derive.AuthoredClaim;
import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.reference.DefectReferencePage;
import no.sikt.graphitron.model.tables.records.DiagnosticRecord;
import org.jooq.Condition;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_PATH_STEP;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

/**
 * The {@code diagnostics} read tool: the current diagnostics as a projection of the fact
 * store's {@code diagnostic} union view, closing the authoring loop (an agent edits, then reads
 * its own diagnostics back). The view already unions its arms (the rejection residue, the entry
 * defects, the lint and advisory arms, the compile oracle), so this
 * tool maps rows to the wire and never re-derives a classification; the {@code source}
 * discriminator ({@code "schema"} / {@code "compile"} / {@code "classpath"} / {@code "configuration"}) is the view's own column.
 *
 * <p>Filtering shares one null-safe {@code where} translation with {@code diagnostics.aggregate}
 * ({@link DiagnosticFacets#conditions}), which is what makes an aggregate group's key the exact
 * drill-down filter for this tool: the same columns, the same {@code IS NOT DISTINCT FROM}
 * comparisons, so the two tools cannot disagree about a group's membership. The {@code severity}
 * and {@code coordinate} arguments stay as sugar over the same mechanism, and do no
 * normalising of their own: the shared boundary reads a wire value into the spelling its column
 * is stored in, so either casing of a severity filters the same rows through either argument.
 *
 * <p>Reads go through the session's store handle and are scoped to the session's graph; a
 * server booted without the handle refuses rather than answering an empty list that would read
 * as a clean schema. Reports the {@link SchemaLifecycle} axes alongside, so an agent can tell
 * whether the diagnostics are current relative to the schema it just read.
 */
final class DiagnosticsTool {

    private DiagnosticsTool() {}

    /** Default page size: diagnostics can be large on a broken schema, so they page like the rest. */
    static final int DEFAULT_LIMIT = 100;

    static McpSchema.CallToolResult diagnosticsResult(StoreHandle store, Map<String, Object> args) {
        if (store == null) {
            return DiagnosticFacets.refusal("diagnostics");
        }
        try {
            return list(store, args);
        } catch (DiagnosticFacets.BadRequest e) {
            return DiagnosticFacets.error("diagnostics: " + e.getMessage());
        }
    }

    private static McpSchema.CallToolResult list(StoreHandle store, Map<String, Object> args) {
        var dsl = store.dsl();
        String graphName = store.graphName();
        Optional<String> severity = McpWire.stringArg(args, "severity");
        Optional<String> coordinate = McpWire.stringArg(args, "coordinate");
        List<Condition> conditions = DiagnosticFacets.conditions(graphName, args);
        severity.ifPresent(s -> conditions.add(DiagnosticFacets.Dimension.SEVERITY.matches(s)));
        coordinate.ifPresent(c -> conditions.add(DiagnosticFacets.Dimension.COORDINATE.matches(c)));

        // A claim defect's directives: the application written at each of its claims' positions, and
        // @routine for each path step, in the order a build names them.
        var ec = GRAPHITRON_ENTRY_DEFECT_CLAIM;
        var claim = GRAPHITRON_CLAIM;
        var da = GRAPHITRON_DIRECTIVE_APPLICATION_AUTHORED;
        var ps = GRAPHITRON_ENTRY_DEFECT_PATH_STEP;
        var claimDirectives = multiset(select(da.DIRECTIVE_NAME)
                .from(ec)
                .join(claim).on(claim.GRAPH_NAME.eq(ec.GRAPH_NAME),
                    claim.COORDINATE.eq(ec.COORDINATE), claim.KIND.eq(ec.KIND),
                    claim.CLAIMER.eq(ec.CLAIMER))
                .join(da).on(da.GRAPH_NAME.eq(claim.GRAPH_NAME), da.SOURCE_NAME.eq(claim.SOURCE_NAME),
                    da.SOURCE_LINE.eq(claim.SOURCE_LINE), da.SOURCE_COLUMN.eq(claim.SOURCE_COLUMN))
                .where(ec.GRAPH_NAME.eq(DIAGNOSTIC.GRAPH_NAME), ec.SOURCE_NAME.eq(DIAGNOSTIC.FILE),
                    ec.SOURCE_LINE.eq(DIAGNOSTIC.SOURCE_LINE),
                    ec.SOURCE_COLUMN.eq(DIAGNOSTIC.SOURCE_COLUMN), ec.CODE.eq(DIAGNOSTIC.DEFECT_CODE)))
            .convertFrom(rows -> rows.map(r -> r.value1()));
        var stepDirectives = multiset(select(inline(AuthoredClaim.ROUTINE.directive()))
                .from(ps)
                .where(ps.GRAPH_NAME.eq(DIAGNOSTIC.GRAPH_NAME), ps.SOURCE_NAME.eq(DIAGNOSTIC.FILE),
                    ps.SOURCE_LINE.eq(DIAGNOSTIC.SOURCE_LINE),
                    ps.SOURCE_COLUMN.eq(DIAGNOSTIC.SOURCE_COLUMN),
                    ps.CODE.eq(DIAGNOSTIC.DEFECT_CODE)))
            .convertFrom(rows -> rows.map(r -> r.value1()));
        // A stored defect's guidance, by the code the view carries on its written-entry arm.
        var defectType = GRAPHITRON_DEFECT_TYPE.as("defect_type");
        // A stored defect's details, which the view leaves to its renderer, joined as the build joins them.
        var parts = EntryDefectVerdict.diagnosticParts();
        var entries = dsl.select(DIAGNOSTIC.asterisk(), claimDirectives, stepDirectives, defectType.GUIDANCE,
                defectType.GUIDANCE_REVIEWED, defectType.STATEMENT, parts)
            .from(DIAGNOSTIC)
            .leftJoin(defectType).on(defectType.CODE.eq(DIAGNOSTIC.DEFECT_CODE))
            .where(conditions)
            .orderBy(DIAGNOSTIC.SOURCE.asc(),
                DIAGNOSTIC.FILE.asc().nullsLast(),
                DIAGNOSTIC.SOURCE_LINE.asc().nullsLast(),
                DIAGNOSTIC.SOURCE_COLUMN.asc().nullsLast(),
                DIAGNOSTIC.COORDINATE.asc().nullsLast(),
                DIAGNOSTIC.MESSAGE.asc())
            .fetch(r -> {
                var row = r.into(DIAGNOSTIC);
                return entry(row, EntryDefectVerdict.message(dsl, row.getDefectCode(),
                        r.get(defectType.STATEMENT), row.getMessage(), r.get(parts)),
                    ordered(Stream.concat(
                        r.get(claimDirectives).stream(), r.get(stepDirectives).stream()).toList()),
                    r.get(defectType.GUIDANCE), r.get(defectType.GUIDANCE_REVIEWED));
            });

        var paged = McpWire.page(entries, args, DEFAULT_LIMIT);
        var fields = new LinkedHashMap<String, Object>();
        fields.put("diagnostics", paged.items());
        paged.nextCursor().ifPresent(c -> fields.put("nextCursor", c));
        McpWire.writeSnapshotAxes(fields, SchemaLifecycle.read(store));

        String summary = "diagnostics: " + entries.size() + " entr(ies)"
            + severity.map(s -> " of severity '" + s + "'").orElse("")
            + coordinate.map(co -> " at '" + co + "'").orElse("")
            + "; showing " + paged.items().size()
            + (paged.nextCursor().isPresent() ? " (more available)" : "") + ".";
        return McpSchema.CallToolResult.builder()
            .addTextContent(summary)
            .structuredContent(fields)
            .build();
    }

    /**
     * Maps one view row onto the wire entry. The shape is the tool's shipped vocabulary
     * unchanged: {@code rejectionKind} renders the stored kind in its kebab-case display form and
     * appears only on rejection-bearing rows, {@code lintRule} only on lint rows, and the location
     * (the stored file path rendered as a URI through the file dimension's own spelling, plus its
     * 1-based position mapped to the 0-based wire shape every goto-definition consumer reads) only
     * when the row has one. A stored defect adds its {@code defectCode}, the {@code reference} link to
     * its entry on the defects reference page, the {@code guidance} its defect type carries (the one
     * text the page, the editor and this tool serve), and {@code guidanceReviewed}, false where that
     * guidance is still best effort.
     *
     * <p>The kind is transformed rather than parsed into an enum first. Parsing added validation the
     * store performs at write time, the {@code rejection_validation_error.kind} column carrying a
     * closed {@code CHECK} over exactly the three values, so the whole of what the enum contributed
     * to this wire was lower-casing a stored name and swapping underscores for hyphens. Lower-cased
     * in the root locale, where the enum's own transform used the default one: on a Turkish-locale
     * JVM {@code INVALID_SCHEMA} came out with a dotless i.
     */
    private static Map<String, Object> entry(DiagnosticRecord row, String message, List<String> directives,
                                             String guidance, String guidanceReviewed) {
        var entry = new LinkedHashMap<String, Object>();
        entry.put("source", row.getSource());
        entry.put("severity", row.getSeverity());
        McpWire.putIfNotNull(entry, "coordinate", row.getCoordinate());
        entry.put("message", directives.isEmpty()
            ? message
            : message + " (" + directives.stream().map(n -> "@" + n)
                .collect(Collectors.joining(", ")) + ")");
        if (row.getKind() != null) {
            entry.put("rejectionKind", row.getKind().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
        McpWire.putIfNotNull(entry, "lintRule", row.getLintRule());
        if (row.getDefectCode() != null) {
            entry.put("defectCode", row.getDefectCode());
            entry.put("reference", DefectReferencePage.link(row.getDefectCode()));
            McpWire.putIfNotNull(entry, "guidance", guidance);
            entry.put("guidanceReviewed", guidanceReviewed != null);
        }
        if (row.getFile() != null) {
            var location = new LinkedHashMap<String, Object>();
            location.put("uri", DiagnosticFacets.Dimension.FILE.render(row.getFile()));
            location.put("line", row.getSourceLine() == null ? 0 : Math.max(row.getSourceLine() - 1, 0));
            location.put("column", row.getSourceColumn() == null ? 0 : Math.max(row.getSourceColumn() - 1, 0));
            entry.put("location", location);
        }
        return entry;
    }

    /** A defect's directive names, distinct, in {@link AuthoredClaim}'s order, any other after. */
    private static List<String> ordered(List<String> names) {
        var order = new HashMap<String, Integer>();
        for (var claim : AuthoredClaim.values()) {
            order.put(claim.directive(), claim.ordinal());
        }
        return names.stream().distinct()
            .sorted(Comparator.comparing((String n) -> order.getOrDefault(n, Integer.MAX_VALUE))
                .thenComparing(Comparator.naturalOrder()))
            .toList();
    }
}
