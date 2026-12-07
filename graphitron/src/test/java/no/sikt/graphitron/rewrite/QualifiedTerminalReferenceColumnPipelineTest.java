package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.config.RunContext;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * Pipeline coverage: a scalar {@code @reference} field whose FK path terminates on a table whose
 * bare name collides across generated schemas must resolve the column against the FK-pinned
 * terminal {@link no.sikt.graphitron.model.jooq.TableRef} (class identity), not re-resolve the
 * bare SQL name through the catalog. A bare-name lookup is ambiguous on the colliding name and
 * would spuriously demote the field to {@link GraphitronField.UnclassifiedField}, with no
 * author-side workaround: the {@code @reference} key names the FK on the source table and carries
 * no syntax to qualify the FK terminal.
 *
 * <p>Sibling of {@link QualifiedReturnTypeReferencePipelineTest} (object-return-type
 * terminal verdict) and {@link QualifiedSourceReferencePipelineTest} (source {@code @table}
 * resolution); this test covers the scalar-column read at the FK terminal. The fixture is the
 * existing multi-schema jOOQ codegen output: {@code multischema_a.event_log} carries FK
 * {@code event_log_event_id_fkey} into {@code multischema_a.event}; {@code event} collides across
 * {@code multischema_a} / {@code multischema_b}; column {@code name} exists only on A's copy,
 * {@code code} only on B's.
 *
 * <p>Assertions land at the classifier/model surface. A column only B's copy has ({@code code}) is
 * the store's COLUMN_UNRESOLVED, pinned by {@code defects/column-unresolved.graphqls}.
 */
@PipelineTier
class QualifiedTerminalReferenceColumnPipelineTest {

    private static final String MULTI_OUTPUT_PACKAGE = "fake.code.generated.multischema";

    private static RunContext multiSchemaContext() {
        return new RunContext(
            List.of(), Path.of(""), "QualifiedTerminalReferenceColumnPipelineTest", Path.of(""),
            MULTI_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE);
    }

    /**
     * An EventLog parent bound to the bare {@code event_log} (unique to schema A) with
     * {@code fieldDecl} the scalar {@code @reference}-bearing field under test, mirroring the live
     * repro shape: source table unique, FK terminal colliding across schemas.
     */
    private static String sdl(String fieldDecl) {
        return """
            type EventLog @table(name: "event_log") {
                eventLogId: Int! @field(name: "event_log_id")
                %s
            }
            type Query { eventLogs: [EventLog!]! }
            """.formatted(fieldDecl);
    }

    private static GraphitronField classify(String fieldDecl) {
        var schema = TestSchemaHelper.buildSchema(sdl(fieldDecl), multiSchemaContext());
        assertThat(schema.type("EventLog"))
            .as("parent on the unique bare name must classify as a table type")
            .isInstanceOf(GraphitronType.TableType.class);
        return schema.field("EventLog", "eventName");
    }

    @Test
    void collidingTerminal_columnOnPinnedSchema_classifiesAsColumnReferenceField() {
        // 'name' exists on multischema_a.event, the FK-pinned terminal; a bare-name lookup would
        // be ambiguous across the two 'event' tables.
        var field = classify(
            "eventName: String @field(name: \"name\") @reference(path: [{key: \"event_log_event_id_fkey\"}])");
        assertThat(field)
            .as("scalar @reference read on a cross-schema-colliding FK terminal must resolve, "
                + "not become UnclassifiedField on a spurious ambiguous-name miss")
            .isInstanceOf(ChildField.ColumnBackedReferenceField.class);
        // The resolved column is A's copy: the classification is not vacuous.
        assertThat(((ChildField.ColumnBackedReferenceField) field).columns().get(0).sqlName()).isEqualTo("name");
    }
}
