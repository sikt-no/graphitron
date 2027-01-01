package no.sikt.graphitron.model.lint;

import java.util.List;
import java.util.Set;

/**
 * Consumer lint-suppression configuration: rule ids to silence everywhere and type-name glob
 * patterns to exclude from the SDL lint engine's walk. Built once from the Maven {@code <lint>} block
 * and threaded through {@link no.sikt.graphitron.model.config.RunContext} so suppression is applied at
 * the one build evaluator; because the LSP replays that {@code ValidationReport} and the MCP
 * {@code diagnostics} tool projects it, a suppressed finding never surfaces in CI, the editor
 * squiggle, or the MCP tool, from one definition with no second filter.
 *
 * <p>The two axes have deliberately different scope:
 * <ul>
 *   <li>{@code disabledRuleIds} drops any {@link no.sikt.graphitron.model.diagnostics.BuildWarning.LintFinding}
 *       carrying that rule id from the combined build-warning list, whichever producer
 *       stated it.</li>
 *   <li>{@code excludedTypePatterns} drops every finding at a type whose name matches, and at
 *       its fields, arguments and values. A finding about the whole build, such as a version behind
 *       the one graphitron is built against, is of no type and is suppressible by rule id
 *       alone.</li>
 * </ul>
 */
public record LintConfig(Set<String> disabledRuleIds, List<String> excludedTypePatterns) {

    private static final LintConfig EMPTY = new LintConfig(Set.of(), List.of());

    public LintConfig {
        disabledRuleIds = Set.copyOf(disabledRuleIds);
        excludedTypePatterns = List.copyOf(excludedTypePatterns);
    }

    /** The no-suppression config: every rule fires on every author-owned type. */
    public static LintConfig empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return disabledRuleIds.isEmpty() && excludedTypePatterns.isEmpty();
    }
}
