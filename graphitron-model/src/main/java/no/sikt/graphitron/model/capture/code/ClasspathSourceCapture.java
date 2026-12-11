package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.sources.SourceClaims;
import no.sikt.graphitron.model.sink.AnchorStage;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.classpath.ClassfileCensus;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.sink.BindBatch;
import no.sikt.graphitron.model.sources.Observation;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Rows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_CLASS_FILE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * The gatherer that reads the classpath, once, and owns the store's record of what was read.
 *
 * <p>{@link CodeCapture} writes from the classpath and is handed this reading rather than opening
 * every entry for itself. It owns no provenance either: the source row, its stamp and this graph's
 * claim are written here, so where a row came from has one answer. Two gatherers were handed this
 * reading while the census stood beside the arms, and the arrangement outlived the second one:
 * what a corpus reader owns is not a function of how many gatherers read it.
 *
 * <p>The stamp is on the claim as well as the source, because {@code store_source} is store-global
 * and cannot say whether <em>this</em> graph holds rows derived from those bytes. Two graphs on
 * one jar get the wrong answer from the global column and the right one from the claim.
 *
 * <p>An entry gone from disk is forgotten and its rows cascade away with the source row, once no
 * graph claims it. An entry this graph merely stopped reading is unclaimed, not forgotten, and one
 * gone from disk that another graph still claims waits for that graph's next capture.
 */
public final class ClasspathSourceCapture {

    private ClasspathSourceCapture() {}

    /**
     * One entry of the classpath and what this reading found in it.
     *
     * <p>Fewer arms than a document has, because an entry states less. There is no parse to refuse:
     * {@link ClassfileCensus} declares nothing for an entry it cannot open rather than failing the
     * reading, so an unreadable entry and an empty one are one case here. And nothing needs an arm
     * for an entry that left, the source row's deletion being what removes its rows.
     */
    public sealed interface ClasspathSource {

        /** The entry, spelled as the store names it. */
        String sourceName();

        /**
         * An entry this reading opened, and the classes it declared.
         *
         * <p>Carries its classes because every consumer of this family is set-based over the whole
         * classpath: an ancestry walk resolves a supertype in whichever entry declares it, so an
         * entry withheld from the reading would not make its classes unwritten, it would make
         * another entry's answers wrong.
         *
         * <p>{@code stamp} is what the entry's bytes hashed to, or null where they could not be
         * hashed: what {@link #vouch} writes on its source row once the classes are transcribed.
         */
        record Read(String sourceName, List<ClassfileCensus.ClassAt> classes, String stamp)
            implements ClasspathSource {}

        /**
         * An entry the reading skipped before opening it.
         *
         * <p>A transitive dependency is the case: it is on the classpath and is not this run's to
         * read. It is named here rather than left out so a caller can tell an entry nobody read
         * from an entry that declared nothing, which the store deliberately cannot, no row being
         * written for it at all.
         */
        record Skipped(String sourceName) implements ClasspathSource {}

        /**
         * An entry whose bytes are the ones this graph's rows were already derived from.
         *
         * <p>Not opened, which is the whole of the saving: the classfiles are the expensive thing
         * and nothing in them has moved. Its rows are the ones the reading that opened it wrote,
         * and are outside every slice this reading prunes, a slice being the entries it read.
         *
         * <p>The store's answer, not the graph's: the entry's rows are every graph's, so a jar
         * another graph's capture transcribed is unchanged here too. A graph's own derivations
         * over the entry are therefore not vouched for by it; they keep a record of what they
         * were derived from.
         */
        record Unchanged(String sourceName) implements ClasspathSource {}
    }

    /**
     * Reads {@code classpath} and records what was read.
     *
     * <p>The instant is the caller's, on every gatherer's terms: the entries' source rows and this
     * graph's claims carry it, which is what a later reading's observation dates them by.
     *
     * @param observation what a dev session watches and has seen move, so an entry nothing moved
     *                    under is left alone on the stamp the store holds; null for a run watching
     *                    nothing, which decides every entry from the filesystem
     */
    public static Reading capture(DSLContext dsl, String graph, List<ClasspathEntry> classpath,
                                  LocalDateTime readAt, Observation observation) {
        Progress.started(dsl, graph, GATHERER);
        var read = dsl.transactionResult(
            tx -> gather(tx.dsl(), graph, classpath, readAt, observation));
        Progress.completed(dsl, graph, GATHERER);
        return read;
    }

