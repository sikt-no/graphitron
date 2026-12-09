package no.sikt.graphitron.model.lint;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.LINT_FINDING;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX_EDIT;

/**
 * The findings the store decided, as a build report prints them: the rows {@link LintFindingStage}
 * wrote into {@code lint_finding_entry}, with the message and the fix the stage's rule rendered.
 *
 * <p>A reader and nothing else. Which positions offend, which the consumer excluded or disabled,
 * what the message says and what edit a fix makes are all decided by the time the rows are here, so
 * the report, the editor's quick fix and the MCP server read the one answer the capture wrote.
 *
 * <p>One query, whatever the corpus holds: the findings with their fix and its edits joined in,
 * ordered by position, so the grouping below is a walk over a sorted result.
 */
public final class LintFindings {

    private LintFindings() {}

    /** Every finding the store decided for this graph, in source order. */
    public static List<BuildWarning.LintFinding> of(StoreHandle store) {
        var e = LINT_FINDING_ENTRY;
        var l = LINT_FINDING;
        var f = LINT_FINDING_FIX;
        var x = LINT_FINDING_FIX_EDIT;
        var rows = store.dsl()
            .select(e.LINT_RULE, e.SOURCE_NAME, e.SOURCE_LINE, e.SOURCE_COLUMN, l.MESSAGE, f.DESCRIPTION,
                x.START_LINE, x.START_COLUMN, x.END_LINE, x.END_COLUMN, x.REPLACEMENT)
            .from(e)
            .join(l).on(l.GRAPH_NAME.eq(e.GRAPH_NAME), l.PLACE.eq(e.PLACE), l.LINT_RULE.eq(e.LINT_RULE))
            .leftJoin(f).on(f.GRAPH_NAME.eq(l.GRAPH_NAME), f.PLACE.eq(l.PLACE), f.LINT_RULE.eq(l.LINT_RULE))
            .leftJoin(x).on(x.GRAPH_NAME.eq(f.GRAPH_NAME), x.PLACE.eq(f.PLACE), x.LINT_RULE.eq(f.LINT_RULE))
            .where(e.GRAPH_NAME.eq(store.graphName()))
            .orderBy(e.SOURCE_NAME, e.SOURCE_LINE, e.SOURCE_COLUMN, e.LINT_RULE, x.POSITION)
            .fetch();
        var findings = new LinkedHashMap<List<Object>, Found>();
        for (var row : rows) {
            var key = List.<Object>of(row.value1(), row.value2(), row.value3(), row.value4());
            var found = findings.computeIfAbsent(key, k -> new Found(ruleOf(row.value1()),
                new SourceLocation(row.value3(), row.value4(), row.value2()), row.value5(), row.value6(),
                new ArrayList<>()));
            if (row.value7() != null) {
                found.edits().add(new LintFix.Edit(
                    new SourceLocation(row.value7(), row.value8(), row.value2()),
                    new SourceLocation(row.value9(), row.value10(), row.value2()),
                    row.value11()));
            }
        }
        return findings.values().stream()
            .map(found -> new BuildWarning.LintFinding(found.message(), found.location(), found.rule(),
                found.fixDescription() == null
                    ? Optional.<LintFix>empty()
                    : Optional.of(new LintFix(found.fixDescription(), found.edits()))))
            .toList();
    }

    private record Found(LintRule rule, SourceLocation location, String message, String fixDescription,
                         List<LintFix.Edit> edits) {}

    private static LintRule ruleOf(String id) {
        for (LintRule rule : LintRule.values()) {
            if (rule.id().equals(id)) {
                return rule;
            }
        }
        throw new IllegalStateException("no rule declared for id " + id);
    }
}
