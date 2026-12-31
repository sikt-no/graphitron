package no.sikt.graphitron.mcp;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import no.sikt.graphitron.model.boot.StoreAnswer;
import no.sikt.graphitron.model.boot.StoreQueryReader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code store.query} tool: one SQL query of the agent's own against the fact store, answered
 * with its rows. For the question none of the other tools asks, with nothing to turn on.
 *
 * <p>What may run is {@link StoreQueryReader}'s to say. This maps its answer onto the wire and
 * bounds it twice, by rows and by characters, a few of the store's longer texts outweighing many
 * of its keys.
 */
final class StoreQueryTool {

    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 1000;

    /** Characters of values an answer holds, past which its rows are cut. */
    static final int MAX_CHARACTERS = 100_000;

    private static final String NAME = "store.query";

    private StoreQueryTool() {}

    static McpServerFeatures.SyncToolSpecification specification(ToolStore stores) {
        var tool = McpSchema.Tool.builder(NAME, Map.of(
                "type", "object",
                "properties", Map.of(
                    "sql", Map.of("type", "string",
                        "description", "One SQL statement that reads, in H2's dialect."),
                    "limit", Map.of("type", "integer",
                        "description", "Most rows to return, " + DEFAULT_LIMIT + " by default and "
                            + MAX_LIMIT + " at most.")),
                "required", List.of("sql")))
            .title("Query the fact store in SQL")
            .description("Runs one SQL statement that reads against the fact store every other tool "
                + "answers from, for a question none of them asks, and returns columns and rows, each "
                + "row's values in column order. Start in information_schema: tables and columns carry "
                + "each relation's and each column's meaning in remarks, and identifiers there are "
                + "upper-case, as in SELECT table_name, remarks FROM information_schema.tables WHERE "
                + "remarks LIKE '%@service%'. Rows of every graph in the store are visible, so a "
                + "question about one filters on graph_name. Relations change between graphitron "
                + "versions, so look one up rather than remember it. truncated says rows were left "
                + "out: check it before concluding that something is not there. unfinishedGraphs names "
                + "the graphs being captured or whose last capture failed, whose rows may be part of "
                + "one reading and part of another. A statement that writes, changes the session or "
                + "locks rows is refused with the reason, and one the database cannot run is answered "
                + "with its message, both as status invalid.")
            .build();
        return McpServerFeatures.SyncToolSpecification.builder()
            .tool(tool)
            .callHandler((exchange, request) -> stores.withQueryReader(NAME, reader -> queryResult(reader, request.arguments())))
            .build();
    }

    static McpSchema.CallToolResult queryResult(StoreQueryReader reader, Map<String, Object> args) {
        if (reader == null) {
            return DiagnosticFacets.refusal(NAME);
        }
        var sql = McpWire.stringArg(args, "sql");
        if (sql.isEmpty()) {
            return invalid("the sql argument is missing");
        }
        int limit = Math.clamp(McpWire.intArg(args, "limit", DEFAULT_LIMIT), 1, MAX_LIMIT);
        return switch (reader.query(sql.get(), limit)) {
            case StoreAnswer.Unanswered<StoreQueryReader.Result> unanswered ->
                DiagnosticFacets.unanswered(NAME, unanswered);
            case StoreAnswer.Answered<StoreQueryReader.Result> answered -> switch (answered.value()) {
                case StoreQueryReader.Refused refused -> invalid(refused.reason());
                case StoreQueryReader.Rows rows -> rowsResult(rows);
            };
        };
    }

    private static McpSchema.CallToolResult rowsResult(StoreQueryReader.Rows answer) {
        var rows = new ArrayList<List<Object>>();
        int characters = 0;
        for (var row : answer.rows()) {
            for (Object value : row) {
                characters += String.valueOf(value).length();
            }
            if (characters > MAX_CHARACTERS) {
                break;
            }
            rows.add(row);
        }
        boolean cut = rows.size() < answer.rows().size();
        boolean truncated = cut || answer.more();

        var fields = new LinkedHashMap<String, Object>();
        fields.put("status", "ok");
        fields.put("columns", answer.columns().stream()
            .map(column -> Map.of("name", column.name(), "type", column.type())).toList());
        fields.put("rows", rows);
        fields.put("rowCount", rows.size());
        fields.put("truncated", truncated);
        fields.put("unfinishedGraphs", answer.unfinishedGraphs());

        var text = new StringBuilder().append(rows.size()).append(rows.size() == 1 ? " row" : " rows");
        if (cut) {
            text.append(", cut at ").append(MAX_CHARACTERS).append(" characters: the row after ")
                .append(rows.isEmpty() ? "the start" : "the last")
                .append(" did not fit, so select fewer columns or shorten them with SUBSTRING");
        } else if (answer.more()) {
            text.append(", and more were left: raise limit (").append(MAX_LIMIT)
                .append(" at most) or narrow the query");
        }
        if (!answer.unfinishedGraphs().isEmpty()) {
            text.append("\nCapture unfinished, so rows may be partial, for: ")
                .append(String.join(", ", answer.unfinishedGraphs()));
        }
        text.append('\n').append(String.join("\t",
            answer.columns().stream().map(StoreQueryReader.Column::name).toList()));
        for (var row : rows) {
            text.append('\n').append(String.join("\t", row.stream().map(String::valueOf).toList()));
        }
        return McpSchema.CallToolResult.builder()
            .addTextContent(text.toString())
            .structuredContent(fields)
            .build();
    }

    private static McpSchema.CallToolResult invalid(String reason) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("status", "invalid");
        fields.put("message", reason);
        return McpSchema.CallToolResult.builder()
            .addTextContent(NAME + ": not run, " + reason)
            .structuredContent(fields)
            .isError(true)
            .build();
    }
}
