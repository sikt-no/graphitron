package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.config.SessionStateConfig;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.ModelCapture;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static no.sikt.graphitron.model.Public.PUBLIC;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
import static no.sikt.graphitron.model.Tables.CODE_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_WRITE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a recapture writes to the code family: nothing for an entry it left unopened or opened and
 * found as it was, and for an entry whose classes changed only the rows that changed, a member the
 * class no longer declares pruned. Read off the rows each capture reports writing per relation, in
 * {@code store_graph_write}, which a mark stamped on every row would fill on every capture.
 *
 * <p>Over entries built here, so their bytes can change between readings, captured into the pool's
 * store for graphs of several classpaths, so a second graph can open an entry the first reads. The
 * cases share the one store, each over entries and class names of its own.
 */
class CodeRecaptureTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The mixed key every case is lent its store under. */
    private static final String KEY = "code-recapture";

    @TempDir
    Path tmp;

    private static final String SDL = "type Query { title: String }\n";

    /**
     * The code relations whose rows a reading of the classpath states, and the class files beside
     * them. Not the classpaths' classes, their exits and the slot names, which are derived per ordered
     * classpath and per entry after the reading and say on their own terms when they are written again.
     */
    private static final Set<String> DERIVED = Set.of("CODE_CLASSPATH", "CODE_CLASSPATH_ENTRY",
        "CODE_CLASSPATH_CLASS", "CODE_CLASSPATH_READING_ENTRY", "CODE_GRAPH_CLASSPATH", "CODE_CLASS_EXIT",
        "CODE_ENTRY_EXIT_READING", "CODE_READ_SLOT_NAME", "CODE_ENTRY_SLOT_NAME_READING");

    /**
     * Film names a nested class in a signature, which the census leaves out and the code gatherer
     * reads by name, so its class file is the code gatherer's subtype of {@code store_class_file}: the
     * classpath reading reopening the entry prunes its own files and leaves that one, and with it
     * everything {@code code_class} hangs off it.
     */
    @Test
    @DisplayName("an unchanged recapture writes no code row; a changed class writes its own rows, its removed member pruned")
    void aRecaptureWritesOnlyWhatChanged() {
        String film = "com.example.films.Film";
        String credit = film + "$Credit";
        Path films = tmp.resolve("films.jar");
        write(films, Map.of(film, new String[] {"getTitle:String", "getYear:int", "getCredit:" + credit},
            credit, new String[] {"getRole:String"}));
        Path actors = tmp.resolve("actors.jar");
        write(actors, Map.of("com.example.actors.Actor", new String[] {"getName:String"}));
        var classpath = List.of(ClasspathEntry.project(films), ClasspathEntry.project(actors));
        FACTS.lendMixed(KEY, null, lent -> {
            var dsl = lent.dsl();
            var graph = lent.graphName();
            capture(lent, graph, SubjectConfig.none(), classpath);
            assertThat(slots(dsl, film)).containsExactly("credit", "title", "year");
            assertThat(slots(dsl, credit)).as("the nested class, read by name").containsExactly("role");
            var actorRows = rowsOf(dsl, actors);
            assertThat(actorRows).as("the entry left alone below holds rows to keep").containsKey("code_method");

            capture(lent, graph, SubjectConfig.none(), classpath);
            assertThat(written(dsl, graph))
                .as("a recapture of entries whose bytes did not move writes no code row")
                .isEmpty();

            write(films, Map.of(film, new String[] {"getTitle:String", "getYear:int", "getCredit:" + credit},
                credit, new String[] {"getRole:String"}));
            capture(lent, graph, SubjectConfig.none(), classpath);
            assertThat(rowsOf(dsl, actors))
                .as("the entry left unopened keeps every row while the other is reopened")
                .isEqualTo(actorRows);
            assertThat(written(dsl, graph))
                .as("an entry reopened whose classes did not change restates its files' times and no code"
                    + " row, the nested class's file the code gatherer's own")
                .containsExactlyInAnyOrderEntriesOf(Map.of("STORE_CLASS_FILE", 2L));

            write(films, Map.of(film, new String[] {"getTitle:String", "getRating:int", "getCredit:" + credit},
                credit, new String[] {"getRole:String"}));
            capture(lent, graph, SubjectConfig.none(), classpath);
            assertThat(written(dsl, graph))
                .as("the changed class's rows alone: the member it dropped deleted and the one it gained"
                    + " inserted, at the method, its arm and its slot, the entry's read slot version moved,"
                    + " and the files restated")
                .containsExactlyInAnyOrderEntriesOf(Map.of("CODE_METHOD", 2L, "CODE_SERVICE_METHOD", 2L,
                    "CODE_READ_SLOT", 2L, "CODE_ENTRY_VERSION", 1L, "STORE_CLASS_FILE", 2L));
            assertThat(dsl.select(CODE_METHOD.METHOD_NAME).from(CODE_METHOD)
                    .where(CODE_METHOD.SOURCE_NAME.eq(films.toString()))
                    .and(CODE_METHOD.METHOD_NAME.startsWith("get"))
                    .fetch(CODE_METHOD.METHOD_NAME))
                .as("the dropped member pruned, the nested class's own getter beside them")
                .containsExactlyInAnyOrder("getTitle", "getRating", "getCredit", "getRole");
            assertThat(slots(dsl, film)).containsExactly("credit", "rating", "title");
            assertThat(slots(dsl, credit)).containsExactly("role");
            assertThat(rowsOf(dsl, actors)).as("and again").isEqualTo(actorRows);
            return null;
        });
    }

    /**
     * A handle class is read from the entries every graph that names it reads, and its slots are no
     * census's: the census of a declared jar writes the class and none of its members. So the reading
     * that opens the jar for a graph naming no handle states the handle's slots all the same, for the
     * graph that names it; otherwise its prune would take them until that graph next captured.
     */
    @Test
    @DisplayName("a handle's slots stand when another graph opens its entry, and are added over an unchanged one")
    void aHandlesSlotsStandWhenAnotherGraphOpensItsEntry() {
        Path films = tmp.resolve("films.jar");
        write(films, Map.of("com.example.handles.Film", new String[] {"getTitle:String"}));
        Path library = tmp.resolve("library.jar");
        write(library, Map.of("com.example.lib.Session", new String[] {"getPrincipal:String"}));
        var declared = new ClasspathEntry(library, ClasspathEntry.Origin.DECLARED, null);
        var classpath = List.of(ClasspathEntry.project(films), declared);
        var handle = withHandle(SubjectConfig.none(), "com.example.lib.Session");
        FACTS.lendMixed(KEY, null, lent -> {
            var dsl = lent.dsl();
            var graph = lent.graphName();
            capture(lent, graph, SubjectConfig.none(), classpath);
            assertThat(slots(dsl, "com.example.lib.Session"))
                .as("a declared jar's class offers no slots of its own reading").isEmpty();

            capture(lent, graph, handle, classpath);
            assertThat(slots(dsl, "com.example.lib.Session"))
                .as("the handle the configuration now names is read over the unchanged entry")
                .containsExactly("principal");

            write(library, Map.of("com.example.lib.Session", new String[] {"getPrincipal:String"},
                "com.example.lib.Other", new String[] {"getName:String"}));
            capture(lent, graph + ".other", SubjectConfig.none(), List.of(declared));
            assertThat(slots(dsl, "com.example.lib.Session"))
                .as("another graph naming no handle opened the entry, and the handle's slots stand")
                .containsExactly("principal");

            capture(lent, graph, handle, classpath);
            assertThat(written(dsl, graph))
                .as("the handle's graph finds its entry as the other graph left it and writes no code row")
                .isEmpty();
            return null;
        });
    }

    /**
     * Another graph's reading that takes a class from an entry this graph sees it on hands the name
     * to the next entry this graph declares it on, though that reading is dated before this graph's
     * last: captures of two graphs are dated when each begins, and one that began first may write
     * last. The entry this graph finds unchanged afterwards was written since it derived, whatever
     * the instants say.
     */
    @Test
    @DisplayName("a class another graph's earlier-dated reading takes goes to the next entry declaring it")
    void aClassAnotherGraphTakesGoesToTheNextEntry() {
        Path first = tmp.resolve("first.jar");
        write(first, Map.of("com.example.Shared", new String[] {}, "com.example.Kept", new String[] {}));
        Path second = tmp.resolve("second.jar");
        write(second, Map.of("com.example.Shared", new String[] {}));
        var reading = List.of(ClasspathEntry.project(first), ClasspathEntry.project(second));
        LocalDateTime at = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        FACTS.lendMixed(KEY, null, lent -> {
            var dsl = lent.dsl();
            var graph = lent.graphName();
            capture(lent, graph, SubjectConfig.none(), reading, at.plusSeconds(10));
            assertThat(seenOn(dsl, graph, "com.example.Shared")).as("the first entry's copy")
                .isEqualTo(first.toString());

            write(first, Map.of("com.example.Kept", new String[] {}));
            capture(lent, graph + ".other", SubjectConfig.none(), List.of(ClasspathEntry.project(first)),
                at.plusSeconds(5));
            capture(lent, graph, SubjectConfig.none(), reading, at.plusSeconds(20));
            assertThat(seenOn(dsl, graph, "com.example.Shared"))
                .as("the other graph's reading took it from the first entry, and the second's copy is seen")
                .isEqualTo(second.toString());
            return null;
        });
    }

    /**
     * An entry another graph read, which this graph's classpath names but did not hold when this
     * graph last derived, is claimed unchanged once it is back, and its classes are this graph's: the
     * entry joined the graph's claims though no reading of it is newer than the graph's last.
     */
    @Test
    @DisplayName("an entry another graph read, claimed unchanged once it appears, gives the graph its classes")
    void anEntryClaimedUnchangedGivesTheGraphItsClasses() {
        Path app = tmp.resolve("app.jar");
        write(app, Map.of("com.example.App", new String[] {}));
        Path library = tmp.resolve("library.jar");
        write(library, Map.of("com.example.Library", new String[] {}));
        Path away = tmp.resolve("library.away");
        var reading = List.of(ClasspathEntry.project(app), ClasspathEntry.project(library));
        FACTS.lendMixed(KEY, null, lent -> {
            var dsl = lent.dsl();
            var graph = lent.graphName();
            capture(lent, graph + ".other", SubjectConfig.none(), List.of(ClasspathEntry.project(library)));
            move(library, away);
            capture(lent, graph, SubjectConfig.none(), reading);
            assertThat(seenOn(dsl, graph, "com.example.Library")).as("the library is not there to read")
                .isNull();

            move(away, library);
            capture(lent, graph, SubjectConfig.none(), reading);
            assertThat(seenOn(dsl, graph, "com.example.Library"))
                .as("the library, back with the bytes the other graph read, is claimed and its class seen")
                .isEqualTo(library.toString());
            return null;
        });
    }

    /** One reading of {@code graph}, its schema written beside the lent graph's. */
    private static void capture(FactGraphs.LentGraph lent, String graph, SubjectConfig configuration,
                                List<ClasspathEntry> classpath) {
        capture(lent, graph, configuration, classpath, LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
    }

    /** One reading of {@code graph} dated {@code readAt}. */
    private static void capture(FactGraphs.LentGraph lent, String graph, SubjectConfig configuration,
                                List<ClasspathEntry> classpath, LocalDateTime readAt) {
        Path directory = lent.directory().resolve(graph);
        CapturedStore.writeSource(directory, SDL);
        var corpus = CapturedStore.corpusOf(directory);
        ModelCapture.capture(lent.dsl(), new GraphIdentity(graph, directory), withSession(corpus, configuration),
            classpath, null, readAt);
    }

    /** The entry whose copy of {@code className} {@code graph} sees, or null where it sees none. */
    private static String seenOn(DSLContext dsl, String graph, String className) {
        var g = CODE_CLASSPATH_CLASS;
        var named = CODE_GRAPH_CLASSPATH;
        return dsl.select(g.SOURCE_NAME).from(g)
            .where(g.CLASSPATH_ID.eq(org.jooq.impl.DSL.field(org.jooq.impl.DSL.select(named.CLASSPATH_ID)
                .from(named).where(named.GRAPH_NAME.eq(graph)))))
            .and(g.CLASS_NAME.eq(className))
            .fetchOne(g.SOURCE_NAME);
    }

    /** {@code from} moved to {@code to}, its bytes and modification time as they were. */
    private static void move(Path from, Path to) {
        try {
            Files.move(from, to);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The rows each relation in scope reported writing in {@code graph}'s latest capture, where any. */
    private static Map<String, Long> written(DSLContext dsl, String graph) {
        var w = STORE_GRAPH_WRITE;
        var rows = DSL.sum(w.ROWS_WRITTEN);
        var found = new TreeMap<String, Long>();
        dsl.select(w.TABLE_NAME, rows).from(w)
            .where(w.GRAPH_NAME.eq(graph))
            .and(w.TABLE_NAME.startsWith("CODE_").or(w.TABLE_NAME.eq("STORE_CLASS_FILE")))
            .and(w.TABLE_NAME.notIn(DERIVED))
            .groupBy(w.TABLE_NAME)
            .having(rows.gt(java.math.BigDecimal.ZERO))
            .forEach(row -> found.put(row.value1(), row.value2().longValue()));
        return found;
    }

    /** How many rows each source-keyed code relation holds of one entry. */
    private static Map<String, Integer> rowsOf(DSLContext dsl, Path entry) {
        var counts = new TreeMap<String, Integer>();
        for (var table : PUBLIC.getTables()) {
            String name = table.getName().toLowerCase(java.util.Locale.ROOT);
            var source = table.field("SOURCE_NAME", String.class);
            if (source != null && (name.startsWith("code_") || name.equals("store_class_file"))
                    && !DERIVED.contains(table.getName().toUpperCase(java.util.Locale.ROOT))) {
                counts.put(name, dsl.fetchCount(table, source.eq(entry.toString())));
            }
        }
        return counts;
    }

    /** The slot names {@code className} offers, in name order. */
    private static List<String> slots(DSLContext dsl, String className) {
        return dsl.select(CODE_READ_SLOT.SLOT_NAME).from(CODE_READ_SLOT)
            .where(CODE_READ_SLOT.CLASS_NAME.eq(className))
            .orderBy(CODE_READ_SLOT.SLOT_NAME)
            .fetch(CODE_READ_SLOT.SLOT_NAME);
    }

    /** {@code config} with {@code handle} named as its session handle. */
    private static SubjectConfig withHandle(SubjectConfig config, String handle) {
        return new SubjectConfig(config.recipe(), config.jooqPackage(), config.supergraph(), config.output(),
            config.tenantColumn(), config.lint(), new SessionStateConfig.Callbacks(Optional.of(handle)),
            config.maxAllowedPageSize(), config.outbox());
    }

    /** {@code corpus} under {@code configuration}'s session state. */
    private static SubjectConfig withSession(SubjectConfig corpus, SubjectConfig configuration) {
        return new SubjectConfig(corpus.recipe(), corpus.jooqPackage(), corpus.supergraph(), corpus.output(),
            corpus.tenantColumn(), corpus.lint(), configuration.sessionState(), corpus.maxAllowedPageSize(),
            corpus.outbox());
    }

    /** When the next jar's entries were written, ten seconds on from the last, so each write moves its bytes. */
    private static final java.util.concurrent.atomic.AtomicLong WRITTEN_AT =
        new java.util.concurrent.atomic.AtomicLong(LocalDateTime.of(2026, 1, 1, 12, 0)
            .toInstant(java.time.ZoneOffset.UTC).toEpochMilli());

    /**
     * {@code jar} written to hold each public class with a public no-argument constructor and its
     * getters, every entry dated one instant later than the last write's, so a jar written again
     * with the same classes is a jar whose bytes moved and whose classes did not.
     */
    private static void write(Path jar, Map<String, String[]> classes) {
        long at = WRITTEN_AT.addAndGet(10_000);
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var entry : new TreeMap<>(classes).entrySet()) {
                var zipped = new ZipEntry(entry.getKey().replace('.', '/') + ".class");
                zipped.setTime(at);
                zip.putNextEntry(zipped);
                zip.write(classWith(entry.getKey(), entry.getValue()));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Each getter as {@code name:type}, the type {@code int}, {@code String} or a binary class name, returning its zero. */
    private static byte[] classWith(String className, String... getters) {
        return ClassFile.of().build(ClassDesc.of(className), cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC);
            cb.withSuperclass(ConstantDescs.CD_Object);
            cb.withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PUBLIC,
                code -> code.aload(0)
                    .invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void)
                    .return_());
            for (String getter : getters) {
                String name = getter.substring(0, getter.indexOf(':'));
                String type = getter.substring(getter.indexOf(':') + 1);
                boolean primitive = type.equals("int");
                var returned = primitive ? ConstantDescs.CD_int
                    : type.equals("String") ? ConstantDescs.CD_String : ClassDesc.of(type);
                cb.withMethodBody(name, MethodTypeDesc.of(returned), ClassFile.ACC_PUBLIC, code -> {
                    if (primitive) {
                        code.iconst_0().ireturn();
                    } else {
                        code.aconst_null().areturn();
                    }
                });
            }
        });
    }
}
