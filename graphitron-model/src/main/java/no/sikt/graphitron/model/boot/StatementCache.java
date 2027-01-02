package no.sikt.graphitron.model.boot;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Spike: a connection whose prepared statements are kept by their text after they are closed. H2
 * caches them inside the session; the SQLite driver compiles a statement each time it is prepared.
 */
public final class StatementCache {

    /** Statements slower than this many milliseconds are reported. */
    private static final long SLOW = Long.getLong("graphitron.sqlite.slow", Long.MAX_VALUE);

    /** Where set, what each statement cost is added up here, by its text. */
    private static final boolean PROFILE = Boolean.getBoolean("graphitron.sqlite.profile");

    /** What one statement cost: times prepared, run and stepped, and the nanoseconds of each. */
    private static final class Cost {
        long prepares;
        long prepareNanos;
        long runs;
        long runNanos;
        long rows;
        long rowNanos;
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Cost> COSTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Writes what was added up since the last call to {@code file}, dearest first, and starts over. */
    public static void drain(java.nio.file.Path file) throws java.io.IOException {
        var lines = COSTS.entrySet().stream()
            .sorted(java.util.Comparator.comparingLong(e -> -(e.getValue().prepareNanos + e.getValue().runNanos + e.getValue().rowNanos)))
            .map(e -> {
                var c = e.getValue();
                return (c.prepareNanos + c.runNanos + c.rowNanos) / 1000 + "\t" + c.prepares + "\t" + c.prepareNanos / 1000
                    + "\t" + c.runs + "\t" + c.runNanos / 1000 + "\t" + c.rows + "\t" + c.rowNanos / 1000
                    + "\t" + e.getKey().replace("\n", "\\n").replace("\t", " ");
            }).toList();
        COSTS.clear();
        java.nio.file.Files.write(file, lines);
    }

    private static Cost cost(String sql) {
        return COSTS.computeIfAbsent(sql, s -> new Cost());
    }

    private static ResultSet timed(ResultSet rows, String sql) {
        return (ResultSet) Proxy.newProxyInstance(StatementCache.class.getClassLoader(), new Class<?>[] {ResultSet.class},
            (self, method, args) -> {
                if (!method.getName().equals("next")) {
                    return call(rows, method, args);
                }
                long started = System.nanoTime();
                boolean more = rows.next();
                var cost = cost(sql);
                synchronized (cost) {
                    cost.rows++;
                    cost.rowNanos += System.nanoTime() - started;
                }
                return more;
            });
    }

    private final Connection connection;
    private final int size;
    private final Set<PreparedStatement> busy = new HashSet<>();
    private final LinkedHashMap<String, PreparedStatement> kept = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PreparedStatement> eldest) {
            if (size() <= size || busy.contains(eldest.getValue())) {
                return false;
            }
            quietly(eldest.getValue());
            return true;
        }
    };

    private StatementCache(Connection connection, int size) {
        this.connection = connection;
        this.size = size;
    }

    static Connection over(Connection connection, int size) {
        if (size == 0) {
            return connection;
        }
        var cache = new StatementCache(connection, size);
        return (Connection) Proxy.newProxyInstance(StatementCache.class.getClassLoader(),
            new Class<?>[] {Connection.class}, (self, method, args) -> cache.onConnection(method, args));
    }

    private Object onConnection(Method method, Object[] args) throws Throwable {
        if (method.getName().equals("prepareStatement") && args.length == 1) {
            return prepare((String) args[0]);
        }
        if (method.getName().equals("close")) {
            synchronized (this) {
                kept.values().forEach(StatementCache::quietly);
                kept.clear();
            }
        }
        return call(connection, method, args);
    }

    private synchronized PreparedStatement prepare(String sql) throws SQLException {
        var statement = kept.get(sql);
        if (statement != null && busy.contains(statement)) {
            return connection.prepareStatement(sql);
        }
        if (statement == null) {
            long started = System.nanoTime();
            statement = connection.prepareStatement(sql);
            kept.put(sql, statement);
            if (PROFILE) {
                var cost = cost(sql);
                synchronized (cost) {
                    cost.prepares++;
                    cost.prepareNanos += System.nanoTime() - started;
                }
            }
        }
        busy.add(statement);
        return lend(statement, sql);
    }

    private PreparedStatement lend(PreparedStatement statement, String sql) {
        var rows = new ResultSet[1];
        return (PreparedStatement) Proxy.newProxyInstance(StatementCache.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class}, (self, method, args) -> {
                if (method.getName().equals("close")) {
                    synchronized (this) {
                        if (busy.contains(statement)) {
                            if (rows[0] != null) {
                                rows[0].close();
                            }
                            statement.clearBatch();
                            statement.clearParameters();
                            busy.remove(statement);
                        }
                    }
                    return null;
                }
                long started = System.nanoTime();
                Object answer = call(statement, method, args);
                long nanos = System.nanoTime() - started;
                long millis = nanos / 1_000_000;
                if (PROFILE && method.getName().startsWith("execute")) {
                    var cost = cost(sql);
                    synchronized (cost) {
                        cost.runs++;
                        cost.runNanos += nanos;
                    }
                }
                if (millis > SLOW) {
                    System.err.println("SLOW " + millis + " ms " + sql.replaceAll("\\s+", " "));
                }
                if (answer instanceof ResultSet r) {
                    rows[0] = r;
                    if (PROFILE) {
                        return timed(r, sql);
                    }
                }
                return answer;
            });
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static void quietly(PreparedStatement statement) {
        try {
            statement.close();
        } catch (SQLException e) {
            // Going anyway.
        }
    }
}
