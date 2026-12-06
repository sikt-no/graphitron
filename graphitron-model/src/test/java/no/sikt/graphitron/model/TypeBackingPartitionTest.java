package no.sikt.graphitron.model;

import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.ClasspathFixtures;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.CODE_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which class backs a type, read by graphs whose classpaths differ, sharing one store.
 *
 * <p>What each graph's classpath makes of the one schema, {@code shapes/type-backing-partition}, is
 * claimed by the documents reading it over the corpus and over the classpath fixtures:
 * {@code defects/type-backing-partition-corpus}, {@code -library-named}, {@code -library-nameless}
 * and {@code scenarios/type-backing-partition-corpus-and-library}. The population reads each in a
 * store of its classpath's own. What is left here is the partition: the graphs captured into one
 * store, each answering what it answers alone, so a graph is grounded and hops on its own classpath
 * only.
 *
 * <p>Order is part of it. The corpus-and-library graph shares the library's entry with the library
 * graphs and its corpus entries with the corpus graph, and an entry another graph has already read
 * is not read again, so whichever graph reads an entry first writes the rows every later graph
 * reads. Those rows have to be what the entry declares, whatever was read beside it, or a graph read
 * first decides what the ones after it answer.
 *
 * <p>So the partition cases capture into a store the pool lends under a mixed key: graphs of several
 * classpaths in one store, in an order they choose, which the pool's stores keyed by one classpath
 * never hold. Each case keys its own order, so the store it is lent has read no entry before it.
 * The entry's own rows are read off the population, whose store for the corpus-and-library graph
 * holds that classpath's graphs alone.
 */
class TypeBackingPartitionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String OWN = "defects/type-backing-partition-corpus";
    private static final String NAMED = "defects/type-backing-partition-library-named";
    private static final String NAMELESS = "defects/type-backing-partition-library-nameless";
    private static final String BOTH = "scenarios/type-backing-partition-corpus-and-library";

    @Test
    @DisplayName("a graph is grounded and hops on its own classpath only, beside graphs of other classpaths")
    void aGraphIsGroundedAndHopsOnItsOwnMembershipOnly() {
        assertEachAnswersAsAlone("every-classpath",
            graphs("own", OWN, "named", NAMED, "nameless", NAMELESS, "both", BOTH));
    }

    @Test
    @DisplayName("a graph reading an entry first does not decide what a later graph on that entry answers")
    void aGraphReadFirstDoesNotDecideALaterOnesAnswer() {
        assertEachAnswersAsAlone("both-then-named", graphs("both", BOTH, "named", NAMED));
    }

    @Test
    @DisplayName("what the store holds for an entry read beside others is what it holds read alone")
    void anEntrysRowsAreTheEntrysAlone() {
        var library = ClasspathFixtures.entries("library-named").getFirst().path().toString();
        List<String> afterTheCorpus = FACTS.read(BOTH, both -> declared(both.handle().dsl(), library));
        assertThat(afterTheCorpus)
            .as("the library's entry read after the corpus, against the library read alone")
            .isNotEmpty()
            .containsExactlyInAnyOrderElementsOf(FACTS.read(NAMED,
                alone -> declared(alone.handle().dsl(), library)));
    }

    @Test
    @DisplayName("graphs on the same entries in the same order share one classpath and its classes; another order is another classpath")
    void oneOrderedClasspathIsSharedAndAnotherOrderIsNot() {
        var jooq = CatalogInput.of(TestRunContext.of());
        var library = ClasspathFixtures.entries("library-named").getFirst().path().toString();
        String holder = "no.sikt.graphitron.rewrite.test.services.FilmBlurbHolder";
        FACTS.lendMixed("both-twice-then-named", jooq, lent -> {
            var dsl = lent.dsl();
            String first = lent.graphName() + ".both";
            String second = lent.graphName() + ".both-again";
            String named = lent.graphName() + ".named";
            for (var graph : List.of(first, second)) {
                CapturedStore.captureDocument(dsl, lent.directory().resolve(graph), BOTH, graph, jooq,
                    ClasspathCorpus.entries());
            }
            CapturedStore.captureDocument(dsl, lent.directory().resolve(named), NAMED, named, jooq,
                ClasspathCorpus.entries());

            assertThat(classpathOf(dsl, second))
                .as("two graphs reading the same entries in the same order name one classpath")
                .isEqualTo(classpathOf(dsl, first));
            assertThat(classesOf(dsl, first)).as("whose classes the graph read first resolves")
                .isNotEmpty()
                .containsKey(holder)
                .isEqualTo(classesOf(dsl, second));
            assertThat(sourceOf(dsl, first, holder)).as("the corpus's copy, its entry ranked first")
                .isNotEqualTo(library);
            assertThat(classpathOf(dsl, named)).as("a graph reading other entries names another classpath")
                .isNotEqualTo(classpathOf(dsl, first));

            // The second graph's build hands it the library first: the same entries, another order.
            var d = STORE_GRAPH_DEPENDENCY;
            dsl.update(d).set(d.POSITION, d.POSITION.plus(1)).where(d.GRAPH_NAME.eq(second)).execute();
            dsl.update(d).set(d.POSITION, 0)
                .where(d.GRAPH_NAME.eq(second)).and(d.SOURCE_NAME.eq(library)).execute();
            String shared = classpathOf(dsl, first);
            var before = classesOf(dsl, first);
            no.sikt.graphitron.model.capture.code.GraphClasses.write(dsl, second, java.time.LocalDateTime.now());

            assertThat(classpathOf(dsl, second)).as("another order names another classpath")
                .isNotEqualTo(shared);
            assertThat(sourceOf(dsl, second, holder)).as("on which the library's copy is the one seen")
                .isEqualTo(library);
            assertThat(classesOf(dsl, first)).as("and the first graph's classpath is as it was")
                .isEqualTo(before);
            assertThat(dsl.fetchCount(CODE_CLASSPATH, CODE_CLASSPATH.CLASSPATH_ID.eq(shared)))
                .as("still named by the first graph, so kept").isOne();
            return null;
        });
    }

    /** The ordered classpath {@code graph} reads. */
    private static String classpathOf(DSLContext dsl, String graph) {
        var g = CODE_GRAPH_CLASSPATH;
        return dsl.select(g.CLASSPATH_ID).from(g).where(g.GRAPH_NAME.eq(graph)).fetchOne(g.CLASSPATH_ID);
    }

    /** Each class name {@code graph}'s classpath declares, and the entry whose copy it sees. */
    private static Map<String, String> classesOf(DSLContext dsl, String graph) {
        var c = CODE_CLASSPATH_CLASS;
        return dsl.select(c.CLASS_NAME, c.SOURCE_NAME).from(c)
            .where(c.CLASSPATH_ID.eq(classpathOf(dsl, graph)))
            .fetchMap(c.CLASS_NAME, c.SOURCE_NAME);
    }

    /** The entry whose copy of {@code className} {@code graph} sees. */
    private static String sourceOf(DSLContext dsl, String graph, String className) {
        return classesOf(dsl, graph).get(className);
    }

    /**
     * Captures {@code graphs} in the order given into the store the pool lends under the mixed key
     * {@code order}, each under a name after the lent graph, and compares each to its document's
     * graph read alone.
     */
    private void assertEachAnswersAsAlone(String order, Map<String, String> graphs) {
        var jooq = CatalogInput.of(TestRunContext.of());
        var alone = new LinkedHashMap<String, List<String>>();
        graphs.forEach((graph, document) -> alone.put(graph, FACTS.read(document,
            read -> backings(read.handle().dsl(), read.handle().graphName()))));
        FACTS.lendMixed(order, jooq, lent -> {
            graphs.forEach((graph, document) -> CapturedStore.captureDocument(lent.dsl(),
                lent.directory().resolve(graph), document, lent.graphName() + "." + graph, jooq,
                ClasspathCorpus.entries()));
            graphs.forEach((graph, document) -> assertThat(backings(lent.dsl(), lent.graphName() + "." + graph))
                .as("%s read in the order %s, against %s read alone", graph, graphs.keySet(), document)
                .containsExactlyInAnyOrderElementsOf(alone.get(graph)));
            return null;
        });
    }

    /** Graph names and the documents they read, in the order given. */
    private static Map<String, String> graphs(String... pairs) {
        var graphs = new LinkedHashMap<String, String>();
        for (int i = 0; i < pairs.length; i += 2) {
            graphs.put(pairs[i], pairs[i + 1]);
        }
        return graphs;
    }

    private static List<String> backings(DSLContext dsl, String graph) {
        var b = GRAPHITRON_TYPE_BACKING;
        return dsl.select(b.TYPE_NAME, b.CLASS_NAME, b.DECLARED_VIA)
            .from(b)
            .where(b.GRAPH_NAME.eq(graph))
            .fetch(r -> r.value1() + "=" + r.value2() + " " + r.value3());
    }

    /** The classes, methods and read slots the store holds under one entry. */
    private static List<String> declared(DSLContext dsl, String source) {
        var c = CODE_CLASS;
        var m = CODE_METHOD;
        var s = CODE_READ_SLOT;
        var rows = new ArrayList<String>();
        rows.addAll(dsl.select(c.CLASS_NAME).from(c).where(c.SOURCE_NAME.eq(source))
            .fetch(r -> "class " + r.value1()));
        rows.addAll(dsl.select(m.CLASS_NAME, m.METHOD_NAME, m.DESCRIPTOR).from(m)
            .where(m.SOURCE_NAME.eq(source))
            .fetch(r -> "method " + r.value1() + "." + r.value2() + r.value3()));
        rows.addAll(dsl.select(s.CLASS_NAME, s.SLOT_NAME, s.ELEMENT_CLASS).from(s)
            .where(s.SOURCE_NAME.eq(source))
            .fetch(r -> "slot " + r.value1() + "." + r.value2() + " " + r.value3()));
        return rows;
    }
}