    /** This gatherer's row in {@code store_graph_progress}, and its stages' folder. */
    public static final String GATHERER = "classpath-source";

    /**
     * The anchor phase's stages, in the order they run, which is {@code meta_stage}'s order for this
     * gatherer.
     */
    public static final List<AnchorStage> STAGES = List.of(
        new AnchorStage(StaleModuleDefects.STAGE, StaleModuleDefects.class, StaleModuleDefects::write));

    /**
     * Runs the anchor phase for {@code graph}, recorded as this gatherer's run: after the code
     * gatherer has written the classes the reading found and {@link #vouch} has vouched for them, so
     * a stage comparing the entries' class times reads this reading's.
     */
    public static void anchor(DSLContext dsl, String graph, LocalDateTime readAt) {
        Progress.started(dsl, graph, GATHERER);
        dsl.transaction(tx -> AnchorStage.runAll(tx.dsl(), graph, readAt, STAGES));
        Progress.completed(dsl, graph, GATHERER);
    }

    /** The corpus this gatherer crawls, as {@code meta_gatherer_corpus} declares it. */
    private static final String CORPUS = "classpath";

    private static Reading gather(DSLContext dsl, String graph, List<ClasspathEntry> classpath,
                                  LocalDateTime readAt, Observation observation) {
        var declared = declared(classpath);
        if (declared.isEmpty()) {
            // A run handed no classpath has nothing to say about one. Claiming nothing and
            // forgetting nothing is the whole of that: a reading that treated an empty classpath
            // as "every entry has left" would reclaim another reading's corpus.
            return new Reading(new ClassfileCensus.Census(List.of(), List.of()), List.of(), graph, List.of(),
                Set.of());
        }
        // What the store's rows of each entry were read from, before anything is written over it.
        var held = held(dsl);
        // Each entry's stamp, computed at most once and only where nothing vouches for the held one.
        var stamps = new java.util.HashMap<String, String>();
        var changed = new java.util.ArrayList<ClasspathEntry>();
        var unchanged = new java.util.ArrayList<String>();
        var verified = new java.util.ArrayList<String>();
        for (ClasspathEntry entry : declared) {
            String name = entry.path().toString();
            Held known = held.get(name);
            if (known != null && known.stamp() != null && vouchedFor(entry, known, observation)) {
                stamps.put(name, known.stamp());
                unchanged.add(name);
                continue;
            }
            String stamp = stampOf(entry);
            stamps.put(name, stamp);
            if (stamp != null && known != null && stamp.equals(known.stamp())) {
                unchanged.add(name);
                verified.add(name);
            } else {
                changed.add(entry);
            }
        }
        // A stamp computed and found equal is a read of the entry as surely as one that differed, so
        // it is dated like one: a session's observation trusts what was verified after its floor.
        // Only a run watched by one dates it. The row is every graph's, so a write would hold it
        // against every capture beside this one, and a run with no session has none to serve.
        if (observation != null) {
            date(dsl, verified, readAt);
        }
        var reading = read(dsl, changed, readAt, stamps);
        var claimed = new LinkedHashSet<String>();
        declared.forEach(entry -> claimed.add(entry.path().toString()));

        var sources = new java.util.ArrayList<>(reading.sources());
        unchanged.forEach(name -> sources.add(new ClasspathSource.Unchanged(name)));
        for (ClasspathEntry entry : classpath) {
            String name = entry.path().toString();
            if (!claimed.contains(name)) {
                sources.add(new ClasspathSource.Skipped(name));
            }
        }

        release(dsl, graph, List.copyOf(claimed));
        // Every entry this graph reads, which is the ones opened and the ones left alone alike. An
        // entry left alone is still this graph's to see: the claim is how a graph-scoped view
        // reaches a source-keyed fact, and a reading that declined to open a file did not stop
        // reading it. Read entries and unchanged ones only, never the whole declared list: an entry
        // nothing has ever opened has no source row for the claim to hang on.
        var read = new LinkedHashSet<String>();
        reading.census().entries().forEach(at -> read.add(at.source()));
        read.addAll(unchanged);
        claim(dsl, graph, List.copyOf(read), stamps, readAt);
        // After the claims this graph has let go, and never before them: an entry still claimed is
        // skipped, so reclaiming first would leave this graph's own vanished entries for a capture
        // that has already passed. Every entry the configuration named counts as read, an entry
        // left alone being one this reading vouched for rather than one it lost.
        reclaim(dsl, claimed);
        // The platform, last: what a name the classpath does not declare resolves to, read when its
        // stamp moved and claimed by every graph whatever it reads.
        var pruned = new java.util.ArrayList<>(reading.pruned());
        var inserted = new LinkedHashSet<>(reading.inserted());
        var platform = platform(dsl, held, readAt, pruned, inserted);
        sources.add(platform);
        claim(dsl, graph, List.of(PlatformClasses.SOURCE),
            java.util.Map.of(PlatformClasses.SOURCE, PlatformClasses.stamp()), readAt);
        // In classpath order, which is the order a class name two entries declare resolves in.
        var order = new java.util.HashMap<String, Integer>();
        for (ClasspathEntry entry : classpath) {
            order.putIfAbsent(entry.path().toString(), order.size());
        }
        sources.sort(java.util.Comparator.comparingInt(
            source -> order.getOrDefault(source.sourceName(), Integer.MAX_VALUE)));
        var census = platform instanceof ClasspathSource.Read platformRead
            ? new ClassfileCensus.Census(
                java.util.stream.Stream.concat(reading.census().entries().stream(),
                    java.util.stream.Stream.of(PLATFORM_ENTRY)).toList(),
                java.util.stream.Stream.concat(reading.census().classes().stream(),
                    platformRead.classes().stream()).toList())
            : reading.census();
        return new Reading(census, List.copyOf(sources), graph, List.copyOf(pruned), Set.copyOf(inserted));
    }

