package no.sikt.graphitron.emit;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.plan.EmitPlan;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.On;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link RoutineWriteQuery}'s rows against the classifier: membership equals the routine-write
 * leaves' coordinates derived from the model, and each row's catalog facts join back to the leaf's
 * own classified chain. The store states what a coordinate's emission reads, the walk what it
 * should read, so a divergence fails here rather than as changed output several tiers down.
 *
 * <p>One schema carries every mutation shape so membership is tested against a live non-member: a
 * one-hop chain write, a two-hop chain write (which states the lift's hop and its keying a one-hop
 * chain leaves unstated), an object-result write, and a DML insert. It is the
 * {@code scenarios/routine-write} fact document's: the plan is read off the document's graph in the
 * shared population, and the classified model it is compared with is the walk over the schema the
 * document composes, which the shared fact graphs do not build.
 */
@PipelineTier
class RoutineWriteQueryTest {

    /** The schema the {@code scenarios/routine-write} fact document composes. */
    private static final String SDL = Scenario.load("scenarios/routine-write").composed();

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static GraphitronSchema model;
    private static EmitPlan plan;
    private static RoutineWriteQuery.Rows routineWrites;

    @BeforeAll
    static void readRows() {
        model = TestSchemaHelper.walkBundle(SDL).model();
        plan = TestSchemaHelper.documentPlan(FACTS, "scenarios/routine-write");
        routineWrites = FACTS.read("scenarios/routine-write", graph -> RoutineWriteQuery.framed(graph.handle()));
    }

    @Test
    void theRowsAreExactlyTheRoutineWritingCoordinates() {
        var declared = model.fields().entrySet().stream()
            .filter(e -> e.getValue() instanceof MutationField.MutationRoutineWriteField
                || e.getValue() instanceof MutationField.MutationRoutineWriteRecordField)
            .map(e -> e.getKey().getTypeName() + "." + e.getKey().getFieldName())
            .collect(Collectors.toSet());

        assertThat(declared)
            .as("the fixture declares both routine-write shapes; a membership test against an"
                + " empty derived set would pass vacuously")
            .isNotEmpty();
        assertThat(routineWrites.rows().stream().map(r -> r.typeName() + "." + r.fieldName()))
            .as("the store admits exactly the classifier's routine-write leaves")
            .containsExactlyInAnyOrderElementsOf(declared);
    }

    @Test
    void aDmlMutationHasNoRow() {
        assertThat(routineWrites.rowFor("Mutation", "createFilm"))
            .as("a DML write emits no routine call")
            .isEmpty();
    }

    @Test
    void theRowsAreDisjointFromTheLauncherRelation() {
        var launcherKeys = plan.launchers().rows().stream()
            .map(no.sikt.graphitron.command.LauncherCommand::coordinate)
            .collect(Collectors.toSet());
        assertThat(routineWrites.rows().stream()
                .map(r -> FieldCoordinates.coordinates(r.typeName(), r.fieldName())))
            .as("one coordinate, one owning emitter: a routine write's entry point is never also a"
                + " launcher's")
            .noneMatch(launcherKeys::contains);
    }

