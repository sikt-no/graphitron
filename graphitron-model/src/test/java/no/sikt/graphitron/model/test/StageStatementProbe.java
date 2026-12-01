package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.sink.WriteTimes;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where a small document's capture spends its anchor stages' time, statement by statement: the
 * population warmed, then a few small documents captured into its store of most graphs under graph
 * names of their own, each twice, with every statement's stage, wall time and rows recorded. Inert
 * unless {@value #DOCUMENTS} names the documents, comma-separated:
 *
 * <pre>{@code
 * mvn test -pl graphitron-model -Dtest=StageStatementProbe -Dstage.probe.documents=scenarios/a,scenarios/b
 * }</pre>
 *
 * The captures run twice over: into the main store before the population is warmed, while it holds
 * next to no graphs, and after. With {@value #SAVE} set to a directory, the warmed main store is
 * backed up there; with {@value #FROM} set to such a directory, no warm runs: a fresh copy of the
 * saved store is opened instead, and an empty store beside it takes the few-graphs captures.
 *
 * <p>Writes {@code target/stage-statements/}: per capture every statement in order, and a summary by
 * stage and statement over each document's second capture, empty against full.
 */
@EnabledIfSystemProperty(named = StageStatementProbe.DOCUMENTS, matches = ".+")
class StageStatementProbe {

    static final String DOCUMENTS = "stage.probe.documents";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** One statement as it ran: its capture, stage, text, rows and wall time. */
    record Ran(String capture, String stage, String sql, long rows, double millis) {}

    @Test
    void reportsWhereTheStagesSpend() throws Exception {
        var documents = List.of(System.getProperty(DOCUMENTS).split(","));
        var ran = new ArrayList<Ran>();
        var jooq = CatalogInput.of(TestRunContext.of());
        var out = Path.of("target", "stage-statements");
        Files.createDirectories(out);
        var summary = new StringBuilder();
        String from = System.getProperty(FROM);
        if (from == null) {
            // The same captures into the population's main store twice: before the warm, while it
            // holds next to no graphs, and after, when it holds them all; then the store is saved.
            FACTS.lend(jooq, ClasspathCorpus.entries(), lent -> captureInto(lent.dsl(), lent.directory(),
                lent.graphName(), documents, "empty", ran, jooq, summary));
            long started = System.nanoTime();
            FACTS.warm(FACTS.paths());
            summary.append("warm_ms ").append((System.nanoTime() - started) / 1_000_000).append('\n');
            FACTS.lend(jooq, ClasspathCorpus.entries(), lent -> {
                String save = System.getProperty(SAVE);
                if (save != null) {
                    save(lent.dsl(), Path.of(save), summary);
                }
                return captureInto(lent.dsl(), lent.directory(), lent.graphName(), documents, "full", ran, jooq,
                    summary);
            });
        } else {
            // A saved main store, unpacked fresh, against a store holding none of the population.
            var work = Files.createTempDirectory("stage-probe");
            try (var empty = FactStores.fileBacked(work.resolve("empty"), no.sikt.graphitron.model.boot.StoreUse.POPULATION)) {
                captureInto(empty.dsl(), work.resolve("empty-docs"), "probe", documents, "empty", ran, jooq, summary);
            }
            var home = restore(Path.of(from), work.resolve("full"));
            try (var full = FactStores.fileBacked(home, no.sikt.graphitron.model.boot.StoreUse.POPULATION)) {
                captureInto(full.dsl(), work.resolve("full-docs"), "probe", documents, "full", ran, jooq, summary);
            }
        }
        report(ran, out, summary);
    }

    static final String FROM = "stage.probe.from";
    static final String SAVE = "stage.probe.save";

    /**
     * Saves the store {@code dsl} writes to under {@code dir}: an online backup of its database,
     * consistent while the caller holds the store, and the stamped directory it sits in under its home.
     */
    private static void save(org.jooq.DSLContext dsl, Path dir, StringBuilder summary) {
        try {
            Files.createDirectories(dir);
            String path = String.valueOf(dsl.fetchValue("SELECT DATABASE_PATH()"));
            dsl.execute("CHECKPOINT SYNC");
            dsl.execute("BACKUP TO '" + dir.resolve("main.zip") + "'");
            var database = Path.of(path);
            Files.writeString(dir.resolve("layout.txt"), database.getParent().getFileName() + "\n"
                + database.getFileName() + "\n"
                + "xmx_mb " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + "\n"
                + "populationCacheSize " + System.getProperty("graphitron.populationCacheSize", "default") + "\n");
            // The live set after the warm: the class histogram forces a full collection first.
            Object histogram = java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
                "gcClassHistogram", new Object[] {null}, new String[] {String[].class.getName()});
            Files.writeString(dir.resolve("histogram-after-warm.txt"), String.valueOf(histogram));
            summary.append("saved ").append(path).append(" to ").append(dir).append('\n');
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (javax.management.JMException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A fresh copy of the store saved under {@code saved}, unpacked into a home at {@code home}. */
    private static Path restore(Path saved, Path home) throws java.io.IOException {
        var layout = Files.readAllLines(saved.resolve("layout.txt"));
        var stamp = home.resolve(layout.get(0));
        Files.createDirectories(stamp);
        try (var zip = new java.util.zip.ZipInputStream(Files.newInputStream(saved.resolve("main.zip")))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                var target = stamp.resolve(Path.of(entry.getName()).getFileName());
                Files.copy(zip, target);
            }
        }
        return home;
    }

    /** {@code documents} captured into the store {@code base} writes to, each twice, every statement recorded. */
    private static Object captureInto(org.jooq.DSLContext base, Path directory, String graphPrefix,
                                      List<String> documents, String phase, List<Ran> ran, CatalogInput jooq,
                                      StringBuilder summary) {
        var current = new String[1];
        int graphs = ((Number) base.fetchValue("SELECT COUNT(*) FROM store_graph")).intValue();
        summary.append(phase).append(" store graphs ").append(graphs).append('\n');
        var times = writeTimes(base);
        var dsl = base.configuration().deriveAppending(new ExecuteListener() {
            @Override
            public void executeStart(ExecuteContext ctx) {
                ctx.data("probe.start", System.nanoTime());
                ctx.data("probe.rows", 0L);
            }

            @Override
            public void recordEnd(ExecuteContext ctx) {
                ctx.data("probe.rows", (Long) ctx.data("probe.rows") + 1);
            }

            @Override
            public void executeEnd(ExecuteContext ctx) {
                Object start = ctx.data("probe.start");
                if (start == null || current[0] == null) {
                    return;
                }
                long rows = ctx.rows() >= 0 ? ctx.rows() : (Long) ctx.data("probe.rows");
                ran.add(new Ran(current[0], stageOf(times), String.valueOf(ctx.sql()), rows,
                    (System.nanoTime() - (Long) start) / 1e6));
            }
        }).dsl();
        int n = 0;
        for (var document : documents) {
            for (int round = 1; round <= 2; round++) {
                String graph = graphPrefix + "." + phase + "." + (++n);
                current[0] = phase + " " + document + "#" + round;
                long t0 = System.nanoTime();
                CapturedStore.captureDocument(dsl, directory.resolve("d" + n), document, graph, jooq,
                    ClasspathCorpus.entries());
                summary.append("capture ").append(current[0]).append(' ')
                    .append((System.nanoTime() - t0) / 1_000_000).append(" ms\n");
                current[0] = null;
            }
        }
        return null;
    }

    private static void report(List<Ran> ran, Path out, StringBuilder summary) throws java.io.IOException {
        // Every statement of every capture, in order.
        var all = new StringBuilder();
        for (var r : ran) {
            all.append(r.capture()).append('\t').append(r.stage()).append('\t')
                .append(String.format("%.3f", r.millis())).append('\t').append(r.rows()).append('\t')
                .append(r.sql().replaceAll("\\s+", " ")).append('\n');
        }
        Files.writeString(out.resolve("statements.tsv"), all);
        // By stage, then by statement, over the second capture of each document.
        // Per stage and per statement, over each document's second capture: empty store, full store.
        var byStage = new LinkedHashMap<String, double[]>(); // empty ms, full ms, statements
        var byStatement = new LinkedHashMap<String, double[]>(); // empty ms, full ms, full rows, runs, full zero-row ms
        for (var r : ran) {
            if (!r.capture().endsWith("#2")) {
                continue;
            }
            int phase = r.capture().startsWith("empty ") ? 0 : 1;
            String stage = r.stage() == null ? "(no stage)" : r.stage();
            var s = byStage.computeIfAbsent(stage, k -> new double[3]);
            s[phase] += r.millis();
            if (phase == 1) {
                s[2]++;
            }
            var t = byStatement.computeIfAbsent(stage + "\t" + key(r.sql()), k -> new double[5]);
            t[phase] += r.millis();
            if (phase == 1) {
                t[2] += r.rows();
                t[3]++;
                if (r.rows() == 0) {
                    t[4] += r.millis();
                }
            }
        }
        summary.append("\nstage empty_ms full_ms full_statements (second captures, summed over documents)\n");
        byStage.entrySet().stream().sorted(Comparator.comparingDouble(e -> -e.getValue()[1]))
            .forEach(e -> summary.append(String.format("%-36s %9.1f %9.1f %6.0f%n", e.getKey(),
                e.getValue()[0], e.getValue()[1], e.getValue()[2])));
        summary.append("\nempty_ms full_ms full_rows runs zero_row_full_ms  stage statement\n");
        byStatement.entrySet().stream().sorted(Comparator.comparingDouble(e -> -e.getValue()[1])).limit(500)
            .forEach(e -> summary.append(String.format("%9.2f %9.2f %8.0f %4.0f %9.2f  %s%n", e.getValue()[0],
                e.getValue()[1], e.getValue()[2], e.getValue()[3], e.getValue()[4], e.getKey())));
        Files.writeString(out.resolve("summary.txt"), summary);
        System.out.println("STAGE-PROBE\n" + summary.substring(0, Math.min(summary.length(), 4000)));
    }

    /** A statement's text cut to what tells it apart: its first 160 characters, spaces folded. */
    private static String key(String sql) {
        String flat = sql.replaceAll("\\s+", " ");
        return flat.substring(0, Math.min(160, flat.length()));
    }

    private static WriteTimes writeTimes(org.jooq.DSLContext dsl) {
        for (var provider : dsl.configuration().executeListenerProviders()) {
            if (provider.provide() instanceof WriteTimes times) {
                return times;
            }
        }
        return null;
    }

    private static String stageOf(WriteTimes times) {
        if (times == null) {
            return null;
        }
        try {
            Field f = WriteTimes.class.getDeclaredField("stage");
            f.setAccessible(true);
            return (String) f.get(times);
        } catch (ReflectiveOperationException e) {
            return "?";
        }
    }
}