    /** The platform's entry, which the census never reads from a classpath. */
    private static final ClassfileCensus.EntryAt PLATFORM_ENTRY =
        new ClassfileCensus.EntryAt(PlatformClasses.SOURCE, "PLATFORM", "PLATFORM", null);

    /**
     * The platform's source: left alone where the store holds its rows for this image, read
     * otherwise, its throwables written as class files and handed on as an entry read, so the code
     * gatherer transcribes them and the prune scoped to entries read takes what an older image had.
     */
    private static ClasspathSource platform(DSLContext dsl, java.util.Map<String, Held> held,
                                            LocalDateTime readAt, List<String> pruned,
                                            Set<String> inserted) {
        String stamp = PlatformClasses.stamp();
        Held known = held.get(PlatformClasses.SOURCE);
        if (known != null && stamp.equals(known.stamp())) {
            return new ClasspathSource.Unchanged(PlatformClasses.SOURCE);
        }
        var classes = PlatformClasses.throwables();
        var platformInserted = writeSources(dsl, List.of(PLATFORM_ENTRY), java.util.Map.of(), readAt);
        inserted.addAll(platformInserted);
        pruned.addAll(classFiles(dsl, classes, List.of(PlatformClasses.SOURCE), platformInserted));
        return new ClasspathSource.Read(PlatformClasses.SOURCE, classes, stamp);
    }

    /** The entries this run may read at all, which is every one it did not inherit. */
    private static List<ClasspathEntry> declared(List<ClasspathEntry> classpath) {
        return classpath.stream()
            .filter(entry -> entry.origin() != ClasspathEntry.Origin.TRANSITIVE)
            .toList();
    }

    /**
     * What each classpath entry the store holds rows for was last read from, by entry.
     *
     * <p>The store's answer and not the graph's, which is a correction. The question a skip asks is
     * whether the rows a reading would write are already there and already derived from these bytes,
     * and for this corpus that is not a per-graph question: no relation the classpath feeds carries
     * a graph at all, so the rows are the store's and a second graph reading one jar would write the
     * rows the first graph wrote. Asking the graph's own claim instead made every graph after the
     * first re-read a classpath nothing had changed, which on this module's output is sixteen
     * thousand rows re-derived per graph.
     *
     * <p>What stays per graph is the claim, not the reading. A graph must still say it reads an
     * entry, because that membership is how a graph-scoped view reaches a source-keyed fact; the
     * skip above leaves that write alone and declines only the reading behind it.
     */
    private static java.util.Map<String, Held> held(DSLContext dsl) {
        var t = STORE_SOURCE;
        var held = new java.util.HashMap<String, Held>();
        dsl.select(t.SOURCE_NAME, t.STAMP, t.READ_AT)
            .from(t)
            .where(t.SOURCE_KIND.in("JAR", "DIRECTORY", "PLATFORM"))
            .and(t.STAMP.isNotNull())
            .forEach(row -> held.put(row.value1(), new Held(row.value2(), row.value3())));
        return held;
    }

