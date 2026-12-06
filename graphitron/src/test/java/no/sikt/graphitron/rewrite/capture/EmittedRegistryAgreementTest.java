package no.sikt.graphitron.rewrite.capture;

import no.sikt.graphitron.model.test.CatalogInput;

import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaPrinter;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.model.schema.DeclaredDirectives;
import no.sikt.graphitron.model.schema.DirectiveSupportTypes;
import no.sikt.graphitron.model.schema.EmittedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.model.test.CorpusDocuments;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The two producers of the emitted schema, compared document by document over the whole corpus.
 *
 * <p>The schema graphitron emits is produced twice today. {@code ConnectionPromoter} expands
 * {@code @asConnection} inside the classification walk and rebuilds the assembled schema from the
 * walk's output; {@code EmittedRegistry} patches the transcribed registry from the rows capture
 * wrote and assembles that. Two producers of one population is the thing being removed, and this is
 * the gate that says what removing it would cost: it prints both through one {@link SchemaPrinter}
 * and compares the text, which is the artifact a consumer actually receives rather than a proxy for
 * it. The store-derived schema holds only what is published, so the incumbent is printed through
 * the filters its own publishing applied.
 *
 * <p>Every document, both directions, no hand-picked list. A comparison scoped to what someone
 * expected to differ cannot see the case nobody thought of, and the whole point here is the case
 * nobody thought of. The corpus is swept as a whole and the disagreements are an output.
 *
 * <h3>What it costs</h3>
 *
 * <p>One capture per document, each document a case of its own that runs concurrently with the
 * others and with other classes: a document's comparison is self-contained, its own walk, its own
 * capture and its own verdict, so nothing orders it after another document's. The capture is paid for
 * every document rather than sampled: this gate exists to be run while there are two producers and
 * to be deleted with the second one, a standing comparison between two producers being a standing
 * acceptance that there are two.
 *
 * <p>The captures read the corpus inline rather than as fact documents, because the corpus is not
 * one: its documents carry a classification verdict and their own prelude, and they are read over
 * this module's own test classes ({@link TestSchemaHelper#testClasspath()}), which no fact document
 * states. A classpath no document states takes one store of the population, so the cases' captures
 * take that store's lock one capture at a time; what runs concurrently is each case's walk and
 * comparison, and the other classes' work beside them.
 *
 * <h3>The two producers agree, over every document</h3>
 *
 * <p>{@link #KNOWN_DISAGREEMENTS} is a ratchet, not an exemption list: the sweep stays total, a new
 * difference fails the build, and so does an old one fixed without being struck off.
 *
 * <p>It held one entry, and what that entry is matters more than the count. Three causes have been
 * found here. Two were capture stating something the run does not emit, and both were fixed in
 * capture. The third is the reverse: the store is right and the synthesis is wrong, so it is
 * recorded rather than repaired, and the difference ships the day the generator reads the store.
 * A ratchet that only ever went to zero could not have said that; it would have pushed a defect
 * into capture to make two producers agree on it.
 *
 * <ul>
 *   <li><b>The carrier lost the author's outer non-null.</b> {@code ConnectionPromoter} carries the
 *       authored expression's outer nullability across the rewrite, so {@code films: [Film!]!}
 *       emits as {@code QueryFilmsConnection!}; {@code the emitted anchoring.rewriteCarrier} wrote a bare
 *       nullable name unconditionally. Four documents disagreed on exactly that character. The
 *       expansion replaces what a field returns and says nothing about whether the field may be
 *       null, so the author's claim survives it, and a row saying otherwise described a schema the
 *       run does not emit.</li>
 *   <li><b>The facet machinery had no capture-side producer.</b> The decode was never the gap:
 *       the @asFacet applications were captured and {@code graphitron_connection_facet}
 *       already resolved which facets a carrier surfaces and in what order, its own comment naming
 *       itself what a consumer emitting a faceted connection reads. What was missing was the mint,
 *       which {@code the emitted anchoring.expandFacets} now does from that relation. It came down to one
 *       description differing on one line after the types already matched, which is the kind of
 *       last mile a relation-count comparison would have called agreement.</li>
 * </ul>
 *
 * <h3>The one difference that is not a defect in capture</h3>
 *
 * <p><b>An authored pagination argument is replaced rather than yielded to.</b> Where an author
 * declares {@code first} themselves, {@code ConnectionPromoter.rewriteCarrierField} appends its own
 * over the top, so a bare {@code first: Int} comes back as {@code first: Int = 100} carrying the
 * connection's page size the author never wrote. The expansion yields per name, so the store keeps
 * the declaration as written. An expansion that silently rewrites what an author declared is the
 * defect, and it is the synthesis that has it.
 *
 * <p>This one is worth stating plainly because it is a schema change rather than an internal
 * correction. A consumer who declared {@code first} has been receiving an argument with a default
 * they did not ask for, and a client omitting the argument was paging at that default; after the
 * switch the argument is emitted as declared. The corpus carries the shape as
 * {@code authored-pagination-argument} so the difference is exercised rather than remembered.
 *
 * <p>It also changes the retirement condition. This gate was built to reach an empty set, and the
 * condition is now an empty set <em>or</em> a set holding only differences where the store is the
 * better answer. That is a weaker statement and it has to be read, not counted, which is why the
 * entry carries its reasoning here rather than only its id.
 */
@PipelineTier
class EmittedRegistryAgreementTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The corpus documents whose two printings differ today. Struck off as each cause is settled; a
     * document that starts or stops disagreeing fails this test either way.
     *
     * <p>{@code node-type-id} is the second kind: the store emits something the walk never will. A
     * graph composing {@code @nodeType} gets the directive and its definition from the store, and the
     * walk is deliberately not taught to emit them, a second producer of one population being what
     * this gate exists to remove. It leaves the set when the walk does, and nothing else would
     * remove it.
     *
     * <p>The entry for {@code authored-pagination-argument} is not owed a fix in capture. The synthesis replaces an authored
     * {@code first} with one carrying the connection's page size, and the store yields to what the
     * author wrote; the class comment argues why that makes the store right. It stops being a
     * disagreement when the synthesis goes, not when capture changes.
     */
    private static final Set<String> KNOWN_DISAGREEMENTS =
        Set.of("authored-pagination-argument", "node-type-id");

    /** The corpus documents, one case each. */
    static List<CorpusDocuments.Document> documents() {
        return CorpusDocuments.documents();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    @Execution(ExecutionMode.CONCURRENT)
    @DisplayName("the store-derived schema and the incumbent agree on the document, or differ where recorded")
    void theProducersAgreeExceptWhereRecorded(CorpusDocuments.Document document) {
        var ctx = TestConfiguration.testContext();
        var jooq = CatalogInput.of(ctx);
        var classpath = TestSchemaHelper.testClasspath();
        var printer = new SchemaPrinter(SchemaPrinter.Options.defaultOptions()
            .includeDirectives(true)
            .includeSchemaDefinition(true));
        String sdl = CorpusDocuments.prelude() + document.sdl();

        GraphQLSchema incumbent;
        GraphitronSchema model;
        try {
            // The walk's own synthesis, reached directly. TestSchemaHelper.buildBundle
            // hands back the store-derived schema now, so going through it would
            // compare the derivation with itself and agree vacuously.
            var bundle = GraphitronSchemaBuilder.buildBundle(
                TestSchemaHelper.parseRegistryWithPrelude(sdl), ctx);
            incumbent = bundle.assembled();
            model = bundle.model();
        } catch (RuntimeException e) {
            throw new AssertionError(UNUSABLE + document.id() + ": the incumbent refused the document: "
                + brief(e), e);
        }

        var assembly = FACTS.readInline("fixture", sdl, jooq, classpath,
            graph -> SchemaAssembly.of(EmittedRegistry.derive(graph.registry(), graph.handle())
                .registry()));
        if (!(assembly instanceof SchemaAssembly.Assembled assembled)) {
            var rejected = (SchemaAssembly.Rejected) assembly;
            throw new AssertionError(UNUSABLE + document.id() + ": the derived registry did not assemble: "
                + rejected.errors().stream().limit(3)
                    .map(e -> e.errorClass() + " " + e.message()).toList());
        }
        GraphQLSchema derived = assembled.schema();

        String left = published(model).print(incumbent);
        String right = printer.print(derived);
        if (KNOWN_DISAGREEMENTS.contains(document.id())) {
            assertThat(left)
                .as("%s is recorded as a disagreement and the two producers now agree on it: strike it "
                    + "off the recorded set", document.id())
                .isNotEqualTo(right);
        } else {
            // An id says that a document disagrees and not about what, which is the first
            // thing a reader needs and the one thing an id cannot carry. The first
            // differing line is usually the whole answer: both sides are printed by one
            // printer in a stable order, so they diverge at the element that differs.
            assertThat(left.equals(right))
                .as("the two producers' printed schemas of %s differ: %s", document.id(),
                    left.equals(right) ? "" : firstDifference(left, right))
                .isTrue();
        }
    }

    /**
     * The recorded set stays a statement about the corpus: an entry whose document has left it can
     * no longer be checked by any case, so it fails here rather than lingering unread.
     */
    @Test
    @DisplayName("every recorded disagreement names a corpus document")
    void theRecordedDisagreementsAreCorpusDocuments() {
        var ids = documents().stream().map(CorpusDocuments.Document::id).toList();
        assertThat(ids).as("the corpus loaded").isNotEmpty();
        assertThat(ids)
            .as("a recorded disagreement whose document left the corpus is struck off with it")
            .containsAll(KNOWN_DISAGREEMENTS);
    }

    private static final String UNUSABLE = "a document neither producer could answer for is a failure "
        + "of this gate, not a disagreement: the comparison never ran for it. ";

    /**
     * The incumbent as it publishes: the store-derived schema holds only what is published, so the
     * walk's schema is printed through the filters its publishing applied, graphitron's own
     * directives left out and the support types its classification did not retain dropped. The
     * comparison is then of the two populations a consumer would receive.
     */
    private static SchemaPrinter published(GraphitronSchema model) {
        var generatorOnly = DeclaredDirectives.names();
        return new SchemaPrinter(SchemaPrinter.Options.defaultOptions()
            .includeSchemaDefinition(true)
            .includeDirectiveDefinition(name -> !generatorOnly.contains(name))
            .includeDirectives(name -> !generatorOnly.contains(name))
            .includeSchemaElement(element -> !(element instanceof GraphQLNamedType named
                && DirectiveSupportTypes.isSupportType(named.getName())
                && !model.types().containsKey(named.getName()))));
    }

    /** The first line the two printed schemas differ at, with a little of each side. */
    private static String firstDifference(String left, String right) {
        var a = left.split("\n");
        var b = right.split("\n");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            if (!a[i].equals(b[i])) {
                return "line " + (i + 1) + ", incumbent [" + a[i].strip()
                    + "] derived [" + b[i].strip() + "]";
            }
        }
        return "one is a prefix of the other, incumbent " + a.length
            + " lines and derived " + b.length;
    }

    private static String brief(RuntimeException e) {
        String message = e.getMessage();
        if (message == null) return e.getClass().getSimpleName();
        return message.length() > 160 ? message.substring(0, 160) + "…" : message;
    }
}
