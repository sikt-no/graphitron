package no.sikt.graphitron.model.capture.document;

import graphql.language.Directive;
import no.sikt.graphitron.model.grammar.FieldSetGrammar;
import org.jooq.Rows;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ISSUE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_VOUCHED_FOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_VOUCHER_ENTRY;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.applied;
import static no.sikt.graphitron.model.capture.document.GraphitronAstEntries.string;
import static org.jooq.impl.DSL.val;

/**
 * The type site's decode of the two voucher markers, {@code @issue} and {@code @accept}: what both
 * say, their scope and vouched-for field set, in one marker relation, the lifetime only an
 * {@code @issue} takes in its subtype, and the vouched-for field set's parse once for both.
 *
 * <p>Keyed by the application's own position, as every site's decode is. Its own class beside
 * {@link GraphitronTypeEntries} because the three relations are one family read together by the
 * voucher stages.
 *
 * @see GraphitronAstEntries for what every site's decode holds in common
 */
final class GraphitronVoucherEntries {

    private GraphitronVoucherEntries() {}

    /**
     * Stages the voucher-marker rows under {@code graph} that {@code document}'s
     * type-site applications now say.
     */
    static void write(GraphitronEntryStage stage, String graph,
                      List<GraphQLAstEntries.Nested<Directive>> applications) {
        var issueApplications = applied(applications, "issue");
        var markers = new java.util.ArrayList<Directive>(issueApplications);
        markers.addAll(applied(applications, "accept"));
        markers(stage, graph, markers);
        issues(stage, graph, issueApplications);
        vouchesFor(stage, graph, markers);
    }

    private static void markers(GraphitronEntryStage stage, String graph,
                                List<Directive> applications) {
        var t = GRAPHITRON_AST_VOUCHER_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "scope"), t.SCOPE),
            application -> val(string(application, "vouchesFor"), t.VOUCHES_FOR)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.SCOPE,
            t.VOUCHES_FOR), rows);
    }

    private static void issues(GraphitronEntryStage stage, String graph,
                               List<Directive> applications) {
        var t = GRAPHITRON_AST_ISSUE_ENTRY;
        var rows = applications.stream().collect(Rows.toRowList(
            application -> val(graph, t.GRAPH_NAME),
            application -> GraphQLAstEntries.sourceName(application),
            application -> GraphQLAstEntries.sourceLine(application),
            application -> GraphQLAstEntries.sourceColumn(application),
            application -> val(string(application, "ttl"), t.TTL)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TTL), rows);
    }

    /** One selection of a voucher marker's vouchesFor field set, at its index in the parse, with its segments. */
    private record Claim(Directive application, int position, List<String> segments) {}

    /** Each selection of each application's vouchesFor field set, at its index in the parse. */
    private static List<Claim> claims(List<Directive> applications) {
        return selections(applications, "vouchesFor");
    }

    /** Each selection of each application's {@code argument} field set, at its index in the parse. */
    private static List<Claim> selections(List<Directive> applications, String argument) {
        var claims = new java.util.ArrayList<Claim>();
        for (Directive application : applications) {
            int position = 0;
            String fieldSet = string(application, argument);
            if (fieldSet == null) {
                continue;
            }
            for (List<String> segments : FieldSetGrammar.paths(fieldSet)) {
                claims.add(new Claim(application, position++, segments));
            }
        }
        return claims;
    }

    private static void vouchesFor(GraphitronEntryStage stage, String graph,
                                   List<Directive> applications) {
        var t = GRAPHITRON_AST_VOUCHED_FOR_ENTRY;
        var rows = claims(applications).stream().collect(Rows.toRowList(
            claim -> val(graph, t.GRAPH_NAME),
            claim -> GraphQLAstEntries.sourceName(claim.application()),
            claim -> GraphQLAstEntries.sourceLine(claim.application()),
            claim -> GraphQLAstEntries.sourceColumn(claim.application()),
            claim -> val(claim.position(), t.POSITION),
            claim -> val(claim.segments().getFirst(), t.FIELD_NAME),
            claim -> val(claim.segments().size() > 1, t.NESTED)));
        stage.add(t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.POSITION,
            t.FIELD_NAME, t.NESTED), rows);
    }
}
