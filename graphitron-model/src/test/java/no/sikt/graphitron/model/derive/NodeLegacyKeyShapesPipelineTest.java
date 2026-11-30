package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Legacy node key shapes from real documents over the real catalog: what {@link StoreLegacyKeyShapes}
 * assembles for the encoder to emit from. Which shapes anchor and which rule each broken one breaks
 * is the node-legacy-key fact documents'; what stands here is that the read carries everything an
 * emitted conversion spells, the table constants it qualifies the columns through and the pick it
 * makes. It reads two of those documents off the population: {@code scenarios/node-legacy-key-shapes}
 * for a shape the schema states and a node with none, {@code scenarios/node-legacy-key-catalog} for
 * one a table class states.
 */
class NodeLegacyKeyShapesPipelineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String SCHEMA_STATED = "scenarios/node-legacy-key-shapes";

    private static final String CATALOG_STATED = "scenarios/node-legacy-key-catalog";

    @Test
    void aSchemaStatedShapeIsReadWithItsColumnsTableAndPick() {
        assertThat(shapesOf(SCHEMA_STATED, "InventoryItem")).singleElement().satisfies(shape -> {
            assertThat(shape.columns()).extracting(ColumnRef::sqlName)
                .containsExactly("store_id", "inventory_id", "last_update");
            assertThat(shape.columns()).extracting(ColumnRef::javaName)
                .containsExactly("STORE_ID", "INVENTORY_ID", "LAST_UPDATE");
            assertThat(shape.keptAt()).as("the current key's one value sits at legacy position 1")
                .containsExactly(1);
            assertThat(shape.table().javaFieldName()).isEqualTo("INVENTORY");
            assertThat(shape.table().constantsClassName()).endsWith(".Tables");
        });
    }

    @Test
    void aCatalogStatedShapeIsReadUnderTheTablesTypeId() {
        assertThat(shapesOf(CATALOG_STATED, "NodeLegacyKeyed")).singleElement().satisfies(shape -> {
            assertThat(shape.columns()).extracting(ColumnRef::sqlName).containsExactly("era", "id");
            assertThat(shape.keptAt()).containsExactly(1);
        });
    }

    @Test
    void aTypeIdWithNoShapeReadsNothing() {
        assertThat(shapesOf(SCHEMA_STATED, "Plain")).isEmpty();
    }

    /** The shapes the document's graph reads under {@code typeId}. */
    private static List<StoreLegacyKeyShapes.LegacyKeyShape> shapesOf(String document, String typeId) {
        return FACTS.read(document, graph -> StoreLegacyKeyShapes.read(graph.handle().dsl(),
                graph.handle().graphName()))
            .shapes().stream().filter(shape -> shape.typeId().equals(typeId)).toList();
    }
}
