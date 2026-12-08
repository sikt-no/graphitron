package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.sources.SourceClaims;
import no.sikt.graphitron.model.sink.Progress;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.SchemaError;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import org.jooq.Condition;
import org.jooq.DSLContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE_INPUT;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;

/**
 * The gatherer that reads the SDL corpus: it parses each configured document once and owns the
 * store's record of what was read.
 *
 * <p>Sole writer of the {@code SCHEMA_FILE} rows of {@code store_source} and of this graph's
 * schema-file claim. Every gatherer below it is handed the documents rather than the
 * configuration, so the corpus is read once and which files a run met has one answer.
 *
 * <p>Every source is in the list whether or not it parsed, which is what lets the gatherers below
 * sweep it: a file that stopped parsing writes nothing, so its stale rows go only if the writers
 * are told it was read at all. The parse failure travels with it, the problem relation having one
 * writer and that writer being below this one.
 *
 * <p>What changed is compared on {@link SourceStamp}'s content hash, so a file rewritten with
 * identical bytes is unchanged and one saved within a clock tick is not missed. Compared against
 * the claim rather than against {@code store_source}, which is store-global and cannot say whether
 * this graph holds rows derived from those bytes.
 *
 * <p>A source row goes when its file no longer exists and no graph claims it, not when this reading
 * did not read it: the relation is shared by every kind and is not partitioned by graph. A claim
 * this graph no longer holds is dropped first; a source another graph still claims is left for that
 * graph's next capture to let go of.
 */
public final class GraphQLSourceCapture {

    private GraphQLSourceCapture() {}

    /**
     * One source this reading is accountable for, and what the graph's store owes it.
     *
     * <p>Exhaustive, so a case nobody thought about cannot be the silent one. The rule they serve:
     * a gatherer brings the {@code (graph, source)} scope into line with what the document states.
     * {@link Changed} states a registry. {@link Dropped} states nothing, so the scope is emptied,
     * which is the same write over an empty registry. A source that will not parse is none of them:
     * the reading stops before it claims anything. {@link Unchanged}
     * already states what the scope holds, and sweeping a scope this reading did not mark would
     * delete exactly the rows the skip meant to keep.
     *
     * <p>A source the graph read last time is here even when the configuration no longer names it,
     * because a document that has stopped saying anything has to be told to the writers to be
     * swept.
     */
    public sealed interface SourceDocument {

        /** The source this is about, named as the store names it. */
        String sourceName();

        /**
         * A source that states something: it parsed, and {@link #registry()} is what it said.
         *
         * <p>Worth a type because it is the predicate the rule above is written in, and because a
         * caller that composes the corpus rather than transcribing it, the schema assembly being
         * the one, wants every registry and does not care which of the two arms carried it.
         */
        sealed interface Stated extends SourceDocument {

            /** What the parser made of this source. */
            TypeDefinitionRegistry registry();
        }

        /**
         * A source whose bytes differ from the ones this graph's rows were derived from, which
         * includes a source this graph has never read.
         *
         * <p>{@code stamp} is what the bytes hashed to, or null where they could not be hashed:
         * what {@link #vouch} writes on the claim once the transcription has committed.
         */
        record Changed(String sourceName, TypeDefinitionRegistry registry, String stamp)
            implements Stated {}

        /**
         * A source whose bytes are the ones this graph's rows were already derived from.
         *
         * <p>Per graph, not per source: the same file read by two graphs is unchanged for whichever
         * of them last transcribed these bytes and changed for the other, so the comparison is
         * against {@code store_graph_source}'s stamp rather than the shared one on
         * {@code store_source}.
         *
         * <p>{@code moved} says its modification time is not the one the store last recorded. The
         * merge order ranks documents oldest first, so a file whose time moved can change which
         * declaration of a name wins without a byte changing. The time is the shared one on
         * {@code store_source}, so a file two graphs read can have its move recorded by the other.
         */
        record Unchanged(String sourceName, TypeDefinitionRegistry registry, boolean moved)
            implements Stated {}