    /** What the store holds about one entry: what it was stamped as, and when that read began. */
    private record Held(String stamp, LocalDateTime readAt) {}

    /**
     * Whether the held stamp can be believed without computing one. A release jar in a repository
     * cannot change under its coordinate, so the stamp it was first read under is its stamp for
     * good. Anything else is believed only where a dev session's watcher has seen nothing move
     * under it since the store read it; the observation keys an entry by its absolute, normalised
     * path, which is what the session's fold names a root by.
     */
    private static boolean vouchedFor(ClasspathEntry entry, Held known, Observation observation) {
        if (entry.kind() == ClasspathEntry.Kind.RELEASE && !builtByWorkspace(entry)) {
            return true;
        }
        if (observation == null) {
            return false;
        }
        String key = entry.path().toAbsolutePath().normalize().toString();
        return observation.trusts(CORPUS, key, known.readAt());
    }

    /** Whether the entry is a workspace module's own output, under that module's own tree. */
    private static boolean builtByWorkspace(ClasspathEntry entry) {
        return entry.module() != null && entry.path().toAbsolutePath().normalize()
            .startsWith(entry.module().baseDirectory().toAbsolutePath().normalize());
    }

    /** Dates the entries whose stamp was computed and found equal to the one the store held. */
    private static void date(DSLContext dsl, List<String> verified, LocalDateTime readAt) {
        if (verified.isEmpty()) {
            return;
        }
        var t = STORE_SOURCE;
        dsl.update(t).set(t.READ_AT, readAt).where(t.SOURCE_NAME.in(verified)).execute();
    }

    /**
     * The claims this graph has stopped holding, which are the entries it no longer reads.
     *
     * <p>Only the claim goes. The entry's rows are store-global and another graph may be reading
     * them, so what a graph stops reading is unclaimed rather than forgotten; forgetting is the
     * filesystem's to decide and {@link #reclaim} below asks it.
     */
    private static void release(DSLContext dsl, String graph, List<String> read) {
        var m = STORE_GRAPH_SOURCE;
        var t = STORE_SOURCE;
        Condition scope = m.GRAPH_NAME.eq(graph)
            .and(m.SOURCE_NAME.in(dsl.select(t.SOURCE_NAME).from(t)
                .where(t.SOURCE_KIND.in("JAR", "DIRECTORY"))));
        if (!read.isEmpty()) {
            scope = scope.and(m.SOURCE_NAME.notIn(read));
        }
        dsl.deleteFrom(m).where(scope).execute();
    }

    /**
     * The reading alone, for a caller with no graph to claim against.
     *
     * <p>The classpath families are store-global: what a classfile declares is a fact about the
     * entry and not about whoever read it, so the rows and the source row beneath them are
     * complete without a claim. What the claim adds is the answer to whether a given graph may
     * leave an entry alone on a later reading, which a caller holding no graph is not asking.
     */
    public static Reading read(DSLContext dsl, List<ClasspathEntry> classpath,
                               LocalDateTime readAt) {
        var stamps = new java.util.HashMap<String, String>();
        declared(classpath).forEach(entry -> stamps.put(entry.path().toString(), stampOf(entry)));
        return read(dsl, classpath, readAt, stamps);
    }

