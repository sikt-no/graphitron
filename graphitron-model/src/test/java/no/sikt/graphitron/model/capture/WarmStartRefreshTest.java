package no.sikt.graphitron.model.capture;

import no.sikt.graphitron.model.test.CatalogInput;

import no.sikt.graphitron.model.run.GraphitronStore;
import no.sikt.graphitron.model.run.ModelCapture;
import no.sikt.graphitron.model.Public;
import no.sikt.graphitron.model.boot.GraphitronModelStore;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.RelationWrites;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.grammar.NodeDeclaration;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.schema.SdlVerdicts;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.TableOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static no.sikt.graphitron.model.test.TestRunContext.JOOQ_PACKAGE;
import no.sikt.graphitron.model.test.TestRunContext;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SUPERGRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTPUT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_LINT_EXCLUDED_TYPE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_LINT_DISABLED_RULE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_SUPPLIED;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_HANDLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_BEGIN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_MESSAGE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_ROLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MODULE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MODULE_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE_INPUT;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_DEFINITION;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.FEDERATION_VERSION_IMPORT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_HANDED_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_HANDED_RECORD;
import static no.sikt.graphitron.model.Tables.CODE_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_CLASS_EXIT;
import static no.sikt.graphitron.model.Tables.CODE_ENUM_CONSTANT;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;

/**
 * What a warm store keeps and what it rewrites, under ownership scoping: a run deletes exactly
 * what it owns (its graph's partition, and the stale partitions of sources in its own input set)
 * and touches nothing else.
 *
 * <p>The claim the whole mechanism rests on is agreement, not speed: a run that starts from the
 * previous run's rows must end holding exactly what a run that started from nothing would hold,
 * for everything that run owns. The census anchor states that relation by relation, so a
 * partition that survived when it should not have, or a clear that took something a walk does not
 * put back, fails here rather than in whatever consumer eventually reads the store.
 *
 * <p>Speed is then the reason to bother, and it is stated as the one thing that is allowed to
 * differ: the classes behind an unchanged jar are not written a second time. And the shared store
 * adds the retention half: a source no run named survives untouched, because a jar absent from
 * this module's classpath may be another graph's live dependency.
 */
