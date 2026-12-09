package no.sikt.graphitron.model.capture;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static no.sikt.graphitron.model.Tables.SQL_ENUM_BINDING;
import static no.sikt.graphitron.model.Tables.SQL_NODE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NODE_METADATA;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a further walk over one catalog source does to the rows it read: restates them. What the
 * walk writes is stated in fact documents: a generated enum's class, schema and database type in
 * {@code scenarios/catalog-columns}, and a decorated table's type id and key columns in
 * {@code scenarios/catalog-node-metadata}.
 *
 * <p>On a store lent from the pool, which already holds the catalog or reads it with its ballast,
 * so every capture here is a walk over a source the store has read: the document is read twice,
 * and the second reading must leave the rows as the first left them.
 */
class CatalogSecondWalkTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * A further walk over the same source refreshes rather than collides. The clear runs beside the
     * column round that reaches the enum bindings, and the clearing round drops the node key columns
     * before their metadata and both before the table they hang off, and the walk re-states them. A
     * capture that had left any of these relations out of its round would fail here on a foreign
     * key or a duplicate key rather than on an assertion.
     */
    @Test
    @DisplayName("a further capture over the same source restates the rows rather than colliding")
    void aFurtherCaptureRestatesTheRows() {
        var jooq = CatalogInput.of(TestRunContext.of());
        var classpath = List.<ClasspathEntry>of();
        FACTS.lend(jooq, classpath, lent -> {
            var dsl = lent.dsl();
            lent.document("scenarios/catalog-node-metadata", "first", jooq, classpath);
            int bindings = dsl.fetchCount(SQL_ENUM_BINDING);
            int metadata = dsl.fetchCount(SQL_NODE_METADATA);
            int entries = dsl.fetchCount(SQL_NODE_KEY_COLUMN);
            assertThat(bindings).isPositive();

            lent.document("scenarios/catalog-node-metadata", "second", jooq, classpath);

            assertThat(dsl.fetchCount(SQL_ENUM_BINDING)).isEqualTo(bindings);
            assertThat(dsl.fetchCount(SQL_NODE_METADATA)).isEqualTo(metadata);
            assertThat(dsl.fetchCount(SQL_NODE_KEY_COLUMN)).isEqualTo(entries);
            assertThat(entriesOf(dsl, "bar")).containsExactly("id_1", "id_2");
            return null;
        });
    }

    private static List<String> entriesOf(DSLContext dsl, String tableName) {
        return dsl.select(SQL_NODE_KEY_COLUMN.COLUMN_NAME)
            .from(SQL_NODE_KEY_COLUMN)
            .where(SQL_NODE_KEY_COLUMN.TABLE_NAME.eq(tableName))
            .orderBy(SQL_NODE_KEY_COLUMN.POSITION)
            .fetch(0, String.class);
    }
}
