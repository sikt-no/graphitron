package no.sikt.graphitron.render;

import no.sikt.graphitron.command.Contribution;
import no.sikt.graphitron.command.ProjectionCommand;
import no.sikt.graphitron.command.SelectTerm;
import no.sikt.graphitron.command.TermAlias;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.rewrite.model.AliasOwner;
import no.sikt.graphitron.rewrite.model.AliasScope;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static no.sikt.graphitron.rewrite.TestFixtures.col;
import static no.sikt.graphitron.rewrite.TestFixtures.filmTable;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a projection unit {@link ProjectionUnitRenderer} renders may hold: a unit's kind and the alias
 * scope of the terms it carries cannot disagree, so a renderer is never handed a spliced term on a
 * row owner or the reverse. What the rendered projections select is the execution tier's, over the
 * generated documents.
 */
@UnitTier
class ProjectionUnitRendererTest {

    private static final GeneratedUnits UNITS = new GeneratedUnits(DEFAULT_OUTPUT_PACKAGE);

    private static Contribution.Project resultKeyColumn(AliasScope scope) {
        return new Contribution.Project("heading", List.of(
            new SelectTerm.Column(col("title", "TITLE", "java.lang.String"), TermAlias.BY_RESULT_KEY)),
            AliasOwner.shared(), scope);
    }

    @Test
    void unitKindAndAliasScopeCannotDisagree() {
        var table = filmTable(List.of(col("id", "ID", "java.lang.Integer")));
        assertThatThrownBy(() -> new ProjectionCommand.AnchorUnit("Film", UNITS.typeClass("Film"), table,
                List.of(resultKeyColumn(AliasScope.spliced()))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProjectionCommand.NestedUnit(UNITS.nestingUnit("Film", "FilmDetails"),
                table, List.of(resultKeyColumn(AliasScope.rowOwner()))))
            .isInstanceOf(IllegalArgumentException.class);
        // A term that writes no result-key alias carries no path, whatever its stamp.
        new ProjectionCommand.NestedUnit(UNITS.nestingUnit("Film", "FilmDetails"), table,
            List.of(new Contribution.Project("title", List.of(
                new SelectTerm.Column(col("title", "TITLE", "java.lang.String"), TermAlias.BY_COLUMN_IDENTITY)),
                AliasOwner.shared(), AliasScope.rowOwner())));
    }
}
