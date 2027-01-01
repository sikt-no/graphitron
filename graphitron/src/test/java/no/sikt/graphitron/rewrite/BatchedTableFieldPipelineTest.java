package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.generators.TypeFetcherGenerator;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.ParentCorrelation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

/**
 * SDL → classified schema → generated {@code TypeSpec} pipeline tests for
 * {@link no.sikt.graphitron.rewrite.model.ChildField.BatchedTableField} emission (argres Phase 2b C1).
 *
 * <p>Verifies the structural contract: a {@code @splitQuery} child field produces a
 * DataLoader-registering fetcher (returning {@code CompletableFuture}) and a paired rows method
 * (taking {@code List<RowN>, DataFetchingEnvironment} and returning {@code List<List<Record>>}
 * for list cardinality). The shared {@code scatterByIdx} helper is emitted exactly once per
 * fetcher class containing any Split* field.
 */
@PipelineTier
class BatchedTableFieldPipelineTest {

    // ===== single-cardinality @splitQuery =====

    @Test
    void noSplitFields_noScatterByIdxHelper() {
        var schema = TestSchemaHelper.buildSchema("""
            type Language @table(name: "language") { name: String }
            type Film @table(name: "film") {
                language: Language @reference(path: [{key: "film_language_id_fkey"}])
            }
            type Query { film: Film }
            """);

        var filmFetchers = TypeFetcherRenderTestSupport.generate(schema, DEFAULT_OUTPUT_PACKAGE).stream()
            .filter(t -> t.name().equals("FilmFetchers"))
            .findFirst()
            .orElseThrow();

        assertThat(filmFetchers.methodSpecs()).extracting(m -> m.name())
            .doesNotContain("scatterByIdx");
    }

    // Connection cardinality: none here. The class a batched connection's producer builds is the
    // store's answer for the field, so it is pinned over captured graphs: the class by
    // ConnectionClassPipelineTest, the producers' typed return and one-statement batching by
    // ConnectionProducersExecutionTest, and the per-parent scatter, counts and @orderBy partitions
    // by GraphQLQueryTest's splitQueryConnection_* execution tests.

    // ===== BatchedTableField under NestingField =====

    @Test
    void nestingFieldWithSplitQueryChild_producesNestedFetchersClass_outerUnaffected(@TempDir java.nio.file.Path directory) {
        // Store-backed: the nesting field's own fetcher is the store's, read off the unit projecting it.
        var all = TestSchemaHelper.storeBackedFetchers(directory, """
            type Actor @table(name: "actor") { name: String }
            type FilmInfo {
                cast: [Actor!]! @splitQuery
                    @reference(path: [{key: "film_actor_film_id_fkey"}, {key: "film_actor_actor_id_fkey"}])
            }
            type Film @table(name: "film") { info: FilmInfo }
            type Query { film: Film }
            """);

        var filmInfoFetchers = all.stream()
            .filter(t -> t.name().equals("FilmInfoFetchers"))
            .findFirst()
            .orElseThrow();
        var methodNames = filmInfoFetchers.methodSpecs().stream().map(m -> m.name()).toList();
        // The store's split child: the fetcher and the batch load it registers beside it.
        assertThat(methodNames).contains("cast", "cast$Load");
        assertThat(methodNames).doesNotContain("wiring");

        var filmFetchers = all.stream()
            .filter(t -> t.name().equals("FilmFetchers"))
            .findFirst()
            .orElseThrow();
        assertThat(filmFetchers.methodSpecs().stream().map(m -> m.name()).toList())
            .doesNotContain("cast", "cast$Load");
    }

    // ===== hop-0 filter grain + topology =====

    @Test
    void hop0Filter_tableBackedParent_keysOnParentPkAndAnchorsParent() {
        // A single-cardinality @splitQuery whose hop-0 {key:, condition:} element folds a
        // filter into Hop.filter. The filter reads the parent row, so the batch must key on the
        // parent PK (not the FK slot, which for parent-holds-FK is address_id) and the correlation
        // must anchor the parent table — the OnParentJoin arm. This is the coverage whose absence
        // kept the bug latent: no fixture authored a hop-0 {key:, condition:} on a split path.
        var schema = TestSchemaHelper.buildSchema("""
            type Customer @table(name: "customer") {
                address: Address @splitQuery @reference(path: [
                    {key: "customer_address_id_fkey", condition: {className: "no.sikt.graphitron.rewrite.TestConditionStub", method: "join"}}
                ])
            }
            type Address @table(name: "address") { district: String }
            type Query { customer: Customer }
            """);
        var field = (ChildField.BatchedTableField) schema.field("Customer", "address");

        assertThat(field.joinPath().get(0))
            .as("hop 0 folds the condition into Hop.filter")
            .isInstanceOfSatisfying(JoinStep.Hop.class, h -> assertThat(h.filter()).isNotNull());
        assertThat(field.parentCorrelation())
            .as("hop-0 filter lands the parent-anchor arm")
            .isInstanceOf(ParentCorrelation.OnParentJoin.class);
        assertThat(field.sourceKey().columns()).extracting(ColumnRef::sqlName)
            .as("parent-PK grain, not the FK slot (address_id)")
            .containsExactly("customer_id");
    }

    @Test
    void hop1Filter_keepsSlotKeyAndOnFkSlots() {
        // Sibling guard: a filter on hop 1 (not hop 0) is unaffected — hop 0 stays a
        // filter-less FK head, so the arm stays OnFkSlots and the batch keeps its slot-tuple key.
        // Only a hop-0 filter reads the parent row and forces the parent-anchor reclassification.
        var schema = TestSchemaHelper.buildSchema("""
            type Actor @table(name: "actor") { name: String }
            type Film @table(name: "film") {
                actors: [Actor!]! @splitQuery @reference(path: [
                    {key: "film_actor_film_id_fkey"},
                    {key: "film_actor_actor_id_fkey", condition: {className: "no.sikt.graphitron.rewrite.TestConditionStub", method: "join"}}
                ]) @defaultOrder(primaryKey: true)
            }
            type Query { film: Film }
            """);
        var field = (ChildField.BatchedTableField) schema.field("Film", "actors");

        assertThat(field.joinPath().get(0))
            .as("hop 0 carries no filter")
            .isInstanceOfSatisfying(JoinStep.Hop.class, h -> assertThat(h.filter()).isNull());
        assertThat(field.joinPath().get(1))
            .as("hop 1 carries the filter")
            .isInstanceOfSatisfying(JoinStep.Hop.class, h -> assertThat(h.filter()).isNotNull());
        assertThat(field.parentCorrelation())
            .as("filter-less FK head keeps OnFkSlots")
            .isInstanceOf(ParentCorrelation.OnFkSlots.class);
        assertThat(field.sourceKey().columns()).extracting(ColumnRef::sqlName)
            .as("slot-tuple grain unchanged")
            .containsExactly("film_id");
    }
}
