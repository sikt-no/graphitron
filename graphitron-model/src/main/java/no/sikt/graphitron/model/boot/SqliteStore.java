package no.sikt.graphitron.model.boot;

import org.jooq.Condition;
import org.jooq.Configuration;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultConfiguration;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.sqlite.Function;
import org.sqlite.ProgressHandler;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Spike: the store's SQLite connections, their functions, and the catalog SQLite does not keep. */
public final class SqliteStore {

    /** The dialect every statement on the store renders in. */
    public static final SQLDialect DIALECT = SQLDialect.SQLITE;

    static final boolean WITHOUT_ROWID = Boolean.getBoolean("graphitron.sqlite.withoutRowid");

    private SqliteStore() {}

    // ---- connections --------------------------------------------------------------------------

    static Connection connect(Path file, boolean reader) throws SQLException {
        Connection connection = org.sqlite.JDBC.createConnection("jdbc:sqlite:" + file.toAbsolutePath(), new java.util.Properties());
        functions(connection);
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=OFF");
            s.execute("PRAGMA temp_store=MEMORY");
            s.execute("PRAGMA cache_size=-" + Integer.getInteger("graphitron.sqlite.cacheKb", 2048));
            s.execute("PRAGMA mmap_size=" + Long.getLong("graphitron.sqlite.mmap", 0L));
            s.execute("PRAGMA busy_timeout=1");
            s.execute("PRAGMA foreign_keys=ON");
            if (reader) {
                s.execute("PRAGMA query_only=ON");
            }
        }
        return StatementCache.over(connection, Integer.getInteger("graphitron.sqlite.statements", 5000));
    }

    static Configuration configuration(Connection connection) {
        return new DefaultConfiguration().set(connection).set(DIALECT)
            .set(new Settings().withRenderMapping(new org.jooq.conf.RenderMapping().withDefaultSchema("PUBLIC")))
            .set(new DefaultExecuteListenerProvider(new Respell()));
    }

    /** Respells the few statements written as H2 text that reach the store through jOOQ. */
    private static final class Respell implements ExecuteListener {
        private static final long serialVersionUID = 1L;

        @Override
        public void renderEnd(ExecuteContext ctx) {
            if (ctx.sql() != null) {
                ctx.sql(respell(quotes(ctx.sql())));
            }
        }

        /** Backquoted names double-quoted, a text literal's own backquotes left standing. */
        private static String quotes(String sql) {
            if (sql.indexOf('`') < 0) {
                return sql;
            }
            var out = new StringBuilder(sql);
            boolean literal = false;
            for (int i = 0; i < out.length(); i++) {
                char c = out.charAt(i);
                if (!literal && c == '-' && i + 1 < out.length() && out.charAt(i + 1) == '-') {
                    while (i < out.length() && out.charAt(i) != '\n') i++;
                } else if (c == '\'') {
                    literal = !literal;
                } else if (c == '`' && !literal) {
                    out.setCharAt(i, '"');
                }
            }
            return out.toString();
        }

        /**
         * The driver types a column of no declared type by the value it holds in the first row, so a
         * literal that is null there reads as a number and every text below it as null. Rule text is
         * the one place jOOQ takes its types from the driver; there such a column is text.
         */
        @Override
        public void executeEnd(ExecuteContext ctx) {
            var rows = ctx.resultSet();
            if (rows == null || ctx.sql() == null || ctx.sql().indexOf('\n') < 0) {
                return;
            }
            ctx.resultSet(proxy(ResultSet.class, rows, (method, answer) ->
                method.equals("getMetaData") ? proxy(ResultSetMetaData.class, (ResultSetMetaData) answer, (m, a) ->
                    "NUMERIC".equals(a) ? "VARCHAR"
                        : m.equals("getColumnType") && a.equals(Types.NUMERIC) ? (Object) Types.VARCHAR : a)
                    : answer));
        }
    }

    private static <T> T proxy(Class<T> type, T target, BiFunction<String, Object, Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            try {
                return answer.apply(method.getName(), method.invoke(target, args));
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    static String respell(String sql) {
        String head = sql.length() > 9 ? sql.substring(0, 9).toUpperCase(Locale.ROOT) : "";
        if (head.startsWith("TRUNCATE ")) {
            return "DELETE FROM " + sql.substring("TRUNCATE TABLE ".length());
        }
        if (sql.contains("INFORMATION_SCHEMA") || sql.contains("information_schema")) {
            return SqliteSql.translate(sql);
        }
        return sql;
    }

    /** {@code field} is one of {@code values}, bound as one JSON array: SQLite has no array type. */
    public static Condition among(Field<String> field, String[] values) {
        var json = new StringBuilder("[");
        for (String value : values) {
            json.append(json.length() > 1 ? "," : "").append('"');
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '"' || c == '\\') json.append('\\').append(c);
                else if (c < 0x20) json.append(String.format("\\u%04x", (int) c));
                else json.append(c);
            }
            json.append('"');
        }
        return DSL.condition("{0} in (select value from json_each({1}))", field, DSL.val(json.append(']').toString()));
    }

    // ---- functions ----------------------------------------------------------------------------

    private static final Map<String, Pattern> PATTERNS = new ConcurrentHashMap<>();

    private static Matcher matcher(String pattern, String text) {
        return PATTERNS.computeIfAbsent(pattern, Pattern::compile).matcher(text);
    }

    private interface Body {
        Object apply(Arguments arguments) throws SQLException;
    }

    interface Arguments {
        String text(int i) throws SQLException;

        int integer(int i) throws SQLException;
    }

    private static void function(Connection connection, String name, int nulls, Body body) throws SQLException {
        Function.create(connection, name, new Function() {
            private final Arguments arguments = new Arguments() {
                @Override
                public String text(int i) throws SQLException {
                    return value_text(i);
                }

                @Override
                public int integer(int i) throws SQLException {
                    return value_int(i);
                }
            };

            @Override
            protected void xFunc() throws SQLException {
                for (int i = 0; i < nulls; i++) {
                    if (value_text(i) == null) {
                        result();
                        return;
                    }
                }
                switch (body.apply(arguments)) {
                    case null -> result();
                    case Integer n -> result(n);
                    case Object o -> result(o.toString());
                }
            }
        }, nulls, Function.FLAG_DETERMINISTIC);
    }

    private static void functions(Connection connection) throws SQLException {
        // SQLite's own fold ASCII alone, and a name here may hold any letter.
        function(connection, "upper", 1, a -> a.text(0).toUpperCase(Locale.ROOT));
        function(connection, "lower", 1, a -> a.text(0).toLowerCase(Locale.ROOT));
        function(connection, "regexp_like", 2, a -> matcher(a.text(1), a.text(0)).find() ? 1 : 0);
        function(connection, "regexp_replace", 3, a -> matcher(a.text(1), a.text(0)).replaceAll(a.text(2)));
        function(connection, "regexp_substr", 4, a -> {
            Matcher m = matcher(a.text(1), a.text(0));
            int at = a.integer(2) - 1;
            for (int n = a.integer(3); n > 0; n--) {
                if (!m.find(at)) {
                    return null;
                }
                at = m.end();
            }
            return m.group();
        });
        function(connection, "repeat", 2, a -> a.text(0).repeat(Math.max(0, a.integer(1))));
        function(connection, "graphitron_levenshtein", 2,
            a -> no.sikt.graphitron.store.functions.StoreFunctions.levenshtein(a.text(0), a.text(1)));
    }

    // ---- budgets ------------------------------------------------------------------------------

    /** Interrupts each statement {@code connection} runs through the returned listener past {@code millis}. */
    static ExecuteListener budget(Connection connection, long millis) throws SQLException {
        var deadline = new long[] {Long.MAX_VALUE};
        ProgressHandler.setHandler(connection.unwrap(org.sqlite.SQLiteConnection.class), 10_000, new ProgressHandler() {
            @Override
            protected int progress() {
                return System.nanoTime() - deadline[0] > 0 && deadline[0] != Long.MAX_VALUE ? 1 : 0;
            }
        });
        return new ExecuteListener() {
            @Override
            public void start(ExecuteContext ctx) {
                deadline[0] = System.nanoTime() + millis * 1_000_000;
            }

            @Override
            public void end(ExecuteContext ctx) {
                deadline[0] = Long.MAX_VALUE;
            }
        };
    }

    // ---- the created store --------------------------------------------------------------------

    /** Creates the schema and its catalog in the empty database {@code connection} is on. */
    static void create(Connection connection, List<String> h2Statements) throws SQLException {
        var schema = SqliteSql.schema(h2Statements, WITHOUT_ROWID, true);
        try (Statement s = connection.createStatement()) {
            // Off while the seeds go in: two reference relations a later statement fills.
            s.execute("PRAGMA foreign_keys=OFF");
            connection.setAutoCommit(false);
            SqliteCatalog.tables(s);
            for (String sql : schema.statements()) {
                try {
                    s.execute(sql);
                } catch (SQLException e) {
                    throw new SQLException(e.getMessage() + " in: " + sql, e);
                }
            }
            SqliteCatalog.fill(connection, schema);
            connection.commit();
            statistics(connection, s);
            connection.commit();
            connection.setAutoCommit(true);
            s.execute("PRAGMA foreign_keys=ON");
        }
    }

    /**
     * Seeds the planner's statistics with a populated store's, so a store plans the same from its
     * first statement to its last and nothing analyses at run time, which would recompile every
     * cached statement.
     */
    private static void statistics(Connection connection, Statement s) throws SQLException {
        try (var in = SqliteStore.class.getResourceAsStream("/no/sikt/graphitron/model/sqlite-statistics.tsv")) {
            if (in == null || Boolean.getBoolean("graphitron.sqlite.noStatistics")) {
                return;
            }
            s.execute("ANALYZE sqlite_schema");
            s.execute("DELETE FROM sqlite_stat1");
            try (var insert = connection.prepareStatement("INSERT INTO sqlite_stat1 (tbl, idx, stat) VALUES (?, ?, ?)")) {
                for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                    String[] cells = line.split("\t", -1);
                    if (!exists(s, cells[0]) || !cells[1].isEmpty() && !exists(s, cells[1])) {
                        // Counted in a schema that has since lost it.
                        continue;
                    }
                    if (!cells[1].isEmpty()) {
                        cells[2] = manyGraphs(s, cells[0], cells[1], cells[2]);
                    }
                    insert.setString(1, cells[0]);
                    insert.setString(2, cells[1].isEmpty() ? null : cells[1]);
                    insert.setString(3, cells[2]);
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean exists(Statement s, String name) throws SQLException {
        try (var rows = s.executeQuery("SELECT 1 FROM sqlite_schema WHERE UPPER(name) = UPPER('" + name + "')")) {
            return rows.next();
        }
    }

    /** How many graphs the statistics say a store holds. */
    private static final int GRAPHS = Integer.getInteger("graphitron.sqlite.graphs", 100);

    /**
     * {@code stat}, counted in a store of one graph, as a store of many would count it. Counted as
     * they stand, one graph holds every row of a table, so the planner reads the whole table where a
     * statement names its graph, and each graph added makes every such statement dearer.
     */
    private static String manyGraphs(Statement s, String table, String index, String stat) throws SQLException {
        boolean partitioned;
        try (var rows = s.executeQuery("SELECT COUNT(*) FROM pragma_table_xinfo('" + table + "') WHERE UPPER(name) = 'GRAPH_NAME'")) {
            partitioned = rows.next() && rows.getInt(1) > 0;
        }
        if (!partitioned) {
            return stat;
        }
        var columns = new java.util.ArrayList<String>();
        try (var rows = s.executeQuery("SELECT name FROM pragma_index_info('" + index + "') ORDER BY seqno")) {
            while (rows.next()) {
                columns.add(rows.getString(1));
            }
        }
        String[] counts = stat.split(" ");
        for (int i = 0; i < counts.length && Character.isDigit(counts[i].charAt(0)); i++) {
            // The table's rows, then those sharing the first column, the first two, and so on.
            if (i > 0 && "GRAPH_NAME".equalsIgnoreCase(columns.get(i - 1))) {
                break;
            }
            counts[i] = String.valueOf(Long.parseLong(counts[i]) * GRAPHS);
        }
        return String.join(" ", counts);
    }

    // ---- temporary stores ---------------------------------------------------------------------

    static Path temporary() {
        try {
            return Files.createTempDirectory("graphitron-model-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void discard(Path directory, String prefix) {
        // Where set, a discarded store's file is kept there, for a look at it from outside.
        String keep = System.getProperty("graphitron.sqlite.keep");
        if (keep != null) {
            try {
                Files.copy(directory.resolve(prefix), Path.of(keep, directory.getFileName() + "-" + prefix),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        for (String suffix : List.of("", "-wal", "-shm", "-journal")) {
            try {
                Files.deleteIfExists(directory.resolve(prefix + suffix));
            } catch (IOException e) {
                // Left for the operating system's own cleanup of its temporary directory.
            }
        }
        try {
            Files.deleteIfExists(directory);
        } catch (IOException e) {
            // As above.
        }
    }
}