    private static Reading read(DSLContext dsl, List<ClasspathEntry> classpath,
                                LocalDateTime readAt, java.util.Map<String, String> stamps) {
        var census = ClassfileCensus.read(declared(classpath));
        var read = new LinkedHashSet<String>();
        census.entries().forEach(at -> read.add(at.source()));
        var inserted = writeSources(dsl, census.entries(), newestClasses(census.classes()), readAt);
        // The files under those entries, which is the grain the families below key themselves by
        // and therefore the grain a deletion has to be noticed at. Staged and pruned per entry, so
        // a class a compile removed takes its rows with it rather than outliving them.
        var pruned = classFiles(dsl, census.classes(), read, inserted);

        var byEntry = census.classes().stream()
            .collect(java.util.stream.Collectors.groupingBy(ClassfileCensus.ClassAt::source));
        var sources = new java.util.ArrayList<ClasspathSource>();
        for (var at : census.entries()) {
            sources.add(new ClasspathSource.Read(at.source(),
                byEntry.getOrDefault(at.source(), List.of()), stamps.get(at.source())));
        }
        for (ClasspathEntry entry : classpath) {
            String name = entry.path().toString();
            if (!read.contains(name)) {
                sources.add(new ClasspathSource.Skipped(name));
            }
        }

        return new Reading(census, List.copyOf(sources), null, pruned, inserted);
    }

    /**
     * Vouches for each entry this reading opened: its source row now says the store's rows of it
     * are derived from the bytes the reading hashed.
     *
     * <p>Called by the pass once the gatherers that transcribe the classes have committed, and the
     * order is the point: a record of reading commits with or after the facts it vouches for, never
     * before them. The skip a later reading takes is decided on this stamp alone, so a stamp written
     * ahead of the classes would let that reading leave an entry whose rows were never written.
     */
    public static void vouch(DSLContext dsl, Reading reading) {
        var t = STORE_SOURCE;
        for (var source : reading.sources()) {
            if (source instanceof ClasspathSource.Read read && read.stamp() != null) {
                dsl.update(t).set(t.STAMP, read.stamp())
                    .where(t.SOURCE_NAME.eq(read.sourceName()))
                    .execute();
            }
        }
    }

    /**
     * What the reading produced: the census for the gatherers that walk the whole classpath, and
     * the entries for the ones that need to know which they may write against. The graph is the
     * one the reading was claimed for, which what is written from it records its progress under;
     * {@code null} from {@link #read}, which claims for none. {@code pruned} names the entries
     * opened that lost a class file, the classes read from it going with it by cascade before the
     * code gatherer runs. {@code inserted} names the entries opened whose source row this reading
     * inserted, which hold no row of any relation keyed by them: the code gatherer inserts their
     * slices rather than staging and merging them, once it has seen in its own transaction that no
     * capture beside this one wrote them since.
     */
    public record Reading(ClassfileCensus.Census census, List<ClasspathSource> sources,
                          String graph, List<String> pruned, Set<String> inserted) {

        /** The entries this reading opened, which is the slice every gatherer writing from it prunes. */
        public List<String> read() {
            return sources.stream()
                .filter(ClasspathSource.Read.class::isInstance)
                .map(ClasspathSource::sourceName)
                .toList();
        }
    }