        /**
         * A source this graph read last time and does not read now: the file is gone, or the
         * configuration has stopped naming it.
         *
         * <p>One arm for both because they are one fact to every writer, the document being out of
         * the corpus either way. Only the reclamation below tells them apart, a file still on disk
         * being a source another graph may hold.
         */
        record Dropped(String sourceName) implements SourceDocument {}

        /**
         * A specification's document: the scalars and directives every schema has, declared
         * where the specification declares them, and the definitions a schema is given by the
         * library or the generator rather than by its documents, {@code @link} and
         * {@code @nodeType}; {@link SchemaLoader#SPECIFICATION_SOURCE_NAMES} names them.
         *
         * <p>Transcribed like a {@link Changed} source, so a built-in has entries, a position and a
         * declaration the anchors rank like any other. Not {@link Stated}, because the schema is
         * not composed from it: the engine supplies the built-ins itself, federation-jvm supplies
         * {@code @link}, the emitted registry adds {@code @nodeType} where it applies it, and a
         * corpus redeclaring one would otherwise meet a second declaration no author wrote.
         */
        record Specification(String sourceName, TypeDefinitionRegistry registry, String stamp)
            implements SourceDocument {}

        /**
         * A specification's document, holding the bytes this graph's rows were already derived
         * from: the bundled resource is stamped like a file, so it is transcribed once per build of
         * this module rather than on every reading.
         */
        record UnchangedSpecification(String sourceName) implements SourceDocument {}
    }

    /**
     * One reading of the corpus: the documents, and the inputs the recipe expanded to on the way.
     *
     * <p>The inputs ride along because they carry what the documents cannot: the tag and the
     * description note each source is configured with, which the assembly composes the corpus
     * under. One expansion of the recipe produces both halves, so nothing below re-expands it and
     * no second reading of which inputs the corpus has can disagree with this one.
     *
     * <p>A list in recipe order rather than one input per document. The attribution's one refusal
     * is a source two inputs claim, which a per-document input cannot state once the read has kept
     * one document per file, and the bundled directive vocabulary is a document no input names.
     *
     * @param documents every source this reading is accountable for, oldest file first
     * @param inputs    the recipe's matches in recipe order, the list a
     *                  {@link no.sikt.graphitron.model.config.RunContext} built from the same
     *                  recipe would hold
     * @param failures  what the parser said about each source that would not parse; a reading that
     *                  met any stops there, holding no document, and the capture throws with them
     * @param refusals  what each source refused of itself, a document declaring one thing twice,
     *                  which its own registry has already dropped, so the merge of the documents
     *                  never meets it and only this list says it happened
     */
    public record CorpusReading(List<SourceDocument> documents, List<SchemaInput> inputs,
                                List<SchemaLoader.SyntaxFailure> failures,
                                List<SchemaError> refusals) {
        public CorpusReading {
            documents = List.copyOf(documents);
            inputs = List.copyOf(inputs);
            failures = List.copyOf(failures);
            refusals = List.copyOf(refusals);
        }
    }

    /**
     * Reads {@code graph}'s configured documents and records what was read, oldest file first.
     *
     * <p>The order is the contract, not an accident of the directory walk: a gatherer reducing
     * these into one registry settles a collision in favour of the older declaration. A source
     * that would not parse holds its own file's place, being a file with a modification time
     * either way. Bound by a test, nothing else noticing if it changed.
     *
     * <p>The instant is the reading's: the rows this writes carry it and the sweeps tell readings
     * apart by it.
     *
     * <p>A source that will not parse ends the reading at the parse: its problems are written and
     * nothing is claimed or stamped, so the store keeps the last clean reading whole and the next
     * reading meets every changed file as changed. Claiming the files that did parse would stamp
     * them transcribed ahead of a transcription the capture is about to skip.
     */
    public static CorpusReading capture(DSLContext dsl, GraphIdentity graph,
                                        SubjectConfig config, LocalDateTime readAt) {
        return capture(dsl, graph, readAt, parse(graph, config));
    }

    /**
     * {@link #capture(DSLContext, GraphIdentity, SubjectConfig, LocalDateTime)} over a parse the
     * caller already took, which is how a capture refuses a schema that will not parse before any
     * gatherer has written: it parses first and hands the parse on.
     */
    public static CorpusReading capture(DSLContext dsl, GraphIdentity graph, LocalDateTime readAt,
                                        Parsed parsed) {
        Progress.started(dsl, graph.name(), GATHERER);
        var read = dsl.transactionResult(tx -> gather(tx.dsl(), graph, parsed, readAt));
        Progress.completed(dsl, graph.name(), GATHERER);
        return read;
    }

