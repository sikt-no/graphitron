package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.diagnostics.Diagnostics;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.StoreHandle;
import org.eclipse.lsp4j.Diagnostic;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What diagnostics cost the store, counted rather than reasoned about: one statement per graph, per
 * recalculation, whatever the documents contain and however many of them there are.
 *
 * <p>This is an enforcer, not a benchmark: no timing, no fixture scale, nothing that could fail for
 * being slow. It exists because the shape it pins is invisible from any behavioural assertion. Every
 * diagnostics test passed while the surface cost a statement per value an author wrote, since resolving
 * forty names in forty round trips reports exactly what resolving them in one does. The defect that
 * shape had was not a measured latency but a count that tracked the file: a ten-field type cost
 * thirty-one statements and a forty-field one would have cost a hundred and twenty-one, published on
 * every capture, for facts whose relations share no key and could always have been asked together.
 *
 * <h2>Three grains, and the statement belongs to one of them</h2>
 *
 * <p>The cases here are split because the surface has three units and they are easy to confuse. A
 * <em>file</em> is what an editor is told about, {@code publishDiagnostics} being per-URI. A
 * <em>graph</em> is what the facts are keyed on. A <em>recalculation</em> is the unit of work, being
 * what a capture triggers. The statement belongs to the last: {@link #awholeDrainCostsOneStatementRatherThanOnePerFile}
 * is the case that says so, and {@link #aDrainSpanningTwoGraphsCostsOneStatementPerGraph} is the floor
 * the middle grain imposes on it.
 *
 * <p>The per-document cases pin flat growth inside one file, and they are the reason this test is not
 * simply "assert 1": a surface can be one statement per grain and still fan out per site, so
 * {@link #theCountDoesNotTrackTheDocumentsSize} asserts that ten sites and forty sites cost the same.
 * That is the property a future reader breaks by resolving a value where they find it, which is the
 * natural move on adding a check and the one this test refuses.
 */
class DiagnosticsStatementCountTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * A document over the census graph naming a table-bound type, a type a producer's return backs, a
     * {@code @node} type and a reference between two bound tables: every census a document's values
     * are resolved against has something in it, so a count here is the cost of answering rather than
     * of finding nothing.
     */
    private static final String GRAPH_SDL = """
        type Query {
            films: [Film!]!
            filmNodes: [FilmNode!]!
            nestedRecentlyCreatedFilms: [NestedFilmsPayload!]!
                @service(service: {className: "no.sikt.graphitron.rewrite.test.services.NestedFilmsPayloadService", method: "nestedRecentlyCreatedFilms"})
        }

        type NestedFilmsPayload { films: [Film!]! }

        interface Node { id: ID! }

        type FilmNode implements Node @table(name: "film") @node { id: ID! }

        type Film @table(name: "film") {
            title: String
            filmId: ID @nodeId(typeName: "FilmNode")
            languageSplit: Language @splitQuery @reference(path: [{key: "film_language_id_fkey"}])
        }

        type Language @table(name: "language") { name: String }
        """;

    /** The drain-scan case's own store, which the case alone owns. */
    @TempDir
    static Path tmp;

    @Test
    void aTableNameCostsOneStatement() {
        assertThat(statementsFor("""
            type Film @table(name: "film") {
                title: String
            }
            """)).isEqualTo(1);
    }

    @Test
    void aColumnNameCostsOneStatement() {
        // The most expensive value an author could write, and the one that made the old count grow:
        // resolving it walked the site's own scope, then the parent's binding, then that table's
        // columns, each a round trip whose subject was decided by the one before it.
        assertThat(statementsFor("""
            type Film @table(name: "film") {
                title: String @field(name: "title")
            }
            """)).isEqualTo(1);
    }

    @Test
    void aColumnNameOnAClassBackedTypeCostsOneStatement() {
        // Deeper than the case above: no binding answers, so the scope is the type's backing class,
        // which is two populations and a grounding rule between them, and the class turns out to be a
        // record whose slots are what a name here resolves against.
        assertThat(statementsFor("""
            type NestedFilmsPayload {
                films: [Film!]! @field(name: "films")
            }
            """)).isEqualTo(1);
    }

    @Test
    void aDocumentSpanningEveryCensusCostsOneStatement() {
        var out = diagnose(GRAPH_SDL);
        assertThat(out).isEmpty();
        assertThat(statementsFor(GRAPH_SDL)).isEqualTo(1);
    }

    @Test
    void everyValueBeingWrongStillCostsOneStatement() {
        // The count is a property of the questions, not of the answers: a document where nothing
        // resolves must not pay for a second look at anything.
        var out = diagnose(WRONG_SDL);
        assertThat(out).hasSizeGreaterThanOrEqualTo(4);
        assertThat(statementsFor(WRONG_SDL)).isEqualTo(1);
    }

    private static final String WRONG_SDL = """
        type Film @table(name: "nosuchtable") {
            title: String @field(name: "nosuchcolumn")
            filmId: ID @nodeId(typeName: "NotANode")
            other: String @service(service: {className: "com.example.Absent", method: "nope"})
        }
        """;

    @Test
    void theCountDoesNotTrackTheDocumentsSize() {
        int ten = statementsFor(fields(10));
        int forty = statementsFor(fields(40));
        assertThat(ten).isEqualTo(1);
        assertThat(forty).isEqualTo(ten);
    }

    @Test
    void aDocumentWithNothingToResolveStillCostsTheOneStatement() {
        // A file carrying only @deprecated names no value a census could resolve, and still asks one
        // thing: what the last build said about it. That question is keyed on the file rather than on
        // anything written in it, so the floor is one statement rather than none, and a document with
        // build errors and no directives is not a document the editor stays silent about.
        assertThat(statementsFor("""
            type Film {
                title: String @deprecated(reason: "gone")
            }
            """)).isEqualTo(1);
    }

    @Test
    void aSessionWithNoStoreSaysNothingAboutAnyValue() {
        // What a consumer sees before their first build. Every value arm defers, and the two checks
        // that need no census still speak: a scalar reference with no dot in it cannot resolve
        // whatever the classpath holds. With no handle there is nothing to issue a statement on.
        var out = Diagnostics.compute(
            BundledVocabulary.get(FACTS), "file:///x.graphqls", file(WRONG_SDL), Optional.empty());
        assertThat(out).isEmpty();
    }

    @Test
    void awholeDrainCostsOneStatementRatherThanOnePerFile() {
        // The unit of work is the drain, not the file. A recalculation walks every queued document
        // first, so the whole set's questions are known before any of them is resolved, and twenty
        // files about one graph are twenty near-identical statements only if nobody unions them.
        var batch = new Diagnostics.Batch(BundledVocabulary.get(FACTS));
        for (int i = 0; i < 20; i++) {
            batch.add("file:///f" + i + ".graphqls", file(fields(5)));
        }
        var counted = new AtomicInteger();
        var byUri = FACTS.read(StoreFixture.CENSUS, graph -> {
            var handle = StoreFixture.counting(graph.handle(), counted);
            return batch.judgeAll(uri -> Optional.of(handle));
        });
        assertThat(byUri).hasSize(20);
        assertThat(counted.get()).isEqualTo(1);
    }

    @Test
    void aDrainSpanningTwoGraphsCostsOneStatementPerGraph() {
        // The questions are keyed on a graph, so the floor is one statement per graph the drain
        // touched rather than a flat one. A session's files need not all belong to one capture.
        var batch = new Diagnostics.Batch(BundledVocabulary.get(FACTS));
        batch.add("file:///a.graphqls", file(fields(5)));
        batch.add("file:///b.graphqls", file(fields(5)));
        var counted = new AtomicInteger();
        var byUri = FACTS.read(StoreFixture.CENSUS, graph -> {
            var handle = StoreFixture.counting(graph.handle(), counted);
            return batch.judgeAll(uri -> Optional.of(
                new StoreHandle(handle.dsl(), uri.endsWith("a.graphqls") ? handle.graphName() : "no-such-graph")));
        });
        assertThat(byUri).hasSize(2);
        assertThat(counted.get()).isEqualTo(2);
    }

    @Test
    void aDrainOfFilesTheStoreAnswersForNoneOfSaysNothing() {
        // No file has a handle, so there is nothing to issue a statement on; what is pinned is that
        // the drain still answers every file it was given, and answers it with silence.
        var batch = new Diagnostics.Batch(BundledVocabulary.get(FACTS));
        batch.add("file:///a.graphqls", file(fields(5)));
        var byUri = batch.judgeAll(uri -> Optional.<StoreHandle>empty());
        assertThat(byUri).hasSize(1);
        assertThat(byUri.get("file:///a.graphqls")).isEmpty();
    }

    /**
     * How many table-bound types {@link #theDrainsStatementStaysCollapsed} stands up, and the reason
     * it stands up its own graph rather than reading the census document. The separation between the
     * collapsed shape and the shape below it is a property of how many rows the statement drives, so
     * it is invisible on a small graph: at four types the two shapes
     * measure 658 scans and 1291, so a ceiling between them has a factor of two to live in and no
     * room for the fixture to grow. The ratio settles near 3.4x once the driving side is big enough
     * to show it, and forty types is where that leaves a ceiling both margins it needs. Growing a
     * shared document instead would make every reader of it pay for one case's driving side, and
     * this count depends on the rows the graph holds, which a document's growth would move.
     */
    private static final int DRAIN_FIXTURE_TYPES = 40;

    /**
     * Ceiling on the total {@code scanCount} H2 reports for the drain's one statement, over a graph
     * of {@link #DRAIN_FIXTURE_TYPES} table-bound types. Both shapes were measured on that fixture:
     * the collapsed shape this asserts totals 6924 scans, and the shape it guards against, with the
     * relations beneath the statement evaluated per naming and per driving row instead of read as
     * registered tables, totals 23983. The ceiling sits between them, a little over twice the
     * collapsed total and a little under two thirds of the regression's.
     *
     * <p>Neither number is a wall clock and neither is a benchmark. The scan total is what makes a
     * ceiling assertable at all in this tier, being the deterministic residue the shape leaves in a
     * query plan.
     *
     * <p>This ceiling was seen to fail before it was trusted: with the two stored tables it reads
     * replaced by their rules in the model's DDL and nothing else changed, this case fails on 23983.
     * That is the discipline {@code SurfaceScanCountTest} states for the same currency, and it is
     * what this ceiling did not have when it first landed. It was then 20000 over a four-type
     * graph, explained by a hundreds-of-thousands figure that belonged to a sakila-scale
     * catalog this tier does not stand up. On the fixture the case actually ran, the regression
     * totalled 1291 against a collapsed 658, so the ceiling sat fifteen times above the very shape
     * it named and the guard passed on a tree with the fix entirely removed.
     */
    private static final long DRAIN_SCAN_CEILING = 15_000;

    @Test
    void theDrainsStatementStaysCollapsed() {
        // A statement count cannot see what one statement expands to: the drain was one statement
        // while a single read of it re-evaluated an unprunable view per driving row and overran the
        // session budget. The scan total is the deterministic, clock-free residue of that shape, so
        // it is what this tier can pin. Asserted against the plan of the same statement the drain
        // issues, captured rather than restated, so the pin cannot drift from the production read.
        String sdl = boundTypes(DRAIN_FIXTURE_TYPES);
        try (var driving = StoreFixture.held().ofCatalog(
                tmp.resolve("drain-scan"), sdl, StoreFixture.testClasses())) {
            var capturedSql = new AtomicReference<String>();
            var configuration = driving.handle().dsl().configuration()
                .derive(new DefaultExecuteListenerProvider(new ExecuteListener() {
                    @Override
                    public void executeStart(ExecuteContext ctx) {
                        if (ctx.query() != null) {
                            capturedSql.set(DSL.using(ctx.configuration()).renderInlined(ctx.query()));
                        }
                    }
                }));
            diagnose(new StoreHandle(DSL.using(configuration), StoreFixture.GRAPH), sdl);
            assertThat(capturedSql.get()).isNotNull();

            String plan = driving.handle().dsl()
                .resultQuery("EXPLAIN ANALYZE " + capturedSql.get())
                .fetchOne(0, String.class);
            long total = Pattern.compile("scanCount: (\\d+)").matcher(plan).results()
                .mapToLong(m -> Long.parseLong(m.group(1)))
                .sum();
            assertThat(total)
                .as("total scanCount of the drain's statement plan over %d bound types",
                    DRAIN_FIXTURE_TYPES)
                .isLessThanOrEqualTo(DRAIN_SCAN_CEILING);
        }
    }

    // ===== Helpers =====

    /**
     * A graph of {@code count} table-bound types, each carrying two column-bound fields and a
     * reference across a real foreign key. The driving side the collapse pin needs: every type is a
     * row the statement's relations expand over, and the bindings are what puts them there.
     *
     * <p>All of them bind the same table, which understates the divergence rather than exaggerating
     * it. Varied bindings would separate the two shapes further at the same type count, so a ceiling
     * set from this shape is conservative.
     */
    private static String boundTypes(int count) {
        var sb = new StringBuilder("type Query {\n");
        for (int i = 0; i < count; i++) {
            sb.append("    t").append(i).append(": T").append(i).append("\n");
        }
        sb.append("}\n\n");
        for (int i = 0; i < count; i++) {
            sb.append("type T").append(i).append(" @table(name: \"film\") {\n")
                .append("    a: String @field(name: \"title\")\n")
                .append("    b: String @field(name: \"description\")\n")
                .append("    language: Language @reference(path: [{key: \"film_language_id_fkey\"}])\n")
                .append("}\n\n");
        }
        return sb.append("type Language @table(name: \"language\") { name: String }\n").toString();
    }

    /** A type with {@code count} column-bound fields, which is the shape the old count grew with. */
    private static String fields(int count) {
        var sb = new StringBuilder("type Film @table(name: \"film\") {\n");
        for (int i = 0; i < count; i++) {
            sb.append("    f").append(i).append(": String @field(name: \"title\")\n");
        }
        return sb.append("}\n").toString();
    }

    private static int statementsFor(String source) {
        var counted = new AtomicInteger();
        List<Diagnostic> diagnostics = FACTS.read(StoreFixture.CENSUS,
            graph -> diagnose(StoreFixture.counting(graph.handle(), counted), source));
        assertThat(diagnostics).isNotNull();
        return counted.get();
    }

    private static List<Diagnostic> diagnose(String source) {
        return FACTS.read(StoreFixture.CENSUS, graph -> diagnose(graph.handle(), source));
    }

    private static List<Diagnostic> diagnose(StoreHandle handle, String source) {
        return Diagnostics.compute(
            BundledVocabulary.get(FACTS), "file:///x.graphqls", file(source), Optional.of(handle));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}