@org.junit.jupiter.api.Order(1)
class WarmStartRefreshTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A constant no reading would state, which is what makes a surviving row visible. */
    private static final String TAMPERED = "TAMPERED";

    private static final String SDL = """
        type Query { films: [Film!]! }
        type Film { title: String, year: Int }
        """;

    /**
     * A schema that fills the stage tables, which {@link #SDL} does not: the derived relations are
     * classifications of bound coordinates, so a schema with no table binding leaves every one of
     * them empty and a case about a stale target would have nothing to make stale.
     *
     * <p>It carries a {@code @reference} path between two bound types as well, and that half is
     * load-bearing rather than scenery. The stages resolving written references key at a path element, so a schema
     * that authors no path leaves the spelling resolution and the join path's steps empty, and a
     * case asserting that a second capture changes no row count would pass on them without ever
     * writing one. With the path here it fails on a stage that appends instead of reconciling,
     * which is the one failure mode the answer oracle cannot see. The same path is written a second
     * and third time, on an argument and on an input field the same field consumes, whose join
     * paths are walked at their own occurrences.
     */
    private static final String TABLE_BOUND_SDL = """
        type Query {
          films(
            languageName: String
              @reference(path: [{key: "film_language_id_fkey"}]) @field(name: "name")
            filter: FilmFilter
          ): [Film!]!
        }
        input FilmFilter {
          languageName: String
            @reference(path: [{key: "film_language_id_fkey"}]) @field(name: "name")
        }
        type Film @table(name: "film") {
          title: String
          releaseYear: Int
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
        }
        type Language @table(name: "language") { name: String }
        type DbErr @error(handlers: [{handler: DATABASE}]) { path: [String!]! message: String! }
        union WriteError = DbErr
        type DeleteFilmPayload { deletedId: ID, errors: [WriteError] }
        type Mutation {
          deleteFilm(filmId: Int): DeleteFilmPayload @mutation(typeName: DELETE, table: "film")
        }
        """;

    /**
     * A stage reconciles; it does not append. A capture writes a relation's graph partition by
     * clearing it and re-deriving it, and the store persists across rounds, so a second capture of
     * one graph is the ordinary case rather than an edge one: a stage that inserted without
     * clearing would fail loudly on a keyed relation and silently double a keyless one, and every
     * reader above it would fan out on the doubling.
     *
     * <p>Stated as a row-count census rather than as a comparison of answers, because the answer
     * oracle cannot see this. {@code EXCEPT} is set semantics, so both directions come back empty
     * with one side holding every row twice, and on a fresh store the stage runs once and has
     * nothing to duplicate. The census is what tells a stage that reconciles from one that appends.
     *
     * <p>{@link #TABLE_BOUND_SDL} rather than {@link #SDL}, and its {@code @reference} path is why:
     * the relations resolving written references are keyed at a path element, so on a schema authoring none
     * this case would count zero against zero on exactly the relations it exists to hold. Its
     * mutation carrier is there for the same reason one rung up: the column-scope family's stages
     * are keyed at a mutation payload's data channel, so a schema declaring no payload leaves them
     * empty too.
     *
     * <p>The store is borrowed from the pool, holding other graphs, so the census counts the
     * graph-partitioned relations' rows of the lent graph. The catalog's and the classpath's
     * source-keyed rows are every graph's on this store, so they are not counted.
     */
    @Test
    @DisplayName("a second capture ends with the first capture's row counts")
    void aRepeatedCaptureEndsWithTheColdCounts() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        FACTS.lend(jooq, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graphName = lent.graphName();

            captureBound(lent, jooq);
            Map<String, Integer> cold = census(dsl, graphName);
            assertThat(cold)
                .as("the reference relations take rows on this schema, without which this case counts"
                    + " zero against zero on the relations it is here for")
                .containsEntry("GRAPHITRON_SPELLED_TABLE", 2)
                .hasEntrySatisfying("GRAPHITRON_JOIN_PATH_STEP_KEY",
                    rows -> assertThat(rows).isPositive());

            captureBound(lent, jooq);
            assertThat(census(dsl, graphName))
                .as("relations whose row count moved on a second capture of the same graph; a stage"
                    + " that appends instead of reconciling shows up here as a doubled count")
                .isEqualTo(cold);
            return null;
        });
    }

    /**
     * A reading every gatherer vouches unchanged derives the rows the statistics were last taken
     * over, so it runs no ANALYZE; one whose configuration moved analyses again, an output package
     * being configuration a derivation reads. The catalog's entry is on the classpath, as a build's
     * is, since a catalog no entry holds is never vouched. Counted from the statements the capture
     * sends, one {@code ANALYZE TABLE} per table it changed, so the cold capture's show the count can
     * see them at all. The store runs them in a session of its own, through the analyser its writer's
     * configuration carries ({@link GraphitronModelStore#ANALYZER}), so they are counted there: the
     * capture's context here carries a counting analyser that hands each statement on to the store's.
     *
     * <p>The store is borrowed from the pool and the readings are of the lent graph. An
     * {@code ANALYZE} is the store's whatever graph it restates, but only a capture issues one and
     * the lend holds the store's lock, so every one counted here is this graph's capture's. The
     * capture's context is derived from the store's own, whose listener is what tells a capture which
     * tables it changed; a whole-store {@code ANALYZE}, which a context without that listener would
     * run on the capture's own connection, is counted by the listener appended to it.
     */
    @Test
    @DisplayName("a reading that changed nothing skips ANALYZE, and a changed output package runs it again")
    void anUnchangedReadingSkipsAnalyze() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        var analyzed = new java.util.concurrent.atomic.AtomicInteger();
        var unsampled = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var current = new String[1];
        // The catalog's entry on the classpath, as a build's compile classpath carries it: a catalog
        // no entry holds cannot be stamped, and reads as changed on every capture.
        var classpath = List.of(no.sikt.graphitron.model.test.ClasspathCorpus.catalog());
        java.util.function.Consumer<String> count = statement -> {
            String sql = String.valueOf(statement).strip().toUpperCase();
            if (sql.startsWith("ANALYZE")) {
                analyzed.incrementAndGet();
                if (sql.startsWith("ANALYZE TABLE") && !sql.contains("SAMPLE_SIZE")) {
                    unsampled.add(sql);
                }
            }
        };
        var counting = new org.jooq.impl.DefaultExecuteListenerProvider(new org.jooq.ExecuteListener() {
            @Override
            public void executeStart(org.jooq.ExecuteContext ctx) {
                count.accept(ctx.sql());
            }
        });
        FACTS.lend(jooq, classpath, lent -> {
            CapturedStore.writeSource(lent.directory(), SDL);
            var corpus = CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq);
            var graph = new GraphIdentity(lent.graphName(), lent.directory());
            var configuration = lent.dsl().configuration().deriveAppending(counting);
            assertThat(configuration.data(GraphitronModelStore.ANALYZER))
                .as("the store's writer carries the analyser a capture analyses through")
                .isInstanceOf(java.util.function.Consumer.class);
            @SuppressWarnings("unchecked")
            var analyser = (java.util.function.Consumer<String>) configuration.data(GraphitronModelStore.ANALYZER);
            configuration.data(GraphitronModelStore.ANALYZER, (java.util.function.Consumer<String>) statement -> {
                count.accept(statement);
                analyser.accept(statement);
            });
            var dsl = configuration.dsl();
            java.util.function.IntSupplier capture = () -> {
                analyzed.set(0);
                ModelCapture.capture(dsl, graph, withOutput(corpus, current[0]), classpath,
                    CapturedStore.loaderOf(jooq), now());
                return analyzed.get();
            };
            current[0] = "com.example.first";
            assertThat(capture.getAsInt()).as("the cold capture analyses what it wrote").isPositive();
            assertThat(capture.getAsInt()).as("the same reading again analyses nothing").isZero();
            current[0] = "com.example.second";
            assertThat(capture.getAsInt()).as("a changed output package analyses again").isPositive();
            assertThat(capture.getAsInt()).as("and its stamp is the one compared next time").isZero();
            assertThat(unsampled).as("a table analysed over every row it holds rather than a sample").isEmpty();
            return null;
        });
    }

    /**
     * A recapture finding every entry of the graph's ordered classpath with its classes as they were
     * when the classpath's classes were derived leaves those classes and every entry's exits as they
     * are, deriving nothing: an entry read again since, its stamp verified or its bytes reopened,
     * whichever graph's capture read it, is among them. An entry whose classes changed derives them
     * again, and so do the entries reordered, another order being another classpath, which decides
     * which entry's copy of a name the graph sees; the classpath no graph reads any longer goes. A
     * derivation that finds every class as it stood
     * writes no row of the relation: whether one ran is read off its stage table, what it wrote off
     * the relation.
     *
     * <p>A mixed key, the test reading one graph under two orders of its classpath. A verified
     * reading of an entry is stood in for by moving the entry's {@code read_at}, which is all such a
     * reading leaves; a library jar built here is the entry whose classes change.
     */
    @Test
    @DisplayName("an unchanged recapture derives no graph class or exit, an entry read since among it; a changed entry, or a reordered classpath, derives them and writes only what moved")
    void anUnchangedRecaptureLeavesTheGraphsClasses() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        var catalog = no.sikt.graphitron.model.test.ClasspathCorpus.catalog();
        var service = no.sikt.graphitron.model.test.ClasspathCorpus.service();
        FACTS.lendMixed("graph-class-order", jooq, lent -> {
            CapturedStore.writeSource(lent.directory(), SDL);
            var corpus = CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq);
            var graph = new GraphIdentity(lent.graphName(), lent.directory());
            var library = new ClasspathEntry(library(lent.directory(), "com.example.Kept"),
                ClasspathEntry.Origin.DECLARED, null);
            var g = CODE_CLASSPATH_CLASS;
            var named = CODE_GRAPH_CLASSPATH;
            var classpathOf = org.jooq.impl.DSL.field(org.jooq.impl.DSL.select(named.CLASSPATH_ID).from(named)
                .where(named.GRAPH_NAME.eq(lent.graphName())));
            var relation = new RelationWrites(List.of(g, CODE_CLASS_EXIT));
            var stage = new RelationWrites("STAGE_CODE_CLASSPATH_CLASS");
            var dsl = stage.counting(relation.counting(lent.dsl()));
            java.util.function.Function<List<ClasspathEntry>, List<Map<String, Long>>> read = classpath -> {
                relation.take();
                stage.take();
                readGraph(dsl, graph, corpus, classpath, jooq, now());
                return List.of(stage.take(), relation.take());
            };
            var cold = read.apply(List.of(catalog, service, library));
            // A first reading inserts what a later one merges, so the cold capture's verb is INSERT:
            // the classpath's row is the reading's own, and so is every class keyed by it.
            assertThat(cold.get(1)).as("the cold capture inserts the graph's classes and the entries' exits")
                .containsKeys("INSERT CODE_CLASSPATH_CLASS", "INSERT CODE_CLASS_EXIT")
                .doesNotContainKey("MERGE CODE_CLASSPATH_CLASS");
            int classes = lent.dsl().fetchCount(g, g.CLASSPATH_ID.eq(classpathOf));
            assertThat(read.apply(List.of(catalog, service, library)))
                .as("the same entries in the same order derive nothing").containsOnly(Map.of());
            lent.dsl().update(STORE_SOURCE).set(STORE_SOURCE.READ_AT, now())
                .where(STORE_SOURCE.SOURCE_NAME.eq(service.path().toString()))
                .execute();
            assertThat(read.apply(List.of(catalog, service, library)))
                .as("an entry read since with its classes as they were derives nothing, no class and no exit")
                .containsOnly(Map.of());
            library(lent.directory(), "com.example.Kept", "com.example.Added");
            var changed = read.apply(List.of(catalog, service, library));
            assertThat(changed.get(0)).as("an entry whose classes changed derives them again")
                .containsKey("INSERT STAGE_CODE_CLASSPATH_CLASS");
            assertThat(changed.get(1)).as("and writes the class it gained and no other")
                .containsEntry("MERGE CODE_CLASSPATH_CLASS", 1L)
                .doesNotContainKey("DELETE CODE_CLASSPATH_CLASS");
            assertThat(read.apply(List.of(catalog, service, library)))
                .as("and the next recapture derives nothing again").containsOnly(Map.of());
            String ordered = lent.dsl().fetchValue(classpathOf);
            assertThat(read.apply(List.of(service, catalog, library)).get(0))
                .as("the same entries in another order derive them again")
                .containsKey("INSERT STAGE_CODE_CLASSPATH_CLASS");
            assertThat(lent.dsl().fetchValue(classpathOf))
                .as("under another classpath, another order being another list").isNotEqualTo(ordered);
            assertThat(lent.dsl().fetchCount(g, g.CLASSPATH_ID.eq(classpathOf)))
                .as("and every class is kept, the one added beside them").isEqualTo(classes + 1);
            assertThat(lent.dsl().fetchCount(CODE_CLASSPATH, CODE_CLASSPATH.CLASSPATH_ID.eq(ordered)))
                .as("and the classpath no graph reads any longer goes, its classes with it").isZero();
            return null;
        });
    }

    /** {@link #jarWith}, failing unchecked. */
    private static Path library(Path directory, String... classNames) {
        try {
            return jarWith(directory, classNames);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** A field handing back a jOOQ record from a service, which fills both handed relations. */
    private static final String HANDED_SDL = """
        type Query {
          films(ids: [Int!]!): [Film!]! @service(service: {
            className: "no.sikt.graphitron.rewrite.test.services.FilmCarrierService", method: "filmsByIds"})
        }
        type Film @table(name: "film") { title: String }
        """;

    /** {@link #HANDED_SDL} with a second field handing back the same record. */
    private static final String HANDED_TWICE_SDL = HANDED_SDL.replace("}\ntype Film", """
          film(id: Int!): Film @service(service: {
            className: "no.sikt.graphitron.rewrite.test.services.FilmCarrierService", method: "filmById"})
        }
        type Film""");

    /**
     * The relations staged from the configuration, the federation library, the schema files' recipe
     * entries and the classes the fields hand back: every one of them written only where a reading
     * states a row that is not what the store holds.
     */
    private static final List<Table<?>> STAGED = List.of(
        STORE_GRAPH_SUPERGRAPH, STORE_GRAPH_OUTPUT,
        STORE_GRAPH_TENANT_COLUMN, STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE, STORE_GRAPH_LINT_EXCLUDED_TYPE,
        STORE_GRAPH_LINT_DISABLED_RULE, STORE_GRAPH_SESSION_SUPPLIED, STORE_GRAPH_SESSION_HANDLE,
        STORE_GRAPH_OUTBOX, STORE_GRAPH_OUTBOX_BEGIN, STORE_GRAPH_OUTBOX_ROLE, STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY, STORE_GRAPH_DEPENDENCY,
        STORE_GRAPH_MODULE, STORE_GRAPH_MODULE_ENTRY, STORE_GRAPH_SOURCE_INPUT, FEDERATION_VERSION,
        FEDERATION_VERSION_DEFINITION, FEDERATION_VERSION_DIRECTIVE_ARGUMENT, FEDERATION_VERSION_IMPORT,
        GRAPHITRON_FIELD_HANDED_CLASS, GRAPHITRON_FIELD_HANDED_RECORD);

    /**
     * An unchanged recapture writes no row of the relations staged from the configuration, the
     * federation library, the recipe's file entries and the classes fields hand back. A changed tag
     * writes its file's entry and nothing else of them, a field added
     * writes its handed class and record and nothing else of them, and a field removed takes both.
     */
    @Test
    @DisplayName("an unchanged recapture writes no staged configuration, library or handed row; a change writes only its own")
    void anUnchangedRecaptureWritesNoStagedRow() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        var classpath = List.of(no.sikt.graphitron.model.test.ClasspathCorpus.catalog(),
            no.sikt.graphitron.model.test.ClasspathCorpus.service());
        FACTS.lendMixed("staged-recapture", jooq, lent -> {
            var file = CapturedStore.writeSource(lent.directory(), HANDED_SDL);
            var plain = CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq);
            var tagged = CapturedStore.withCatalog(SubjectConfig.of(new SchemaRecipe(
                lent.directory().resolve("pom.xml"),
                List.of(new SchemaRecipe.Binding(new SchemaRecipe.Entry.Literal(SchemaSource.file(file)),
                    java.util.Optional.of("stable"), java.util.Optional.empty())),
                List.of("graphqls"))), jooq);
            var graph = new GraphIdentity(lent.graphName(), lent.directory());
            var writes = new RelationWrites(STAGED);
            var dsl = writes.counting(lent.dsl());
            var h = GRAPHITRON_FIELD_HANDED_CLASS;
            var r = GRAPHITRON_FIELD_HANDED_RECORD;

            readGraph(dsl, graph, plain, classpath, jooq, now());
            // A first reading inserts what a later one merges, so the cold capture is read by relation.
            assertThat(writes.take().keySet().stream().map(statement -> statement.substring(statement.indexOf(' ') + 1)))
                .as("the cold capture writes rows into the relations each change below writes, which is "
                    + "what lets an empty count mean something")
                .contains("STORE_GRAPH_SOURCE_INPUT",
                    "STORE_GRAPH_DEPENDENCY", "GRAPHITRON_FIELD_HANDED_CLASS",
                    "GRAPHITRON_FIELD_HANDED_RECORD");
            int classes = lent.dsl().fetchCount(h, h.GRAPH_NAME.eq(lent.graphName()));
            int records = lent.dsl().fetchCount(r, r.GRAPH_NAME.eq(lent.graphName()));
            assertThat(classes).as("the field hands back a class").isOne();
            assertThat(records).as("which is the film table's record").isOne();

            readGraph(dsl, graph, plain, classpath, jooq, now());
            assertThat(writes.take()).as("an unchanged recapture writes none of them").isEmpty();

            readGraph(dsl, graph, tagged, classpath, jooq, now());
            assertThat(writes.take())
                .as("a tag on the file's entry writes the file's row, and nothing else")
                .isEqualTo(Map.of("MERGE STORE_GRAPH_SOURCE_INPUT", 1L));

            CapturedStore.writeSource(lent.directory(), HANDED_TWICE_SDL);
            readGraph(dsl, graph, tagged, classpath, jooq, now());
            assertThat(writes.take())
                .as("a field added writes its handed class and record, and nothing else")
                .isEqualTo(Map.of("MERGE GRAPHITRON_FIELD_HANDED_CLASS", 1L,
                    "MERGE GRAPHITRON_FIELD_HANDED_RECORD", 1L));

            CapturedStore.writeSource(lent.directory(), HANDED_SDL);
            readGraph(dsl, graph, tagged, classpath, jooq, now());
            assertThat(writes.take().keySet()).as("a field removed writes no row of them")
                .noneMatch(statement -> statement.startsWith("MERGE"));
            assertThat(lent.dsl().fetchCount(h, h.GRAPH_NAME.eq(lent.graphName())))
                .as("and its handed class goes").isEqualTo(classes);
            assertThat(lent.dsl().fetchCount(r, r.GRAPH_NAME.eq(lent.graphName())))
                .as("with its record").isEqualTo(records);
            return null;
        });
    }

    private static final String OUTBOX_SDL = """
        type Query { films: [Film] }
        type Film @table(name: "film") { title: String }
        type Mutation {
          writeOwn(marker: String!): String @service(service: {
            className: "no.sikt.graphitron.rewrite.test.services.MutationScopeService", method: "writeOne"},
            transactionControl: SERVICE)
            @outbox(argMapping: "marker: marker")
        }
        """;

    /**
     * A recapture with {@code <begin>} taken out of the {@code <outbox>} block sweeps the begin row,
     * its payload entries and every context the begin row carried, and keeps the field's message.
     */
    @Test
    void aRecaptureWithoutBegin_sweepsTheBeginRowAndTheContexts() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        var classpath = List.of(no.sikt.graphitron.model.test.ClasspathCorpus.catalog(),
            no.sikt.graphitron.model.test.ClasspathCorpus.service());
        FACTS.lendMixed("begin-recapture", jooq, lent -> {
            CapturedStore.writeSource(lent.directory(), OUTBOX_SDL);
            var plain = CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq);
            var common = "execution: $scope.executionId, response: $scope.responseKey";
            var withBegin = withOutbox(plain, no.sikt.graphitron.model.config.OutboxConfig.from(
                "outbox", null, Map.of(), Map.of(), common, true, null, "where: $scope.coordinate"));
            var withoutBegin = withOutbox(plain, no.sikt.graphitron.model.config.OutboxConfig.from(
                "outbox", null, Map.of(), Map.of(), common));
            var graph = new GraphIdentity(lent.graphName(), lent.directory());
            var store = lent.dsl();
            var name = lent.graphName();

            readGraph(store, graph, withBegin, classpath, jooq, now());
            assertThat(store.fetchCount(STORE_GRAPH_OUTBOX_BEGIN, STORE_GRAPH_OUTBOX_BEGIN.GRAPH_NAME.eq(name))).isOne();
            assertThat(store.fetchCount(STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY, STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.GRAPH_NAME.eq(name)
                .and(STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.PAYLOAD.eq("BEGIN")))).isOne();
            assertThat(store.fetchCount(GRAPHITRON_OUTBOX_CONTEXT, GRAPHITRON_OUTBOX_CONTEXT.GRAPH_NAME.eq(name)))
                .as("the field's context").isOne();
            assertThat(store.fetchCount(GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION,
                GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION.GRAPH_NAME.eq(name))).as("and its continuation").isOne();

            readGraph(store, graph, withoutBegin, classpath, jooq, now());
            assertThat(store.fetchCount(STORE_GRAPH_OUTBOX_BEGIN, STORE_GRAPH_OUTBOX_BEGIN.GRAPH_NAME.eq(name)))
                .as("the begin row goes").isZero();
            assertThat(store.fetchCount(STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY, STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.GRAPH_NAME.eq(name)
                .and(STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.PAYLOAD.eq("BEGIN")))).as("with its payload's entries").isZero();
            assertThat(store.fetchCount(GRAPHITRON_OUTBOX_CONTEXT, GRAPHITRON_OUTBOX_CONTEXT.GRAPH_NAME.eq(name)))
                .as("and the context").isZero();
            assertThat(store.fetchCount(GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION,
                GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION.GRAPH_NAME.eq(name))).as("and its continuation").isZero();
            assertThat(store.fetchCount(GRAPHITRON_OUTBOX_MESSAGE, GRAPHITRON_OUTBOX_MESSAGE.GRAPH_NAME.eq(name)))
                .as("the field's success message stays").isOne();
            return null;
        });
    }

    private static SubjectConfig withOutbox(SubjectConfig config,
                                            no.sikt.graphitron.model.config.OutboxConfig outbox) {
        return new SubjectConfig(config.recipe(), config.jooqPackage(), config.supergraph(), config.output(),
            config.tenantColumn(), config.lint(), config.sessionState(), config.maxAllowedPageSize(), outbox);
    }

    /** One reading of {@code graph} over {@code classpath} at {@code readAt}, through {@code dsl}. */
    private static void readGraph(DSLContext dsl, GraphIdentity graph, SubjectConfig corpus,
                                  List<ClasspathEntry> classpath, CatalogInput jooq, LocalDateTime readAt) {
        ModelCapture.capture(dsl, graph, corpus, classpath, CapturedStore.loaderOf(jooq), readAt);
    }

    private static SubjectConfig withOutput(SubjectConfig config, String outputPackage) {
        return new SubjectConfig(config.recipe(), config.jooqPackage(), config.supergraph(),
            java.util.Optional.of(new no.sikt.graphitron.model.run.OutputCoordinates(outputPackage,
                JOOQ_PACKAGE, Path.of("target", "generated"), Path.of("target", "generated-resources"))),
            config.tenantColumn(), config.lint(), config.sessionState(), config.maxAllowedPageSize(),
            config.outbox());
    }

    /**
     * The retention decision and the stamp it is next compared against come from one reading.
     *
     * <p>The pair is the subject, not either half. A pass that re-walked an entry but kept the old
     * stamp would re-walk it forever; one that retained a partition but took the new stamp would
     * record bytes nobody read and never re-walk it again. Neither is visible in one pass, so this
     * takes three: unchanged, rewritten, unchanged again, and asserts the stamp moves exactly when
     * the rows do.
     *
     * <p>There used to be a seam to test this through, a census read before the pass whose stamps
     * were handed to it, and the failure it guarded was the pass preferring a fresh read of a jar
     * that had moved since. The classpath gatherer owns the reading now and there is no second
     * answer to prefer, so what is left to pin is that the one reading feeds both halves.
     */
    @Test
    @DisplayName("the retention decision and the recorded stamp come from one reading")
    void retentionUsesTheRoundsStamps(@TempDir Path tmp) throws IOException {
        Path jar = jarWith(tmp, "com.example.lib.LibraryClass", "com.example.lib.Dropped");
        Path directory = tmp.resolve("graphitron-model");
        capture(directory, tmp, jar);
        String first = stampOf(directory, jar);
        assertThat(first).as("a jar the scan read is a jar it stamped").isNotNull();

        // A constant no class of the jar declares, so it survives a retained partition and does not
        // survive a re-walked one, which prunes what the entry no longer states.
        try (var tampered = GraphitronModelStore.openAt(directory)) {
            tampered.dsl().insertInto(CODE_ENUM_CONSTANT, CODE_ENUM_CONSTANT.SOURCE_NAME,
                    CODE_ENUM_CONSTANT.CLASS_NAME, CODE_ENUM_CONSTANT.CONSTANT_NAME)
                .values(jar.toString(), "com.example.lib.LibraryClass", TAMPERED)
                .execute();
        }
        capture(directory, tmp, jar);
        assertThat(tampered(directory))
            .as("the bytes had not moved, so the partition was left alone")
            .isTrue();
        assertThat(stampOf(directory, jar))
            .as("and the stamp is the one the rows still standing were read under")
            .isEqualTo(first);

        Files.delete(jar);
        jarWith(tmp, "com.example.lib.LibraryClass", "com.example.lib.Added");
        capture(directory, tmp, jar);
        assertThat(tampered(directory))
            .as("the bytes moved, so the partition was re-walked and the tampering is gone")
            .isFalse();
        try (var store = GraphitronModelStore.openAt(directory)) {
            assertThat(store.dsl().select(CODE_CLASS.CLASS_NAME).from(CODE_CLASS)
                    .where(CODE_CLASS.CLASS_NAME.startsWith("com.example.lib.")).fetch(0, String.class))
                .as("the re-walk wrote the new jar's classes and dropped the one it no longer holds")
                .containsExactlyInAnyOrder("com.example.lib.LibraryClass", "com.example.lib.Added");
        }
        String second = stampOf(directory, jar);
        assertThat(second)
            .as("the stamp moved with the rows rather than lagging a reading behind them")
            .isNotEqualTo(first);

        capture(directory, tmp, jar);
        assertThat(stampOf(directory, jar))
            .as("and a pass over the bytes that stamp describes retains rather than re-walking")
            .isEqualTo(second);
    }

    /** Whether the tampered row stands, which a retained partition keeps and a re-walk prunes. */
    private static boolean tampered(Path directory) {
        try (var store = GraphitronModelStore.openAt(directory)) {
            return store.dsl().fetchExists(CODE_ENUM_CONSTANT, CODE_ENUM_CONSTANT.CONSTANT_NAME.eq(TAMPERED));
        }
    }

    @Test
    @DisplayName("a source that left the classpath keeps its rows for the run that still owns them")
    void anUncrawledSourceSurvivesARefresh(@TempDir Path tmp) throws IOException {
        Path jar = jarWith(tmp, "com.example.lib.LibraryClass");
        Path directory = tmp.resolve("graphitron-model");
        capture(directory, tmp, jar);

        capture(directory, tmp);

        try (var store = GraphitronModelStore.openAt(directory)) {
            assertThat(store.dsl().select(CODE_CLASS.CLASS_NAME).from(CODE_CLASS)
                    .where(CODE_CLASS.SOURCE_NAME.ne("jrt:/")).fetch(0, String.class))
                .as("a source this run did not name is never examined and never deleted; "
                    + "it may be another graph's live dependency, and it stays until eviction; the "
                    + "platform's throwables, read under a source of their own, are no classpath entry's")
                .containsExactly("com.example.lib.LibraryClass");
            assertThat(store.dsl().fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_KIND.eq("JAR")))
                .as("the jar's own source row survives with its partition").isEqualTo(1);
        }
    }

    @Test
    @DisplayName("a schema file's recorded stamp is its bytes' hash, and follows an edit on recapture")
    void aSchemaFileStampMatchesUntilTheFileChanges(@TempDir Path tmp) throws IOException {
        Path directory = tmp.resolve("graphitron-model");
        capture(directory, tmp);
        Path schemaFile = tmp.resolve("fixture.graphqls");

        String recorded = stampOf(directory, schemaFile);
        assertThat(recorded).as("capture stamps a schema file that resolves to a regular file")
            .isNotNull()
            .isEqualTo(hash(schemaFile));

        Files.writeString(schemaFile, SDL + "\ntype Extra { id: ID }\n");
        // Not capture(), which would write the fixture back over the edit.
        GraphitronStore.captured(directory, graph(tmp), CapturedStore.corpusOf(tmp), List.of(),
            null).close();
        assertThat(stampOf(directory, schemaFile))
            .as("the recapture stamps the edited bytes, which a re-hash of the file arrives at")
            .isNotEqualTo(recorded)
            .isEqualTo(hash(schemaFile));
    }

    private static final String GRAPH_NAME = "WarmStartRefreshTest";

    /**
     * A schema that will not parse is refused before any gatherer writes: the reading writes its
     * parse problems and nothing else, so the graph's last reading stands whole, no capture is begun
     * for a reader to find unfinished, and the next reading that parses completes and sweeps the
     * problems.
     */
    @Test
    @DisplayName("a schema that no longer parses leaves the store at its last reading, with only the problem written")
    void anUnparsedSchemaWritesOnlyItsProblems() {
        var jooq = new CatalogInput(JOOQ_PACKAGE, TestRunContext.of().codegenLoader());
        var classpath = List.of(no.sikt.graphitron.model.test.ClasspathCorpus.catalog());
        FACTS.lend(jooq, classpath, lent -> {
            var corpus = CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq);
            var graph = new GraphIdentity(lent.graphName(), lent.directory());
            var dsl = lent.dsl();
            Runnable capture = () -> ModelCapture.capture(dsl, graph, corpus, classpath,
                CapturedStore.loaderOf(jooq), now());
            var g = no.sikt.graphitron.model.Tables.STORE_GRAPH;
            var p = no.sikt.graphitron.model.Tables.STORE_GRAPH_PROGRESS;
            var problems = no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
            java.util.function.Supplier<List<Object>> state = () -> List.of(
                dsl.select(g.LAST_CAPTURED).from(g).where(g.GRAPH_NAME.eq(graph.name())).fetchOne(g.LAST_CAPTURED),
                dsl.selectFrom(p).where(p.GRAPH_NAME.eq(graph.name())).orderBy(p.GATHERER_NAME).fetch().intoMaps(),
                dsl.selectFrom(STORE_GRAPH_SOURCE).where(STORE_GRAPH_SOURCE.GRAPH_NAME.eq(graph.name()))
                    .orderBy(STORE_GRAPH_SOURCE.SOURCE_NAME).fetch().intoMaps());

            CapturedStore.writeSource(lent.directory(), SDL);
            capture.run();
            var clean = state.get();
            assertThat(dsl.fetchCount(problems, problems.GRAPH_NAME.eq(graph.name())))
                .as("a clean reading leaves no problem").isZero();

            CapturedStore.writeSource(lent.directory(), "type Query { film: }\n");
            org.assertj.core.api.Assertions.assertThatThrownBy(capture::run)
                .as("the reading stops at the parse");
            assertThat(state.get())
                .as("the graph's last reading, its progress and its sources are as the clean reading left them")
                .isEqualTo(clean);
            assertThat(dsl.fetchCount(problems, problems.GRAPH_NAME.eq(graph.name())))
                .as("the parse problem is written").isPositive();

            CapturedStore.writeSource(lent.directory(), SDL);
            capture.run();
            assertThat(dsl.fetchCount(problems, problems.GRAPH_NAME.eq(graph.name())))
                .as("a reading that parses again sweeps the problem").isZero();
            return null;
        });
    }

    private static GraphIdentity graph(Path baseDir) {
        return new GraphIdentity(GRAPH_NAME, baseDir);
    }

    /**
     * One round over {@code jars}, both passes, in the order a run has.
     *
     * <p>The entries themselves rather than a census someone else read, which is what makes the
     * assertions below about the store rather than about the fixture.
     */
    private static void capture(Path directory, Path scratch, Path... jars) {
        CapturedStore.writeSource(scratch, SDL);
        GraphitronStore.captured(directory, graph(scratch), CapturedStore.corpusOf(scratch),
            entries(jars), null).close();
    }

    /** The jars as the classified entries a build would hand over. */
    private static List<ClasspathEntry> entries(Path... jars) {
        return java.util.Arrays.stream(jars)
            .map(jar -> new ClasspathEntry(jar, ClasspathEntry.Origin.DECLARED, null))
            .toList();
    }

    /** This reading's instant, which every relation the pass fills sweeps by. */
    private static java.time.LocalDateTime now() {
        return java.time.LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    /**
     * {@link #TABLE_BOUND_SDL} captured over a real catalog, so the table-bound relations take rows.
     *
     * <p>With the corpus rather than {@code SubjectConfig.none()}, which is what makes that
     * sentence true. The document gatherer re-reads the corpus from configuration, and the entry
     * relations it anchors are swept against what it wrote, so a pass given no corpus loses every
     * {@code @table} binding to that sweep and leaves every relation reading a binding empty however bound
     * the schema is. {@code CapturedStore.corpusOf} exists for exactly this and its own comment
     * names the silence.
     */
    private static void captureBound(FactGraphs.LentGraph lent, CatalogInput jooq) {
        CapturedStore.writeSource(lent.directory(), TABLE_BOUND_SDL);
        ModelCapture.capture(lent.dsl(), new GraphIdentity(lent.graphName(), lent.directory()),
            CapturedStore.withCatalog(CapturedStore.corpusOf(lent.directory()), jooq), List.of(),
            CapturedStore.loaderOf(jooq), now());
    }

    /** {@code table}'s graph partition column, or null where its rows are no one graph's. */
    private static Field<String> graphColumn(Table<?> table) {
        return table.field("GRAPH_NAME", String.class);
    }

    /**
     * Row counts of {@code graphName} per graph-partitioned base relation; relations keyed by
     * source rather than graph are every graph's on a shared store and are left out. Views hold
     * nothing of their own and are left out, and so are
     * {@code store_graph_write}, {@code store_graph_write_stage} and {@code store_graph_read}, which record the work each run did
     * rather than anything it read, a capture at a time: they grow by every capture, and a warm run
     * doing less is the point of a warm start.
     */
    private static Map<String, Integer> census(DSLContext dsl, String graphName) {
        var counts = new LinkedHashMap<String, Integer>();
        for (Table<?> table : Public.PUBLIC.getTables()) {
            Field<String> graph = graphColumn(table);
            if (graph != null
                    && table.getOptions().type() != TableOptions.TableType.VIEW
                    && !table.equals(Public.PUBLIC.STORE_GRAPH_WRITE)
                    && !table.equals(Public.PUBLIC.STORE_GRAPH_WRITE_STAGE)
                    && !table.equals(Public.PUBLIC.STORE_GRAPH_READ)) {
                counts.put(table.getName(), dsl.fetchCount(table, graph.eq(graphName)));
            }
        }
        return counts;
    }

    private static String stampOf(Path directory, Path source) {
        try (var store = GraphitronModelStore.openAt(directory)) {
            return store.dsl().select(STORE_SOURCE.STAMP).from(STORE_SOURCE)
                .where(STORE_SOURCE.SOURCE_NAME.eq(source.toString()))
                .fetchOne(0, String.class);
        }
    }

    private static String hash(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // Recomputed here rather than delegated, the point being that a reader with only the
            // file can arrive at the recorded value; the scheme tag is part of what it arrives at.
            return "sha256:" + HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every JVM", e);
        }
    }

    private static Path jarWith(Path directory, String... classNames) throws IOException {
        Path jar = directory.resolve("fixture-library.jar");
        try (OutputStream out = Files.newOutputStream(jar);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String className : classNames) {
                byte[] bytes = ClassFile.of().build(ClassDesc.of(className),
                    cb -> cb.withFlags(ClassFile.ACC_PUBLIC));
                zip.putNextEntry(new ZipEntry(className.replace('.', '/') + ".class"));
                zip.write(bytes);
                zip.closeEntry();
            }
        }
        return jar;
    }
}