    /**
     * Writes why {@code graph}'s documents would not parse, the reading's parse problems and nothing
     * else, for a capture that stops at the parse before any gatherer has written.
     */
    public static void writeParseProblems(DSLContext dsl, String graph,
                                          List<SchemaLoader.SyntaxFailure> failures, LocalDateTime readAt) {
        GraphQLSchemaProblems.writeParsed(dsl, graph, failures);
    }

    /**
     * What {@code graph}'s configured documents parse to, read and parsed with nothing written: the
     * recipe's inputs in recipe order and the parse of each file they match.
     */
    public static Parsed parse(GraphIdentity graph, SubjectConfig config) {
        var inputs = config.schemaInputs(graph.baseDir());
        return new Parsed(inputs, SchemaLoader.parsePerSource(inputs.stream()
            .map(SchemaInput::source)
            .filter(SchemaSource.File.class::isInstance)
            .map(SchemaSource.File.class::cast)
            .toList()));
    }

    /**
     * A graph's documents parsed and not yet read into the store.
     *
     * @param inputs the recipe's matches in recipe order
     * @param parse  what the parser made of each file, and what it could not parse
     */
    public record Parsed(List<SchemaInput> inputs, SchemaLoader.PerSourceParse parse) {
        public Parsed {
            inputs = List.copyOf(inputs);
        }

        /** What the parser said about each source that would not parse. */
        public List<SchemaLoader.SyntaxFailure> failures() {
            return parse.failures();
        }
    }

    /** This gatherer's row in {@code store_graph_progress}. */
    private static final String GATHERER = "graphql-source";

    private static CorpusReading gather(DSLContext dsl, GraphIdentity graph, Parsed parsed,
                                        LocalDateTime readAt) {
        // Read before anything is written, the question being what this graph's rows were derived
        // from rather than what this reading is about to say they were.
        var held = heldStamps(dsl, graph.name());
        var inputs = parsed.inputs();
        var parse = parsed.parse();
        if (!parse.failures().isEmpty()) {
            GraphQLSchemaProblems.writeParsed(dsl, graph.name(), parse.failures());
            return new CorpusReading(List.of(), inputs, parse.failures(), List.of());
        }
        var documents = new ArrayList<SourceDocument>();
        for (var source : parse.perSource()) {
            documents.add(read(dsl, graph.name(), source.sourceName(), source.registry(), held, readAt));
        }
        var configured = new LinkedHashSet<String>();
        documents.forEach(document -> configured.add(document.sourceName()));
        // The specification documents are claimed like files, so they are among the held sources
        // and are not ones this graph dropped.
        configured.addAll(SchemaLoader.SPECIFICATION_SOURCE_NAMES);
        for (String name : held.keySet()) {
            if (!configured.contains(name)) {
                documents.add(new SourceDocument.Dropped(name));
            }
        }
        for (String specification : SchemaLoader.SPECIFICATION_SOURCE_NAMES) {
            documents.add(readSpecification(dsl, graph.name(), specification, held, readAt));
        }
        dropMembership(dsl, graph.name(), configured);
        writeInputs(dsl, graph.name(), inputs, configured);
        GraphQLSchemaProblems.writeParsed(dsl, graph.name(), parse.failures());
        documents.sort(OLDEST_FIRST);
        // A source's own refusals stay on its reading, its registry having already dropped the repeat.
        var refusals = parse.perSource().stream()
            .flatMap(source -> source.registryErrors().stream())
            .toList();
        return new CorpusReading(documents, inputs, parse.failures(), refusals);
    }

