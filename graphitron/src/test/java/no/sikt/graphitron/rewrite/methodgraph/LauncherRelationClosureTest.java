package no.sikt.graphitron.rewrite.methodgraph;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.command.Invocation;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.plan.LauncherAxisPins;
import no.sikt.graphitron.plan.LauncherCommands;
import no.sikt.graphitron.plan.LauncherRelation;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.DmlReturnExpression;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The closure oracle over the launcher relation: joining the relation the store-backed plan carries
 * ({@code plan().launchers()}, as the generator produces it over the document's graph) against the
 * classified model, it asserts that
 *
 * <ul>
 *   <li><b>model → row</b>: every schema coordinate the covered families claim (derived
 *       per-family from the model's leaf kinds, never a hand tag) has exactly one relation
 *       row, but for a root the store reads whole, which is covered and launches through no
 *       row; RootReadEmitter renders it;</li>
 *   <li><b>exactly-one</b>: no two rows claim the same emitted method (enforced by the
 *       relation constructor's census over the minted method ref; pinned here at the run
 *       level, on the same unfolded {@code fqcn#method} key).</li>
 * </ul>
 *
 * <p>That a row's method is emitted, and is the coordinate's entry point, is the compiler's to
 * say: the document is generated and compiled with every other scenario, and the schema wiring
 * names each entry method.
 *
 * <p>The covered families are the producer's minting arms, read off the producer's declared
 * membership data ({@link LauncherCommands#covers}), never a hand-maintained restatement. The
 * batched polymorphic pair is the one decided emitted-and-uncommitted population (its rows
 * methods are named through the same {@code GeneratedUnits} scheme with no row behind them);
 * the fixture instantiates its interface half, so a producer that started minting rows for it
 * fails both the model → row equality and the explicit negative pin here. The Encoded-DML pin
 * keeps the other deliberate absence visible: an encoded return arm carries no reentry, by the
 * fact, not by omission.
 */
@PipelineTier
class LauncherRelationClosureTest {

    private static final String OUTPUT_PACKAGE = TestConfiguration.DEFAULT_OUTPUT_PACKAGE;

    /** One coordinate per launcher family, and the two deliberate absences. */
    private static final String DOCUMENT = "scenarios/launcher-relation";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static GraphitronSchema model;
    private static LauncherRelation launchers;

    @BeforeAll
    static void plan() {
        model = TestSchemaHelper.buildSchema(Scenario.load(DOCUMENT).composed());
        launchers = TestSchemaHelper.documentPlan(FACTS, DOCUMENT).launchers();
    }

    /**
     * The covered-family boundary, read off the producer's one membership accessor
     * ({@link LauncherCommands#covers}, the member-and-delivery-derived launch verdict against
     * its none arm), so this leg and the producer cannot drift: the membership census test
     * binds the verdict to observed minting, and this test binds the generator run's relation
     * to the same verdict.
     */
    private static Set<String> coveredCoordinates() {
        return model.fields().values().stream()
            .filter(f -> LauncherCommands.covers(model, f))
            .map(f -> ((OutputField) f).qualifiedName())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String coordinateOf(LauncherCommand row) {
        return row.coordinate().getTypeName() + "." + row.coordinate().getFieldName();
    }

    /** The roots RootReadEmitter renders, each read off the store whole and launched through no row. */
    private static Set<String> rootReadCoordinates() {
        return launchers.rootReads().stream()
            .map(root -> root.parentType() + "." + root.fieldName())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Model → row: the relation's coordinate keys are exactly the fact-derived covered families,
     * less the roots the store reads whole.
     */
    @Test
    void everyCoveredCoordinateHasExactlyOneRow() {
        Set<String> expected = new LinkedHashSet<>(coveredCoordinates());
        expected.removeAll(rootReadCoordinates());
        assertThat(launchers.rows())
            .extracting(LauncherRelationClosureTest::coordinateOf)
            .as("relation coordinates == the coordinates the covered families' leaf kinds claim,"
                + " less the roots the store reads whole (a missing entry means a family member"
                + " bypassed production; an extra one means production minted outside the declared"
                + " families)")
            .containsExactlyInAnyOrderElementsOf(expected);
    }

    /** A root the store reads whole is covered and launches through no row; RootReadEmitter renders it. */
    @Test
    void everyRootTheStoreReadsWholeIsCoveredAndHasNoRow() {
        assertThat(rootReadCoordinates())
            .as("the fixture's plain roots are read off the store whole")
            .contains("Query.film", "Query.city");
        assertThat(coveredCoordinates()).containsAll(rootReadCoordinates());
        for (var root : launchers.rootReads()) {
            assertThat(launchers.rowFor(root.parentType(), root.fieldName()))
                .as("root %s.%s, read off the store whole, launches through no row", root.parentType(),
                    root.fieldName())
                .isEmpty();
        }
    }

    /**
     * The invocation determination, pinned at the generator-run relation: every produced row's
     * delivery arm equals the arm {@link LauncherCommands#INVOCATION_BY_SOURCE} declares for its
     * source arm.
     */
    @Test
    void everyRowsInvocationMatchesTheDeclaredDetermination() {
        LauncherAxisPins.assertInvocationMatchesDeclaredDetermination(launchers);
    }

    /** Exactly-one: no two rows claim the same emitted method (run-level pin of the relation census). */
    @Test
    void noTwoRowsClaimTheSameEmittedMethod() {
        assertThat(launchers.rows().stream()
                .map(r -> r.unit().owner().fqcn() + "#" + r.unit().methodName())
                .distinct().count())
            .isEqualTo(launchers.rows().size());
    }

    /**
     * Non-vacuity witnesses plus the migration-boundary pins. The negatives are as load-bearing
     * as the positives: they prove absence follows from the model facts, so the covered set
     * cannot silently drift wide or narrow.
     */
    @Test
    void familyWitnessesAndBoundaryPins() {
        // Positive witness: the record-sourced carrier.
        assertThat(launchers.rowFor("FilmPayload", "film"))
            .hasValueSatisfying(row -> {
                assertThat(row.unit().methodName()).isEqualTo("rowsFilm");
                assertThat(row.unit().owner().fqcn())
                    .isEqualTo(OUTPUT_PACKAGE + ".fetchers.FilmPayloadFetchers");
            });

        // The batched polymorphic pair's interface half: emitted-and-uncommitted by decision.
        // Model fact first (the fixture really instantiates the leaf), then the absence.
        assertThat(model.field("City", "namedPlaces"))
            .as("an interface-typed list child with a table-bound participant classifies to the"
                + " batched interface leaf")
            .isInstanceOf(ChildField.BatchedInterfaceField.class);
        assertThat(launchers.rowFor("City", "namedPlaces"))
            .as("the batched polymorphic pair is emitted-and-uncommitted: rows methods are named"
                + " through the GeneratedUnits scheme with no launcher row behind them")
            .isEmpty();

        // Encoded DML: the return arm carries no reentry, so the coordinate mints no row. The
        // model leg is the return-arm fact, deliberately not emitsKeyedReQuery(), which is true
        // for an Encoded DELETE while the relation still mints nothing.
        var deleteFilm = (MutationField.DmlTableField) model.field("Mutation", "deleteFilm");
        assertThat(deleteFilm.returnExpression())
            .as("a DELETE returning ID carries the encoded-single return arm")
            .isInstanceOf(DmlReturnExpression.EncodedSingle.class);
        assertThat(LauncherCommands.covers(model, deleteFilm))
            .as("the membership verdict excludes the encoded return arms (no reentry member)")
            .isFalse();
        assertThat(launchers.rowFor("Mutation", "deleteFilm")).isEmpty();

        // Projected DML: the reentry companion's name rides the row's UnitMethodRef (the one
        // minting locus), the source arm carries the correlation, and the delivery is the
        // ReturningKeyed biconditional partner.
        OutputField createFilm = (OutputField) model.field("Mutation", "createFilm");
        assertThat(createFilm.emitsKeyedReQuery()).isTrue();
        assertThat(launchers.rowFor("Mutation", "createFilm"))
            .hasValueSatisfying(row -> {
                assertThat(row.unit().methodName()).isEqualTo("rowsCreateFilm");
                assertThat(row.unit().owner().fqcn())
                    .isEqualTo(OUTPUT_PACKAGE + ".fetchers.MutationFetchers");
                assertThat(row.source()).isInstanceOf(LaunchSource.ProjectedReentry.class);
                assertThat(row.invocation()).isInstanceOf(Invocation.ReturningKeyed.class);
            });
    }
}
