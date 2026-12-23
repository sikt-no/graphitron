package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.TypeUnitCommand;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.GraphitronType;

import java.nio.file.Path;
import no.sikt.graphitron.rewrite.model.HasInputRecordShape;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The type-unit relation's membership enforcers, one per kind, each two-directional over a
 * fixture exercising the kind's boundary shapes (per the migration's rule that every kind
 * states its own derivation and pins it; a single blanket claim would leave the reader guessing
 * which derivation is enforced).
 */
@PipelineTier
class TypeUnitMembershipTest {

    @Test
    void inputRecords_argumentReachabilityIntersectedWithTheRecordShapeCapability(
            @TempDir Path directory) {
        // Boundary shapes: a directly argument-referenced input, an input reached only
        // transitively through a nested component, and a declared-but-unreachable input (dead
        // schema, no row).
        var sdl = """
            input FilmFilter { title: String nested: NestedFilter }
            input NestedFilter { rating: String }
            input OrphanInput { unused: String }
            type Film @table(name: "film") { title: String }
            type Query { films(filter: FilmFilter): [Film!]! }
            """;
        var schema = TestSchemaHelper.buildSchema(sdl);

        // Read through a store-backed plan rather than the planner directly: reachability is
        // a relation the store states, so a fixture that opens no store reads it empty and the
        // membership below would pass for the wrong reason.
        var relation = TestSchemaHelper.storeBackedPlan(directory, sdl).typeUnits();

        // Forward: every row carries the capability, and its ref is the minted inputs address.
        for (var row : relation.inputRecords()) {
            assertThat(schema.type(row.typeName())).isInstanceOf(HasInputRecordShape.class);
            assertThat(row.unit().fqcn()).isEqualTo(DEFAULT_OUTPUT_PACKAGE + ".inputs." + row.typeName());
        }
        // Backward, and the reach rule itself: transitive through a nested component, and the
        // declared-but-unreachable input is dead schema with no row.
        assertThat(relation.inputRecords())
            .extracting(TypeUnitCommand.InputRecordUnit::typeName)
            .containsExactly("FilmFilter", "NestedFilter");
    }

    @Test
    void fetchers_hostingVariantsPlusReachFoldMinusHostingNames_andTheConnectionPair() {
        var schema = TestSchemaHelper.buildSchema("""
            type FilmDetails { note: String @field(name: "title") }
            type Film @table(name: "film") { title: String details: FilmDetails }
            type Query { films: [Film!]! @asConnection @defaultOrder(primaryKey: true) }
            """);

        var relation = new TypeUnitRelation(FetchersPlanner.produce(schema, DEFAULT_OUTPUT_PACKAGE));

        // Forward: the hosting classifications (Query the root, Film the table) and the
        // nesting-reached FilmDetails each have exactly one plain row at the fetchers address.
        assertThat(relation.fetchers())
            .extracting(TypeUnitCommand.FetchersUnit::typeName)
            .contains("Query", "Film", "FilmDetails");
        for (var row : relation.fetchers()) {
            assertThat(row.unit().fqcn())
                .isEqualTo(DEFAULT_OUTPUT_PACKAGE + ".fetchers." + row.typeName() + "Fetchers");
        }
        // The nested membership reads the schema's reach fold, gated on owning a fetcher.
        assertThat(schema.nestingReach().reachedTypeNames()).contains("FilmDetails");

        // A connection and its edge host no fetchers: the store-rendered connection classes
        // resolve their fields.
        var connection = (no.sikt.graphitron.rewrite.model.GraphitronType.ConnectionType)
            schema.types().values().stream()
                .filter(t -> t instanceof no.sikt.graphitron.rewrite.model.GraphitronType.ConnectionType)
                .findFirst().orElseThrow();
        assertThat(relation.fetchers()).extracting(TypeUnitCommand.FetchersUnit::typeName)
            .doesNotContain(connection.name(), connection.edgeTypeName());
        // The family's write set is the plain refs.
        assertThat(relation.fetchersUnits()).hasSize(relation.fetchers().size());
    }
}
