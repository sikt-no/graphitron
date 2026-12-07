package no.sikt.graphitron.rewrite.session;

import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.lint.LintRule;

import java.util.List;

/**
 * The generation-time advisory about the owned-connection runtime's identity posture, derived
 * purely from whether the graph's configuration supplies a session. Kept a pure decision (no
 * schema, no store) so it is unit-testable directly; {@code GraphQLRewriteGenerator} reads the
 * graph's {@code store_graph_session_supplied} row and folds the result into the build-warning
 * channel, where lint suppression (by rule id) applies uniformly.
 *
 * <p>One rule, {@code no-session-state}, because registering a hook is the only thing
 * graphitron can actually observe about identity: against a reflected method reference the
 * build cannot tell a definer-rights routine call from a plain {@code set_config}, so no
 * warning grades a configured mount's integrity. Being the single build-time signal about
 * identity, the message teaches the mount shapes rather than merely firing; the integrity
 * gradient itself is explained in the security guide.
 *
 * <p>The advisory is a {@link BuildWarning.LintFinding} (rule-tagged, hence suppressible by id
 * via {@code <lint><disabledRules>}) with a {@code null} location: a {@code <sessionState>}
 * posture is a {@code pom.xml} / whole-build fact with no SDL coordinate.
 */
public final class SessionStateWarnings {

    private SessionStateWarnings() {}

    /**
     * The advisories for a graph whose configuration does or does not supply a session, as the
     * store states it: none where it does, {@code no-session-state} where it does not (graphitron
     * owns the connection boundary but was told no way to mount identity, so the generated API is
     * unsecured at the database).
     *
     * @param supplied whether the graph's build declares a {@code <sessionState>} block
     */
    public static List<BuildWarning> forSupplied(boolean supplied) {
        return supplied ? List.of() : List.of(BuildWarning.LintFinding.of(
                "No <sessionState> is configured: this build declares no per-request database identity, "
                    + "so the database cannot enforce per-caller row access for the generated API unless "
                    + "your connection source sets one. Add <sessionState/> and have the ConnectionSource "
                    + "you pass to Graphitron.newOwnedExecutionInput set identity on each connection it "
                    + "leases (ConnectionSources.mounting does this from a mount and an unmount): a definer-rights "
                    + "routine, a signed token verified in-database, or a session variable set by "
                    + "convention (see the security guide for the integrity gradient between them). "
                    + "Or silence this rule (no-session-state) if the API is intentionally "
                    + "unsecured or uses only the caller-owns-everything escape hatch.",
                null, LintRule.NO_SESSION_STATE));
    }
}
