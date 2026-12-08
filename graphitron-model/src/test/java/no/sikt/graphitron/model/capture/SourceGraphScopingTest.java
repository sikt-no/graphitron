package no.sikt.graphitron.model.capture;

import no.sikt.graphitron.model.read.SourceGraph;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.run.GraphIdentity;

/**
 * Turning a source file into the graph whose facts answer for it, which is the read a consumer
 * holding a buffer has to make before it can query anything graph-keyed.
 *
 * <p>The interesting case is the one a projection could not represent at all: a schema file two
 * modules both read is a member of both graphs, and both memberships are true. The store says so
 * because {@code store_graph_source} puts no uniqueness on {@code source_name}, and the resolution
 * hands the ambiguity back rather than resolving it by row order, where the answer would depend on
 * which module's build happened to run first.
 *
 * <p>One store lent from the pool holds every graph the cases ask about: one file read by one graph,
 * and another file read by two, the same file read by two modules into the one store a workspace
 * shares. What each resolution answers is read inside the lend, and the cases assert it.
 */
class SourceGraphScopingTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String SDL = """
        type Query { films: [Film!]! }
        type Film { title: String }
        """;

    /**
     * What the resolutions answered: for the file one graph read, for the file two graphs read, and
     * for a file no graph read; the whole set read in one call and the statements it cost; and the
     * empty set and what it cost.
     */
    private record Answers(String onlyReader, String api, String downstream,
                           String read, String shared, String unread,
                           SourceGraph ofRead, boolean resolvedOnItsOwnSurface, SourceGraph ofShared,
                           SourceGraph ofUnread, Map<String, SourceGraph> ofAll, int ofAllCost,
                           Map<String, SourceGraph> ofNone, int ofNoneCost) {}

    private static Answers answers;

    @BeforeAll
    static void threeGraphs() {
        answers = FACTS.lend(null, List.of(), lent -> {
            var dsl = lent.dsl();
            Path one = lent.directory().resolve("one");
            Path both = lent.directory().resolve("both");
            CapturedStore.writeSource(one, SDL);
            CapturedStore.writeSource(both, SDL);
            String onlyReader = lent.graphName() + ".only-reader";
            String downstream = lent.graphName() + ".downstream";
            String api = lent.graphName() + ".api";
            captureAs(dsl, onlyReader, one);
            captureAs(dsl, downstream, both);
            captureAs(dsl, api, both);

            String read = fixtureSourceName(one);
            String shared = fixtureSourceName(both);
            String unread = one.resolve("written-since-the-last-capture.graphqls").toString();
            var ofRead = SourceGraph.of(dsl, read);
            boolean ownSurface = ofRead instanceof SourceGraph.Scoped scoped && scoped.handle().dsl() == dsl;
            var allCost = new AtomicInteger();
            var ofAll = SourceGraph.ofAll(counting(dsl, allCost), List.of(read, unread));
            var noneCost = new AtomicInteger();
            var ofNone = SourceGraph.ofAll(counting(dsl, noneCost), List.of());
            return new Answers(onlyReader, api, downstream, read, shared, unread, ofRead, ownSurface,
                SourceGraph.of(dsl, shared), SourceGraph.of(dsl, unread), ofAll, allCost.get(), ofNone,
                noneCost.get());
        });
    }

    @Test
    void aSourceOneGraphReadResolvesToThatGraphsHandle() {
        assertThat(answers.ofRead())
            .isInstanceOfSatisfying(SourceGraph.Scoped.class, scoped ->
                assertThat(scoped.handle().graphName()).isEqualTo(answers.onlyReader()));
        assertThat(answers.resolvedOnItsOwnSurface())
            .as("the handle reads through the surface it resolved on, not a new one")
            .isTrue();
    }

    @Test
    void aSourceTwoGraphsReadHandsBackBothRatherThanPickingOne() {
        assertThat(answers.ofShared())
            .isInstanceOfSatisfying(SourceGraph.Shared.class, shared -> {
                assertThat(shared.sourceName()).isEqualTo(answers.shared());
                assertThat(shared.graphNames())
                    .as("both memberships, ordered by name so a render is stable")
                    .containsExactly(answers.api(), answers.downstream());
            });
    }

    @Test
    void aSourceNoGraphHasReadIsUncaptured() {
        assertThat(answers.ofUnread()).isEqualTo(new SourceGraph.Uncaptured(answers.unread()));
    }

    @Test
    void manySourcesResolveInOneQueryAndEveryOneIsAnswered() {
        // The read a whole recalculation makes. Resolving each document separately cost a query per
        // document before a single fact had been read, which for a drain of open files was half its
        // statements; a source no graph has read is answered rather than left out, so a caller reads
        // every source it asked about out of the result.
        assertThat(answers.ofAllCost())
            .as("one query for the whole set, not one per source")
            .isEqualTo(1);
        assertThat(answers.ofAll()).containsOnlyKeys(answers.read(), answers.unread());
        assertThat(answers.ofAll().get(answers.read())).isInstanceOf(SourceGraph.Scoped.class);
        assertThat(answers.ofAll().get(answers.unread())).isEqualTo(new SourceGraph.Uncaptured(answers.unread()));
    }

    @Test
    void resolvingNoSourceCostsNoQuery() {
        assertThat(answers.ofNone()).isEmpty();
        assertThat(answers.ofNoneCost()).isZero();
    }

    /** The store's own surface, seen through a context that counts the statements it executes. */
    private static DSLContext counting(DSLContext dsl, AtomicInteger counted) {
        return DSL.using(dsl.configuration()
            .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                @Override
                public void executeStart(ExecuteContext ctx) {
                    counted.incrementAndGet();
                }
            })));
    }

    /** The fixture file's canonical name, spelled the way capture's membership row spells it. */
    private static String fixtureSourceName(Path directory) {
        return SchemaSource.file(CapturedStore.fixtureFile(directory)).sourceName();
    }

    /**
     * Captures the one fixture file under {@code graphName}. Two calls with two names is the
     * shared-file case: the same file, read by two modules, into the one store a workspace shares.
     */
    private static void captureAs(DSLContext dsl, String graphName, Path directory) {
        CapturedStore.capture(dsl, new GraphIdentity(graphName, directory),
            CapturedStore.corpusOf(directory), null);
    }
}