    /**
     * The registry row every classpath row hangs its source on, one per entry read.
     *
     * <p>Its stamp is left unknown, the entry's bytes not yet transcribed: {@link #vouch} writes it
     * once the classes are, so a capture stopped in between leaves an entry the next reading opens
     * rather than one it skips on the word of rows nobody wrote.
     *
     * <p>Inserted where the store holds no row of the entry, and updated where it does, so the
     * insert's own outcome says which rows this reading inserted: a capture of another graph that
     * inserted the row first, committed or not, holds it until its transaction ends, and this
     * reading's insert then counts nothing. Nothing is keyed by an entry whose row was just
     * inserted, so its slices are written by inserting rather than staged and merged
     * ({@link RuleText#merge(DSLContext, org.jooq.Table, List, List, List, Field, Collection, Collection)}).
     *
     * @return the entries whose row this reading inserted, as {@link RuleText#insertable} admits them
     */
    private static Set<String> writeSources(DSLContext dsl, List<ClassfileCensus.EntryAt> entries,
                                            java.util.Map<String, LocalDateTime> newestClasses,
                                            LocalDateTime readAt) {
        if (entries.isEmpty()) {
            return Set.of();
        }
        var t = STORE_SOURCE;
        var rows = new java.util.ArrayList<Object[]>();
        for (var at : entries) {
            rows.add(new Object[] {at.source(), at.kind(), null, modifiedAt(at.source()), readAt,
                isEntry(at) ? newestClasses.get(at.source()) : null});
        }
        int[] counts = dsl.batch(dsl.insertInto(t, t.SOURCE_NAME, t.SOURCE_KIND, t.STAMP, t.MTIME, t.READ_AT,
                    t.NEWEST_CLASS_MODIFIED)
                .values(java.util.Collections.nCopies(6, null))
                .onDuplicateKeyIgnore(),
            rows.toArray(new Object[0][])).execute();
        var inserted = new LinkedHashSet<String>();
        var held = new java.util.ArrayList<Object[]>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (counts[i] > 0) {
                inserted.add((String) row[0]);
            } else {
                held.add(new Object[] {row[2], row[3], row[4], row[5], row[0]});
            }
        }
        if (!held.isEmpty()) {
            dsl.batch(dsl.update(t)
                    .set(t.STAMP, val((String) null, t.STAMP))
                    .set(t.MTIME, val((LocalDateTime) null, t.MTIME))
                    .set(t.READ_AT, val((LocalDateTime) null, t.READ_AT))
                    .set(t.NEWEST_CLASS_MODIFIED, val((LocalDateTime) null, t.NEWEST_CLASS_MODIFIED))
                    .where(t.SOURCE_NAME.eq(val((String) null, t.SOURCE_NAME))),
                held.toArray(new Object[0][])).execute();
        }
        return RuleText.insertable(dsl, inserted);
    }

    /** Whether {@code at} is a directory or a jar, the kinds whose class times a source row states. */
    private static boolean isEntry(ClassfileCensus.EntryAt at) {
        return "DIRECTORY".equals(at.kind()) || "JAR".equals(at.kind());
    }

    /**
     * Each opened entry's newest class time, from the census files under it, which is what
     * {@code store_source.newest_class_modified} states: a time the census could not establish is
     * left out, and an entry with none has no answer.
     */
    private static java.util.Map<String, LocalDateTime> newestClasses(List<ClassfileCensus.ClassAt> classes) {
        var newest = new java.util.HashMap<String, Long>();
        for (var at : classes) {
            if (at.mtimeMillis() >= 0) {
                newest.merge(at.source(), at.mtimeMillis(), Math::max);
            }
        }
        var out = new java.util.HashMap<String, LocalDateTime>();
        newest.forEach((source, millis) -> out.put(source,
            LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZoneId.systemDefault())));
        return out;
    }

    /**
     * This graph's claim on each entry, carrying what it was read from and when.
     *
     * <p>The pair is what lets a later reading leave an entry alone: the stamp says what the bytes
     * were and the instant says when this graph last transcribed them, and a stamp that could not
     * date itself would license a skip against an answer of unknown age.
     */
    private static void claim(DSLContext dsl, String graph, List<String> entries,
                              java.util.Map<String, String> stamps, LocalDateTime readAt) {
        if (entries.isEmpty()) {
            return;
        }
        var m = STORE_GRAPH_SOURCE;
        var rows = entries.stream().collect(Rows.toRowList(
            source -> val(graph, m.GRAPH_NAME),
            source -> val(source, m.SOURCE_NAME),
            source -> val(stamps.get(source), m.STAMP),
            source -> val(readAt, m.READ_AT)));
        BindBatch.execute(dsl, rows, markers ->
            dsl.insertInto(m, m.GRAPH_NAME, m.SOURCE_NAME, m.STAMP, m.READ_AT)
                .values(markers)
                .onDuplicateKeyUpdate()
                .set(m.STAMP, excluded(m.STAMP))
                .set(m.READ_AT, excluded(m.READ_AT)));
    }

    /**
     * The entries whose files are gone.
     *
     * <p>Not the entries this reading did not read: the relation is shared and ungraphed, so
     * absence from one run's classpath says nothing, and only absence from the filesystem says an
     * entry has stopped being one. A source another graph still claims is left for that graph's
     * next capture, which drops its claim and then forgets it; the rows read from a source this
     * does delete go with it, the classpath families cascading from it.
     */
    private static void reclaim(DSLContext dsl, LinkedHashSet<String> read) {
        var t = STORE_SOURCE;
        var vanished = dsl.select(t.SOURCE_NAME).from(t)
            .where(t.SOURCE_KIND.in("JAR", "DIRECTORY"))
            .fetch(t.SOURCE_NAME).stream()
            .filter(name -> !read.contains(name))
            .filter(name -> !Files.exists(Path.of(name)))
            .toList();
        if (!vanished.isEmpty()) {
            dsl.deleteFrom(t).where(t.SOURCE_NAME.in(vanished)).and(SourceClaims.unclaimed()).execute();
        }
    }

    /**
     * The stamp of a classpath entry, on the terms this reading decides by: the stamp the store
     * holds where {@link #vouchedFor} believes it without looking, one computed from the entry
     * otherwise. Null where the entry cannot be stamped, which reads as changed.
     *
     * <p>For a gatherer whose corpus sits in an entry, so that what it last read is compared by the
     * one rule. An entry this reading leaves to others, a {@code TRANSITIVE} one, is stamped on
     * demand rather than read: the store holds no stamp of it, so one is computed.
     */
    public static String entryStamp(DSLContext dsl, ClasspathEntry entry, Observation observation) {
        Held known = held(dsl).get(entry.path().toString());
        if (known != null && vouchedFor(entry, known, observation)) {
            return known.stamp();
        }
        return stampOf(entry);
    }

    /**
     * What the entry is, as something a later reading can compare. Computed only where nothing
     * already vouches for the stamp the store holds, a dev session's watcher being what can.
     *
     * <p>What the workspace builds is stamped by size and modification time, and what a Maven
     * repository holds by its identity. Build output is rewritten by every compile, and a stat pair
     * misses only a rewrite of identical length at the same millisecond, so reading the bytes would
     * buy nothing; a directory is a walk of every file under it by path, length and modification
     * time, so a file added or removed moves it too. A repository jar is the identity the producer
     * read off Maven's checksum sidecar where it could vouch for one, which is a release resolved
     * from a repository, and its bytes hashed otherwise, which is a locally installed jar that can
     * be replaced under its coordinate.
     */
    private static String stampOf(ClasspathEntry entry) {
        Path path = entry.path();
        if (Files.isDirectory(path)) {
            return directoryStamp(path);
        }
        // A module's own jar under its own tree. Not every entry naming a module: an installed copy
        // of one sits in the repository and is that repository's to vouch for.
        if (builtByWorkspace(entry)) {
            return fileStamp(path);
        }
        return entry.suppliedStamp() != null ? entry.suppliedStamp() : SourceStamp.ofFile(path);
    }

    /** One built file by its length and modification time; null where it cannot be read. */
    private static String fileStamp(Path file) {
        try {
            return SourceStamp.of((Files.size(file) + "\u0001"
                + Files.getLastModifiedTime(file).toMillis())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The walk behind a directory's stamp: every file under it by path, length and modification
     * time, read in one attribute call per file and digested in the order the walk meets them. Null
     * where the walk fails, which reads as changed, an entry nothing can look at having nothing to
     * compare.
     *
     * <p>Visit order rather than sorted, because sorting needs every line held first and the stamp
     * only has to move when the tree does. An order that shifted under an unchanged tree would read
     * the entry once more, which is the safe direction; measured over sakila's twelve directories,
     * six thousand files, this walk is a fifth of the sorted one.
     */
    private static String directoryStamp(Path directory) {
        var digest = SourceStamp.streamed();
        try {
            Files.walkFileTree(directory, new java.nio.file.SimpleFileVisitor<>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(
                        Path file, java.nio.file.attribute.BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        digest.update((directory.relativize(file) + "\u0001" + attributes.size()
                            + "\u0001" + attributes.lastModifiedTime().toMillis() + "\n")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
            return digest.stamp();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** When the entry was last written, or null where it cannot be read. */
    private static LocalDateTime modifiedAt(String sourceName) {
        try {
            return LocalDateTime.ofInstant(
                Files.getLastModifiedTime(Path.of(sourceName)).toInstant(),
                ZoneId.systemDefault()).withNano(0);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The value of {@code store_class_file.read_by} for a file the census found walking an entry it
     * opened: this gatherer's subtype of the relation.
     */
    static final String CENSUS = "CENSUS";

    /**
     * The value of {@code store_class_file.read_by} for a file {@link CodeCapture} read by its class
     * name, which the census left out: that gatherer's subtype of the relation.
     */
    static final String NAME = "NAME";

    /** What a class file's stage holds, in its order; its key is the relation's. */
    static final List<Field<?>> CLASS_FILE_COLUMNS = List.of(STORE_CLASS_FILE.SOURCE_NAME,
        STORE_CLASS_FILE.FILE_PATH, STORE_CLASS_FILE.BYTE_SIZE, STORE_CLASS_FILE.MTIME, STORE_CLASS_FILE.READ_BY);

    /**
     * What a class file is matched on: its key and the subtype it was read as, which is never updated
     * in place, so neither owner's merge turns the other's row into its own.
     */
    static final List<Field<?>> CLASS_FILE_IDENTITY = List.of(STORE_CLASS_FILE.SOURCE_NAME,
        STORE_CLASS_FILE.FILE_PATH, STORE_CLASS_FILE.READ_BY);

    /** One class file as a stage row on {@link #CLASS_FILE_COLUMNS}' terms, read as {@code readBy}. */
    static Object[] classFile(ClassfileCensus.ClassAt at, String readBy) {
        return new Object[] {at.source(), at.filePath(), at.byteSize() < 0 ? null : at.byteSize(),
            at.mtimeMillis() < 0 ? null : LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(at.mtimeMillis()), ZoneId.systemDefault()),
            readBy};
    }

    /**
     * One row per class <em>file</em> the reading found, which is not one row per class: a file may
     * declare more than one, and several classes naming one path are one file that was opened once.
     *
     * <p>What is written is what the reading saw of the file, its length and when it was last
     * written, so a later reading can compare without opening it. Which class came out of it is
     * code_class's to say.
     *
     * <p>Staged, then pruned of the census's files under the entries this reading opened that it no
     * longer found, which are the classes a compile removed, and merged, so a file found again
     * unchanged is not written. Scoped to those entries and to the census's subtype: an entry nobody
     * read this time says nothing about its files, and a file the code gatherer read by name is its
     * own to prune. An entry whose source row this reading inserted, among {@code inserted}, holds no
     * file yet, so its files are inserted and neither staged, pruned nor merged.
     *
     * @return the entries the prune took a file of
     */
    private static List<String> classFiles(DSLContext dsl, List<ClassfileCensus.ClassAt> classes,
                                           Collection<String> opened, Set<String> inserted) {
        if (opened.isEmpty()) {
            return List.of();
        }
        var files = new java.util.LinkedHashMap<String, Object[]>();
        for (var at : classes) {
            files.putIfAbsent(at.source() + "\u0000" + at.filePath(), classFile(at, CENSUS));
        }
        var held = opened.stream().filter(source -> !inserted.contains(source)).toList();
        var staged = new java.util.ArrayList<Object[]>();
        var fresh = new java.util.ArrayList<Object[]>();
        for (var row : files.values()) {
            (inserted.contains((String) row[0]) ? fresh : staged).add(row);
        }
        var t = STORE_CLASS_FILE;
        var key = t.getPrimaryKey().getFields();
        List<String> pruned = List.of();
        if (!held.isEmpty()) {
            RuleText.fill(dsl, t, key, CLASS_FILE_COLUMNS, staged);
            Condition slice = t.SOURCE_NAME.in(held).and(t.READ_BY.eq(CENSUS));
            // The entries losing a file, whose classes go with it by cascade: what the code gatherer
            // moves their versions for, since it finds those classes already gone.
            pruned = dsl.selectDistinct(t.SOURCE_NAME).from(t)
                .where(slice)
                .andNotExists(selectOne().from(RuleText.staged(t).as("s"))
                    .where(RuleText.sameRow(CLASS_FILE_IDENTITY, t, "s")))
                .fetch(t.SOURCE_NAME);
            if (!pruned.isEmpty()) {
                RuleText.prune(dsl, t, CLASS_FILE_IDENTITY, slice);
            }
        }
        RuleText.insert(dsl, t, CLASS_FILE_COLUMNS, fresh);
        if (!held.isEmpty()) {
            RuleText.merge(dsl, t, key, CLASS_FILE_IDENTITY, CLASS_FILE_COLUMNS);
        }
        return pruned;
    }
}
