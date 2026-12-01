package no.sikt.graphitron.model.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;

/**
 * What warming the whole population costs, and where: the warm's wall time, then every store's
 * store_graph_write summed by table over every graph's latest capture, the time each table took to
 * write, its rule evaluated inside the write, the rows and the statements. Inert unless
 * {@value #LABEL} names the run:
 *
 * <pre>{@code
 * mvn test -pl graphitron-model -Dtest=WarmCostProbe -Dwarm.label=twins-1 -Dgraphitron.populationCacheSize=64
 * }</pre>
 *
 * Writes {@code target/warm-cost/<label>.txt}.
 */
@EnabledIfSystemProperty(named = WarmCostProbe.LABEL, matches = ".+")
class WarmCostProbe {

    static final String LABEL = "warm.label";

    @Test
    void reportsWhatTheWarmCosts() throws Exception {
        long started = System.nanoTime();
        long[] warmed = {0};
        var byTable = new TreeMap<String, long[]>(); // ms, rows, statements, prepare ms
        var byGatherer = new TreeMap<String, long[]>(); // progress ms, read ms, rows read
        FactGraphs.eachCaptureStatement((dsl, statements) -> {
            if (warmed[0] == 0) {
                warmed[0] = (System.nanoTime() - started) / 1_000_000;
            }
            for (var row : dsl.fetch("SELECT gatherer_name, SUM(time_spent_ms) FROM store_graph_progress"
                    + " GROUP BY gatherer_name")) {
                byGatherer.computeIfAbsent(row.get(0, String.class), g -> new long[3])[0]
                    += row.get(1, Long.class) == null ? 0 : row.get(1, Long.class);
            }
            for (var row : dsl.fetch("SELECT gatherer_name, SUM(time_spent_ms), SUM(rows_read) FROM store_graph_read"
                    + " GROUP BY gatherer_name")) {
                var sums = byGatherer.computeIfAbsent(row.get(0, String.class), g -> new long[3]);
                sums[1] += row.get(1, Long.class);
                sums[2] += row.get(2, Long.class);
            }
            for (var row : dsl.fetch("SELECT table_name, SUM(time_spent_ms), SUM(rows_written),"
                    + " SUM(statements), SUM(prepare_ms) FROM store_graph_write GROUP BY table_name")) {
                var sums = byTable.computeIfAbsent(row.get(0, String.class), t -> new long[4]);
                for (int i = 0; i < 4; i++) {
                    sums[i] += row.get(i + 1, Long.class);
                }
            }
        });
        var report = new StringBuilder();
        report.append("label ").append(System.getProperty(LABEL)).append('\n');
        report.append("populationCacheSize ")
            .append(System.getProperty("graphitron.populationCacheSize", "default")).append('\n');
        report.append("warm_ms ").append(warmed[0]).append('\n');
        report.append("stores ").append(FactGraphs.boots()).append('\n');
        long total = byTable.values().stream().mapToLong(s -> s[0]).sum();
        report.append("write_ms_total ").append(total).append('\n');
        report.append("\ngatherer progress_ms read_ms rows_read\n");
        byGatherer.forEach((gatherer, g) -> report.append(gatherer).append(' ').append(g[0]).append(' ')
            .append(g[1]).append(' ').append(g[2]).append('\n'));
        report.append("\ntable ms rows statements prepare_ms\n");
        byTable.forEach((table, s) -> report.append(table).append(' ').append(s[0]).append(' ')
            .append(s[1]).append(' ').append(s[2]).append(' ').append(s[3]).append('\n'));
        var out = Path.of("target", "warm-cost");
        Files.createDirectories(out);
        Files.writeString(out.resolve(System.getProperty(LABEL) + ".txt"), report.toString());
        System.out.println("WARM-COST\n" + report.substring(0, report.indexOf("\ntable ms")));
    }
}
