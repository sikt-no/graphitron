package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.BodyParam;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.model.GeneratedConditionFilter;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Read-side fallout of self-FK {@code @nodeId} reference support. The
 * same-table-{@code @reference}-means-self-FK gate lives in the
 * single shared {@link NodeIdLeafResolver#resolve}, so relaxing it also admits a same-table
 * {@code @nodeId @reference} on a <em>read-side query argument / filter</em>: it resolves to
 * {@link NodeIdLeafResolver.Resolved.FkTarget.DirectFk DirectFk} and is emitted as a self-FK filter
 * ({@code WHERE child_cols IN (decoded keys)}, no self-join), exactly like a cross-table FK-target
 * arg. This is in scope by design, not an unstated side effect, and is pinned here.
 *
 * <p>Uses the public (Sakila) catalog: the {@code email} self-FK fixture
 * ({@code email_in_reply_to_fk (mailbox_id, in_reply_to_no) -> (mailbox_id, message_no)}) lives there
 * (see {@code init.sql}), reachable from this {@code TestSchemaHelper.buildSchema(sdl)} default
 * context.
 */
@PipelineTier
class SelfFkNodeIdReferenceReadSidePipelineTest {

    @Test
    void selfFkReferenceArg_resolvesToDirectFkFilter_rowInOnOwnChildColumns_noSelfJoin() {
        // The composite-key self-FK reference arg ships a RowIn over email's OWN (mailbox_id,
        // in_reply_to_no) — the lifted self-FK child columns, the DirectFk shape. The predicate is a
        // single-table SELECT (no self-join to the parent email row); the proof is that the RowIn
        // columns are the child columns on the field's own table, fed the decodeEmail extraction.
        var schema = TestSchemaHelper.buildSchema("""
            type Email implements Node @table(name: "email") @node {
                id: ID! @nodeId
                subject: String @field(name: "subject")
            }
            type Query {
                emailReplies(
                    inReplyToIds: [ID!]! @nodeId(typeName: "Email")
                        @reference(path: [{key: "email_in_reply_to_fk"}])
                ): [Email!]!
            }
            """);

        var f = (QueryField.QueryTableField) schema.field("Query", "emailReplies");
        var gcf = (GeneratedConditionFilter) f.filters().stream()
            .filter(GeneratedConditionFilter.class::isInstance)
            .findFirst().orElseThrow();
        var rowIn = (BodyParam.RowIn) gcf.bodyParams().stream()
            .filter(BodyParam.RowIn.class::isInstance)
            .findFirst().orElseThrow();
        assertThat(rowIn.columns())
            .as("filter binds against the self-FK child columns on email's own table (no self-join)")
            .extracting(c -> c.sqlName())
            .containsExactly("mailbox_id", "in_reply_to_no");
        assertThat(rowIn.extraction()).isInstanceOf(CallSiteExtraction.ThrowOnMismatch.class);
        var skip = (CallSiteExtraction.ThrowOnMismatch) rowIn.extraction();
        assertThat(skip.decodeMethod().methodName()).isEqualTo("decodeEmail");
    }

    @Test
    void selfFkReferenceArg_withAsConnection_classifies() {
        // With @reference the id is of the row the self-FK leads to, so the filter narrows and the
        // seek pages within it.
        var schema = TestSchemaHelper.buildSchema("""
            type Email implements Node @table(name: "email") @node { id: ID! @nodeId }
            type EmailConnection { edges: [EmailEdge!]! pageInfo: PageInfo! }
            type EmailEdge { node: Email! cursor: String! }
            type PageInfo { hasNextPage: Boolean! hasPreviousPage: Boolean! startCursor: String endCursor: String }
            type Query {
                emailReplies(
                    inReplyToIds: [ID!]! @nodeId(typeName: "Email")
                        @reference(path: [{key: "email_in_reply_to_fk"}])
                ): EmailConnection @asConnection
            }
            """);

        var f = schema.field("Query", "emailReplies");
        assertThat(f)
            .as("self-FK reference + @asConnection classifies (it does not reject)")
            .isNotInstanceOf(GraphitronField.UnclassifiedField.class);
        assertThat(((QueryField.QueryTableField) f).returnType().wrapper())
            .isInstanceOf(FieldWrapper.Connection.class);
    }
}
