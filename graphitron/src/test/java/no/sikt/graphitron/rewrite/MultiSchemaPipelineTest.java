package no.sikt.graphitron.rewrite;

import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.config.RunContext;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * SDL → classified schema pipeline coverage for the fixture catalog's {@code multischema_a} and {@code multischema_b} schemas. The sub-package
 * layout makes one bug class visible: imports emitted as {@code <jooqPackage>.tables.X},
 * dropping the schema segment, which no generated class answers to.
 *
 * <p>Three shape cases: unqualified-and-unique resolution ({@code Widget}), qualified
 * resolution of a table name present in both schemas ({@code Event}), and a cross-schema
 * FK traversal ({@code Gadget.widget}) that must route through the FK-holder schema's
 * {@code Keys} class.
 *
 * <p>Assertions land at the model-level typed surfaces ({@link no.sikt.graphitron.model.jooq.TableRef}
 * / {@link no.sikt.graphitron.model.jooq.ForeignKeyRef} / the FK-derived {@link JoinStep.Hop}),
 * the slots every emitted {@code ClassName} flows from. The emitted classes resolving against
 * the schema sub-packages is pinned where they compile and run, in {@code graphitron-sakila-example}'s
 * {@code MultiSchemaQueryTest}, and the store's reading of the schemas in the fact document
 * {@code scenarios/catalog-tables}.
 */
@PipelineTier
class MultiSchemaPipelineTest {

    private static final String MULTI_OUTPUT_PACKAGE = "fake.code.generated.multischema";

    private static final String SDL = """
        type Widget @table(name: "widget") {
            widgetId: Int! @field(name: "widget_id")
            name: String!
        }

        type Event @table(name: "multischema_a.event") {
            eventId: Int! @field(name: "event_id")
            name: String!
        }

        type Gadget @table(name: "gadget") {
            gadgetId: Int! @field(name: "gadget_id")
            note: String
            widget: Widget @reference(path: [{key: "gadget_widget_id_fkey"}])
        }

        type Query {
            widgets(name: String @field(name: "name")): [Widget!]!
            events(name: String @field(name: "name")): [Event!]!
            gadgets(note: String @field(name: "note")): [Gadget!]!
        }
        """;

    private static RunContext multiSchemaContext() {
        return new RunContext(
            List.of(),
            Path.of(""), "MultiSchemaPipelineTest",
            Path.of(""),
            MULTI_OUTPUT_PACKAGE,
            DEFAULT_JOOQ_PACKAGE
        );
    }

    private static GraphitronSchema buildSchema() {
        return TestSchemaHelper.buildSchema(SDL, multiSchemaContext());
    }

    // ---- Model-level: schema-segmented TableRef.tableClass per resolution mode ----

    @Test
    void widgetTable_resolvesUnqualifiedToSchemaSegmentedFqn() {
        var schema = buildSchema();
        var widget = (GraphitronType.TableType) schema.type("Widget");
        assertThat(CatalogRefs.tableClass(widget.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a.tables", "Widget"));
        assertThat(CatalogRefs.recordClass(widget.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a.tables.records", "WidgetRecord"));
        assertThat(CatalogRefs.constantsClass(widget.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a", "Tables"));
    }

    @Test
    void eventTable_resolvesQualifiedToNamedSchema() {
        var schema = buildSchema();
        var event = (GraphitronType.TableType) schema.type("Event");
        // Unqualified "event" is ambiguous (exists in both schemas); the qualified form
        // pins it to multischema_a.
        assertThat(CatalogRefs.tableClass(event.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a.tables", "Event"));
        assertThat(CatalogRefs.constantsClass(event.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a", "Tables"));
    }

    @Test
    void gadgetTable_resolvesUnqualifiedAcrossSchemaBoundary() {
        var schema = buildSchema();
        var gadget = (GraphitronType.TableType) schema.type("Gadget");
        // gadget is unique to multischema_b; the unqualified resolver lands on B without a
        // qualifier, so the FQN must follow the FK-holder's schema, not the default.
        assertThat(CatalogRefs.tableClass(gadget.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_b.tables", "Gadget"));
        assertThat(CatalogRefs.constantsClass(gadget.table()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_b", "Tables"));
    }

    // ---- Model-level: cross-schema FK routes to FK-holder Keys, target lands on FK-target schema ----

    @Test
    void gadgetWidget_fkReferenceRoutesToFkHolderKeysAndFkTargetTableClass() {
        var schema = buildSchema();
        var widgetField = (ChildField.TableField) schema.field("Gadget", "widget");
        var firstHop = TestFixtures.fkHop(widgetField.joinPath().get(0));
        var firstPairs = TestFixtures.fkPairs(widgetField.joinPath().get(0));

        // The FK constraint is held on multischema_b (gadget's schema); the lookup routes
        // to the FK-holder side (B), not the target side (A). The bug shape is a
        // per-emit-site `ClassName.get(jooqPackage, "Keys")` compiling to root.Keys,
        // a class which does not exist under multi-schema codegen.
        assertThat(TestFixtures.fkRef(firstPairs).keysClassName())
            .isEqualTo(DEFAULT_JOOQ_PACKAGE + ".multischema_b.Keys");
        // Stock JavaGenerator names the constant <TABLE>__<FK_NAME> uppercased; pin the
        // upper-cased SQL constraint name as the suffix to avoid coupling to the table prefix.
        assertThat(TestFixtures.fkRef(firstPairs).constantName()).endsWith("GADGET_WIDGET_ID_FKEY");

        // Every emitter that traverses the FK reads CatalogRefs.tableClass(firstHop.targetTable())
        // to bind the joined-table alias; a regression that re-derives it from the bare
        // jooqPackage emits root.tables.Widget here.
        assertThat(CatalogRefs.tableClass(firstHop.targetTable()))
            .isEqualTo(ClassName.get(DEFAULT_JOOQ_PACKAGE + ".multischema_a.tables", "Widget"));
    }
}