    /**
     * What each of this graph's schema files was last transcribed from, by source name.
     *
     * <p>Scoped to the kind this gatherer owns: the classpath and the catalog have memberships in
     * the same relation, and a reading of the SDL corpus has nothing to say about either.
     */
    private static Map<String, String> heldStamps(DSLContext dsl, String graph) {
        var m = STORE_GRAPH_SOURCE;
        var s = STORE_SOURCE;
        return dsl.select(m.SOURCE_NAME, m.STAMP)
            .from(m).join(s).on(s.SOURCE_NAME.eq(m.SOURCE_NAME))
            .where(m.GRAPH_NAME.eq(graph))
            .and(s.SOURCE_KIND.eq("SCHEMA_FILE"))
            .fetchMap(m.SOURCE_NAME, m.STAMP);
    }

    /**
     * The order the list comes back in: by modification time, then by name where two files share
     * one. A source whose time could not be read sorts first; the bundled documents never do,
     * {@link #modifiedAt} giving each the instant that places it.
     */
    private static final Comparator<SourceDocument> OLDEST_FIRST =
        Comparator.<SourceDocument, LocalDateTime>comparing(
                document -> modifiedAt(document.sourceName()),
                Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(SourceDocument::sourceName);

    /**
     * One source's row, and what this reading found there. The stamp is read back before it is
     * written, the comparison being against what the store last held rather than against what this
     * statement is about to put in it.
     */
    private static SourceDocument read(DSLContext dsl, String graph, String sourceName,
                                       TypeDefinitionRegistry registry,
                                       Map<String, String> held, LocalDateTime readAt) {
        String stamp = stampOf(sourceName);
        // Read before it is recorded, the question being whether this reading's time differs.
        var recorded = dsl.select(STORE_SOURCE.MTIME).from(STORE_SOURCE)
            .where(STORE_SOURCE.SOURCE_NAME.eq(sourceName))
            .fetchOne(STORE_SOURCE.MTIME);
        recordSource(dsl, sourceName, stamp);
        // Unknown counts as changed: a source this graph has not transcribed, or one whose bytes
        // could not be hashed, is not one this reading may skip on the strength of a comparison.
        if (stamp != null && stamp.equals(held.get(sourceName))) {
            // The claim stands untouched, rows and all. Restamping it here would date a
            // transcription this reading is about to decide not to perform.
            return new SourceDocument.Unchanged(sourceName, registry,
                !java.util.Objects.equals(recorded, modifiedAt(sourceName)));
        }
        claimMembership(dsl, graph, sourceName, readAt);
        return new SourceDocument.Changed(sourceName, registry, stamp);
    }

    /**
     * A source's stamp: a file's bytes, and for the bundled directive vocabulary, which is offered
     * as a source but is no file, the bytes this module ships, so it is transcribed once per build
     * of this module rather than on every reading.
     */
    private static String stampOf(String sourceName) {
        if (SchemaLoader.DIRECTIVES_SOURCE_NAME.equals(sourceName)) {
            return SourceStamp.of(SchemaLoader.directivesSdl()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return SourceStamp.ofFile(Path.of(sourceName));
    }

    /**
     * One specification document, recorded and claimed on the terms a file gets: it has no file,
     * but its bundled bytes are stamped like one, so a graph that already transcribed them is left
     * alone and the document is parsed only where it has to be transcribed.
     */
    private static SourceDocument readSpecification(DSLContext dsl, String graph, String sourceName,
                                                    Map<String, String> held,
                                                    LocalDateTime readAt) {
        String stamp = SourceStamp.of(SchemaLoader.specificationBytes(sourceName));
        recordSource(dsl, sourceName, stamp);
        if (stamp.equals(held.get(sourceName))) {
            return new SourceDocument.UnchangedSpecification(sourceName);
        }
        claimMembership(dsl, graph, sourceName, readAt);
        return new SourceDocument.Specification(sourceName, SchemaLoader.parseSpecification(sourceName),
            stamp);
    }

    /**
     * One source's row in the shared relation, written only where something it says changed: the
     * row is every graph's that reads the file, so a reading that finds it as it was leaves it alone.
     */
    private static void recordSource(DSLContext dsl, String sourceName, String stamp) {
        var t = STORE_SOURCE;
        var mtime = modifiedAt(sourceName);
        // Read before written: a statement that writes the row holds it for the rest of the
        // capture's transaction, even an insert that finds it there; a read holds nothing.
        var held = dsl.select(t.STAMP, t.MTIME).from(t).where(t.SOURCE_NAME.eq(sourceName)).fetchOne();
        if (held == null) {
            dsl.insertInto(t, t.SOURCE_NAME, t.SOURCE_KIND, t.STAMP, t.MTIME)
                .values(sourceName, "SCHEMA_FILE", stamp, mtime)
                .onDuplicateKeyIgnore()
                .execute();
        } else if (!java.util.Objects.equals(held.value1(), stamp) || !java.util.Objects.equals(held.value2(), mtime)) {
            dsl.update(t)
                .set(t.STAMP, stamp)
                .set(t.MTIME, mtime)
                .where(t.SOURCE_NAME.eq(sourceName))
                .execute();
        }
    }

    /**
     * This graph's claim on one source it is about to transcribe, dated by this reading and vouching
     * for no bytes yet.
     *
     * <p>The stamp is the graph's rather than the file's: {@code store_source} holds what the file
     * last hashed to for whoever read it, and only the claim answers whether this graph's scope is
     * current. It is left unknown here and written by {@link #vouch} once the gatherers that
     * transcribe the source have committed, so a reading stopped between the two leaves a claim
     * nothing may skip on: unknown counts as changed, and the next reading transcribes it again.
     */
    private static void claimMembership(DSLContext dsl, String graph, String sourceName,
                                        LocalDateTime readAt) {
        var m = STORE_GRAPH_SOURCE;
        dsl.insertInto(m, m.GRAPH_NAME, m.SOURCE_NAME, m.STAMP, m.READ_AT)
            .values(graph, sourceName, null, readAt)
            .onDuplicateKeyUpdate()
            .setNull(m.STAMP)
            .set(m.READ_AT, readAt)
            .execute();
    }

    /**
     * Vouches for each source this reading transcribed: its claim now says this graph's rows are
     * derived from the bytes the reading hashed.
     *
     * <p>Called by the pass rather than by {@link #capture}, and the order is the point: it runs once
     * the last gatherer that transcribes a source one document at a time has committed. A record of
     * reading commits with or after the facts it vouches for, never before them, or a reading stopped
     * in between leaves a stamp vouching for rows nobody wrote and every later reading skips the
     * source on its word.
     */
    public static void vouch(DSLContext dsl, String graph, List<SourceDocument> documents) {
        var m = STORE_GRAPH_SOURCE;
        for (var document : documents) {
            String stamp = switch (document) {
                case SourceDocument.Changed changed -> changed.stamp();
                case SourceDocument.Specification specification -> specification.stamp();
                case SourceDocument.Unchanged _, SourceDocument.UnchangedSpecification _,
                     SourceDocument.Dropped _ -> null;
            };
            if (stamp != null) {
                dsl.update(m).set(m.STAMP, stamp)
                    .where(m.GRAPH_NAME.eq(graph))
                    .and(m.SOURCE_NAME.eq(document.sourceName()))
                    .execute();
            }
        }
    }

    /**
     * The memberships this graph has stopped holding.
     *
     * <p>Deleted rather than cleared and rewritten, the row carrying a stamp: clearing would throw
     * away what this graph last transcribed and make every source look new next reading. Scoped to
     * the kind this gatherer owns. Dropping the claim first is also what lets the reclamation below
     * forget a vanished file this graph was the last to read; one another graph still claims is
     * skipped, and goes once that graph's own capture drops its claim.
     */
    private static void dropMembership(DSLContext dsl, String graph, Set<String> configured) {
        var m = STORE_GRAPH_SOURCE;
        var s = STORE_SOURCE;
        Condition scope = m.GRAPH_NAME.eq(graph)
            .and(m.SOURCE_NAME.in(dsl.select(s.SOURCE_NAME).from(s)
                .where(s.SOURCE_KIND.eq("SCHEMA_FILE"))));
        if (!configured.isEmpty()) {
            scope = scope.and(m.SOURCE_NAME.notIn(configured));
        }
        dsl.deleteFrom(m).where(scope).execute();
    }

    /**
     * Makes {@code graph}'s {@code store_graph_source_input} rows be what each claimed file's recipe
     * entry configures for it: staged, the graph's rows the stage lacks deleted, which are the files
     * the recipe stopped matching, and the stage merged in, a row written only where it changed.
     *
     * <p>Every reading stages every match, the unchanged files included: a tag is configuration
     * rather than something the bytes say, so a file whose bytes stood still can still have changed
     * entry.
     */
    private static void writeInputs(DSLContext dsl, String graph, List<SchemaInput> inputs,
                                    Set<String> claimed) {
        var t = STORE_GRAPH_SOURCE_INPUT;
        List<org.jooq.Field<?>> key = List.of(t.GRAPH_NAME, t.SOURCE_NAME);
        List<org.jooq.Field<?>> columns = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TAG, t.DESCRIPTION_NOTE);
        var rows = new java.util.LinkedHashMap<String, Object[]>();
        for (var input : inputs) {
            if (claimed.contains(input.sourceName())) {
                rows.put(input.sourceName(), new Object[] {graph, input.sourceName(),
                    input.tag().orElse(null), input.descriptionNote().orElse(null)});
            }
        }
        no.sikt.graphitron.model.rules.RuleText.fill(dsl, t, key, columns, new ArrayList<>(rows.values()));
        no.sikt.graphitron.model.rules.RuleText.prune(dsl, t, key, org.jooq.impl.DSL.noCondition(), graph);
        no.sikt.graphitron.model.rules.RuleText.merge(dsl, t, key, key, columns, graph);
    }

    /**
     * The sources whose files are gone, forgotten once the gatherers have swept what they said.
     *
     * <p>Called by the pass rather than by {@link #capture}, and the order is the point: a dropped
     * source is still named in the list the gatherers walk, so reclaiming first would cut the
     * provenance out from under rows that had not yet been told to go.
     *
     * <p>Not the sources this reading did not read. The relation is shared and ungraphed, so only
     * absence from the filesystem says a schema file has stopped being one; the bundled
     * documents are sources with a row and no file, and a rule reading the filesystem alone would
     * reclaim them every run.
     *
     * <p>Nor a source another graph still claims: that graph holds rows read from it, and only its
     * own next capture may let go of them. The source is left, and that capture's reclaim forgets
     * it.
     */
    public static void reclaim(DSLContext dsl, List<SourceDocument> documents) {
        var t = STORE_SOURCE;
        var wasRead = new LinkedHashSet<String>();
        for (var document : documents) {
            if (!(document instanceof SourceDocument.Dropped)) {
                wasRead.add(document.sourceName());
            }
        }
        var vanished = dsl.select(t.SOURCE_NAME).from(t)
            .where(t.SOURCE_KIND.eq("SCHEMA_FILE"))
            .fetch(t.SOURCE_NAME).stream()
            .filter(name -> !wasRead.contains(name))
            .filter(name -> !Files.exists(Path.of(name)))
            .toList();
        if (!vanished.isEmpty()) {
            dsl.deleteFrom(t).where(t.SOURCE_NAME.in(vanished)).and(SourceClaims.unclaimed()).execute();
        }
    }

    /**
     * Where the bundled directive vocabulary sorts: before every file, so it wins any name it
     * shares with an authored document, as it did while the reader offered it first.
     */
    public static final LocalDateTime BEFORE_EVERY_FILE = LocalDateTime.of(1, 1, 1, 0, 0);

    /**
     * Where the specification documents sort: after every file, so any declaration an author
     * writes of a name it declares wins, and the result is the same on every reading.
     */
    public static final LocalDateTime AFTER_EVERY_FILE = LocalDateTime.of(9999, 12, 31, 0, 0);

    /**
     * When the file was last written, or null where that cannot be read. The bundled documents
     * are no file, and each carries the instant that places it at its end of the order, so a rank
     * reads one column.
     */
    private static LocalDateTime modifiedAt(String sourceName) {
        if (SchemaLoader.DIRECTIVES_SOURCE_NAME.equals(sourceName)) {
            return BEFORE_EVERY_FILE;
        }
        if (SchemaLoader.SPECIFICATION_SOURCE_NAMES.contains(sourceName)) {
            return AFTER_EVERY_FILE;
        }
        try {
            return LocalDateTime.ofInstant(
                Files.getLastModifiedTime(Path.of(sourceName)).toInstant(),
                ZoneId.systemDefault()).withNano(0);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