    @Test
    void theRowsAreKeyedByCoordinate() {
        var row = chainRow("rentFilm");
        assertThatThrownBy(() -> new RoutineWriteQuery.Rows(List.of(row, row)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("keyed by coordinate");
    }

    @Test
    void theChainRowCarriesTheCallAndItsArguments() {
        var row = chainRow("rentFilm");

        assertThat(row.call().methodName())
            .as("the write is the declared routine call")
            .isEqualTo("rentFilm");
        assertThat(row.call().arguments())
            .as("the routine's IN parameters in declaration order, each filled with the argument the"
                + " author's argMapping lands on, a plain value with no decode")
            .extracting(RoutineArgumentQuery.Argument::parameterName, RoutineArgumentQuery.Argument::pathNames,
                RoutineArgumentQuery.Argument::nodeId)
            .containsExactly(tuple("pInventoryId", List.of("inventoryId"), false),
                tuple("pCustomerId", List.of("customerId"), false));
        assertThat(row.returnTypeName()).isEqualTo("Rental");
        assertThat(row.listReturn())
            .as("the field returns a list")
            .isTrue();
    }

    @Test
    void aOneHopChainIsItsClassifiedChain() {
        assertMatchesItsClassifiedChain("rentFilm");
    }

    /**
     * The write captures the anchor's key and the lift reads on from there: the classified chain's
     * second hop is the lift's one hop, and the one-hop chain's lift has none.
     */
    @Test
    void aTwoHopChainLiftsAlongTheHopAfterItsAnchor() {
        assertMatchesItsClassifiedChain("rentFilmCustomer");
        var hop1 = (JoinStep.Hop) hopsOf("rentFilmCustomer").get(1);
        assertThat(pathOf(liftOf("rentFilmCustomer")).hops())
            .extracting(h -> h.target().tableClassName())
            .as("one hop after the anchor, to the classified second hop's table")
            .containsExactly(CatalogRefs.tableClass(hop1.targetTable()).canonicalName());
        assertThat(liftOf("rentFilmCustomer").page().table().tableName())
            .as("the lift reads its target off the last hop's table")
            .isEqualTo("customer");
        assertThat(pathOf(liftOf("rentFilm")).hops())
            .as("a one-hop chain lifts off its anchor itself")
            .isEmpty();
    }

    /**
     * A hop crossing a real foreign key carries that key's column pairs, oriented the way the step
     * walks it, which is what the emitter joins on.
     */
    @Test
    void aHopAfterTheAnchorPairsTheForeignKeyItCrosses() {
        var lift = liftOf("rentFilmCustomer");
        var hop = pathOf(lift).hops().getFirst();

        assertThat(hop.pairs())
            .extracting(p -> p.from().javaName(), p -> p.to().javaName())
            .as("and pairs the two ends of that key, side for side")
            .containsExactly(tuple("CUSTOMER_ID", "CUSTOMER_ID"));
        assertThat(lift.slotted())
            .as("a rental reaches one customer along the key it declares, so each record answers in a slot of its own")
            .isTrue();
    }

    @Test
    void theCarrierRowCarriesWhatItsCaptureNeeds() {
        var row = (RoutineWriteQuery.ObjectResult) routineWrites
            .rowFor("Mutation", "rentFilmPayload").orElseThrow();

        assertThat(row.call().methodName()).isEqualTo("rentFilm");
        assertThat(row.reRead().fieldName()).isEqualTo("rental");
        assertThat(row.reRead().table().sqlName())
            .as("the captured keys are typed under the re-read table's own key fields")
            .isEqualTo("rental");
        assertThat(row.reRead().capturedPairs().stream().map(p -> p.target().javaName()))
            .as("the re-reading field correlates on the re-read table's key")
            .containsExactly("RENTAL_ID");
        assertThat(row.reRead().listReturn())
            .as("the re-reading field is single, this shape's only cardinality claim")
            .isFalse();
    }

    private static void assertMatchesItsClassifiedChain(String fieldName) {
        var row = chainRow(fieldName);
        var hops = hopsOf(fieldName);
        var hop0 = (JoinStep.Hop) hops.get(0);

        assertThat(row.anchor().tableClassName())
            .as("the write captures the key of hop 0's table, carried as its captured class name")
            .isEqualTo(CatalogRefs.tableClass(hop0.targetTable()).canonicalName());
        assertThat(pathOf(liftOf(fieldName)).anchor().tableClassName())
            .as("and the lift departs from that table")
            .isEqualTo(row.anchor().tableClassName());
        assertThat(pathOf(liftOf(fieldName)).hops())
            .as("one lift hop per classified hop after the anchor")
            .hasSize(hops.size() - 1);
        var hop0Slots = ((On.ColumnPairs) hop0.on()).slots();
        assertThat(row.capturedPairs())
            .as("the captured pairing is hop 0's own, cell for cell and side for side")
            .extracting(p -> p.source().javaName(), p -> p.target().javaName())
            .containsExactlyElementsOf(hop0Slots.stream()
                .map(s -> tuple(s.sourceSide().javaName(), s.targetSide().javaName())).toList());
        assertThat(row.capturedPairs().stream().map(p -> p.source().javaName()))
            .as("the routine's result rows carry the rental key")
            .containsExactly("RENTAL_ID");
        assertThat(row.capturedPairs().stream().map(p -> p.source().bindingType()))
            .as("each captured column carries its bound Java type as a name, which is what lets"
                + " the emitter declare the key record with no live catalog")
            .containsExactly("java.lang.Integer");
    }

    private static RoutineWriteQuery.RecordsResult chainRow(String fieldName) {
        return (RoutineWriteQuery.RecordsResult) routineWrites.rowFor("Mutation", fieldName)
            .orElseThrow();
    }

    /** The lift read beside a records result's row. */
    private static ChildLoadQuery.Load liftOf(String fieldName) {
        return routineWrites.liftFor(chainRow(fieldName)).orElseThrow();
    }

    /** The leaf's own classified chain, which every chain check above joins back to. */
    private static List<JoinStep> hopsOf(String fieldName) {
        return ((MutationField.MutationRoutineWriteField) model.fields()
            .get(FieldCoordinates.coordinates("Mutation", fieldName))).chain().hops();
    }

    /** The path a load over one table reaches its rows along. */
    private static ChildLoadQuery.Path pathOf(ChildLoadQuery.Load load) {
        return ((ChildLoadQuery.OneTable) load.reads()).path();
    }
}
