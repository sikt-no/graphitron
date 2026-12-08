package no.sikt.graphitron.render;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.command.Invocation;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.command.Ordering;
import no.sikt.graphitron.command.ResultShape;
import no.sikt.graphitron.command.TenantStrategy;
import no.sikt.graphitron.emit.ProjectionCalls.SelectionScope;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static no.sikt.graphitron.rewrite.TestFixtures.col;
import static no.sikt.graphitron.rewrite.TestFixtures.discriminatorCol;
import static no.sikt.graphitron.rewrite.TestFixtures.filmTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a root launcher's inputs entail before {@link RootLauncherRenderer} renders them: the
 * selection scope its result shape reads, and the pairing of a source arm with a tenancy that no
 * row may carry. What the rendered launchers do is the execution tier's, over the generated
 * documents.
 */
@UnitTier
class RootLauncherRendererTest {

    private static final GeneratedUnits UNITS = new GeneratedUnits(DEFAULT_OUTPUT_PACKAGE);

    @Test
    void selectionScope_isEntailedByTheResultShape() {
        // A connection's unit fields sit at its node level; reading its own immediate fields
        // (edges/nodes/pageInfo) would match no arm and project only the row-present sentinel.
        var pkDesc = new Ordering.Columns(new OrderBySpec.Fixed(List.of(
            new OrderBySpec.ColumnOrderEntry(col("film_id", "FILM_ID", "java.lang.Integer"),
                null, OrderBySpec.SortDirection.DESC, false)), false));
        assertThat(ProjectionCall.scopeOf(new ResultShape.Connection(
            pkDesc, 100, UNITS.connectionHelper(), null)))
            .isEqualTo(SelectionScope.CONNECTION_NODES);
        assertThat(ProjectionCall.scopeOf(new ResultShape.RecordList(null)))
            .isEqualTo(SelectionScope.OWN_FIELDS);
    }

    @Test
    void discriminatedSource_fannedPairIsUnrepresentable() {
        var noSharedAliases = new LaunchSource.DiscriminatedTable.SelectionRestriction(
            UNITS.selectionOccurrences(), List.of());
        assertThatThrownBy(() -> new LauncherCommand(
                UNITS.launcherMethod("Query", "allContent"),
                FieldCoordinates.coordinates("Query", "allContent"),
                new LaunchSource.DiscriminatedTable(
                    filmTable(List.of()), discriminatorCol("film_type"), List.of(), List.of(), List.of(),
                    noSharedAliases),
                null, new Invocation.Direct(),
                new TenantStrategy.Fanned(UNITS.ownedConnections(), List.of()),
                new ResultShape.RecordList(null), UNITS.selectionOccurrences()))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
