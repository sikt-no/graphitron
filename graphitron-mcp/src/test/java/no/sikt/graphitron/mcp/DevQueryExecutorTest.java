package no.sikt.graphitron.mcp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link DevQueryExecutor}: the host half of the execute tool. The reflection boundary is JDK
 * types only, so these tests need no generated classpath: a synthetic
 * {@code com.example.GraphitronDevExecutor} and a fake JDBC driver are compiled with the system
 * javac into temp dirs, and the invoker is driven against them exactly as it drives the real
 * generated executor.
 *
 * <p>The fake driver's connection is a dynamic proxy that records lifecycle observations
 * (close, rollback) into system properties, the one channel trivially shared across the
 * host/child classloader boundary.
 */
class DevQueryExecutorTest {

    private static final String CLOSED = "graphitron.test.fakeConnection.closed";
    private static final String ROLLED_BACK = "graphitron.test.fakeConnection.rolledBack";
    private static final String AUTOCOMMIT = "graphitron.test.fakeConnection.autocommit";

    private static final String EXECUTOR_SOURCE = """
        package com.example;

        import java.sql.Connection;
        import java.util.Map;
        import java.util.function.Function;
        import javax.sql.DataSource;

        public final class GraphitronDevExecutor {
            public static Map<String, Object> execute(Connection connection, String dialect, String query,
                    Map<String, Object> variables, Function<DataSource, Object> session,
                    Map<String, Object> contextArgs) {
                if ("{ boom }".equals(query)) {
                    throw new IllegalStateException("mount method rejected the payload: missing claim 'sub'");
                }
                boolean tccl = Thread.currentThread().getContextClassLoader()
                    == GraphitronDevExecutor.class.getClassLoader();
                if ("{ values }".equals(query)) {
                    var values = new java.util.LinkedHashMap<String, Object>();
                    values.put("own", new Money());
                    values.put("ownNumber", new Cents());
                    values.put("date", java.time.LocalDate.of(2026, 1, 2));
                    values.put("nan", Double.NaN);
                    values.put("none", null);
                    values.put("list", java.util.Arrays.asList(1, new Money(), null));
                    values.put("array", new Object[] {1, new Money()});
                    values.put("primitives", new int[] {1, 2});
                    return Map.of("data", values);
                }
                return Map.of("data", "dialect=" + dialect
                    + ";query=" + query
                    + ";session=" + (session != null)
                    + ";vars=" + (variables == null ? 0 : variables.size())
                    + ";userId=" + (contextArgs == null ? null : contextArgs.get("userId"))
                    + ";tccl=" + tccl
                    + ";conn=" + (connection != null));
            }

            static final class Money {
                @Override public String toString() { return "NOK 5"; }
            }

            static final class Cents extends Number {
                @Override public int intValue() { return 500; }
                @Override public long longValue() { return 500; }
                @Override public float floatValue() { return 500; }
                @Override public double doubleValue() { return 500; }
                @Override public String toString() { return "500"; }
            }
        }
        """;

    /**
     * A schema that mounts identity: the generated executor takes a function from its one-connection
     * {@code DataSource} to the generated {@code ConnectionSource}, which the host builds from the
     * consumer's own {@code DevSession} and the claims, and refuses to run without one.
     */
    private static final String SESSION_EXECUTOR_SOURCE = """
        package com.example.sess;

        import java.sql.Connection;
        import java.util.Map;
        import java.util.function.Function;
        import javax.sql.DataSource;

        public final class GraphitronDevExecutor {
            public static Map<String, Object> execute(Connection connection, String dialect, String query,
                    Map<String, Object> variables, Function<DataSource, Object> session,
                    Map<String, Object> contextArgs) {
                if (session == null) {
                    throw new IllegalStateException("This schema configures <sessionState>, so name the method"
                        + " in <devDatabase><session> (or GRAPHITRON_DEV_SESSION)");
                }
                return Map.of("data", "session=" + ((ConnectionSource) session.apply(null)).claims());
            }
        }
        """;

    private static final String SESSION_STATE_SOURCE = """
        package com.example.sess;

        public record ConnectionSource(String claims) {}
        """;

    private static final String DEV_SESSION_SOURCE = """
        package com.example.sess;

        import javax.sql.DataSource;

        public final class DevSession {
            public static ConnectionSource of(String claims, DataSource dataSource) {
                if ("reject".equals(claims)) {
                    throw new IllegalArgumentException("claims refused by the session builder");
                }
                return new ConnectionSource(claims);
            }

            public static String wrongReturn(String claims, DataSource dataSource) {
                return claims;
            }

            public ConnectionSource notStatic(String claims, DataSource dataSource) {
                return new ConnectionSource(claims);
            }
        }
        """;

    private static final String DRIVER_SOURCE = """
        package com.example.fakedb;

        import java.lang.reflect.Proxy;
        import java.sql.Connection;
        import java.sql.Driver;
        import java.sql.DriverPropertyInfo;
        import java.sql.SQLException;
        import java.util.Properties;
        import java.util.logging.Logger;

        public final class FakeDriver implements Driver {
            @Override
            public boolean acceptsURL(String url) {
                return url != null && url.startsWith("jdbc:fake:");
            }

            @Override
            public Connection connect(String url, Properties info) {
                if (!acceptsURL(url)) {
                    return null;
                }
                return (Connection) Proxy.newProxyInstance(
                    FakeDriver.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "close" -> { System.setProperty("%s", "true"); yield null; }
                        case "rollback" -> { System.setProperty("%s", "true"); yield null; }
                        case "isClosed" -> false;
                        case "getAutoCommit" -> Boolean.parseBoolean(System.getProperty("%s", "true"));
                        case "toString" -> "fake-connection";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> {
                            Class<?> returnType = method.getReturnType();
                            if (returnType == boolean.class) yield false;
                            if (returnType == int.class) yield 0;
                            yield null;
                        }
                    });
            }

            @Override
            public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
                return new DriverPropertyInfo[0];
            }

            @Override
            public int getMajorVersion() {
                return 1;
            }

            @Override
            public int getMinorVersion() {
                return 0;
            }

            @Override
            public boolean jdbcCompliant() {
                return false;
            }

            @Override
            public Logger getParentLogger() {
                return Logger.getGlobal();
            }
        }
        """.formatted(CLOSED, ROLLED_BACK, AUTOCOMMIT);

    @TempDir
    Path tempDir;

    private Path classesDir;
    private Path libDir;

    @BeforeEach
    void compileSyntheticWorld() throws IOException {
        System.clearProperty(CLOSED);
        System.clearProperty(ROLLED_BACK);
        System.clearProperty(AUTOCOMMIT);
        classesDir = Files.createDirectories(tempDir.resolve("graphitron-classes"));
        libDir = Files.createDirectories(tempDir.resolve("lib"));
        compile(EXECUTOR_SOURCE, "com/example/GraphitronDevExecutor.java", classesDir);
        compile(SESSION_STATE_SOURCE, "com/example/sess/ConnectionSource.java", classesDir);
        compile(SESSION_EXECUTOR_SOURCE, "com/example/sess/GraphitronDevExecutor.java", classesDir);
        compile(DEV_SESSION_SOURCE, "com/example/sess/DevSession.java", classesDir);
        compile(DRIVER_SOURCE, "com/example/fakedb/FakeDriver.java", libDir);
        Path services = Files.createDirectories(libDir.resolve("META-INF/services"));
        Files.writeString(services.resolve("java.sql.Driver"), "com.example.fakedb.FakeDriver\n");
    }

    private void compile(String source, String relativePath, Path outputDir) throws IOException {
        Path sourceFile = tempDir.resolve("src").resolve(relativePath);
        Files.createDirectories(sourceFile.getParent());
        Files.writeString(sourceFile, source);
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-d", outputDir.toString(), "-cp", outputDir.toString(), sourceFile.toString());
        assertThat(result).as("javac exit code for " + relativePath).isZero();
    }

    private DevQueryExecutor.Wiring wiring() {
        return new DevQueryExecutor.Wiring("com.example", classesDir, List.of(libDir));
    }

    private DevQueryExecutor.DbConfig db(String claims) {
        return new DevQueryExecutor.DbConfig("jdbc:fake:dev", "dev", "secret", "POSTGRES", claims);
    }

    @Test
    void execute_passesEveryValueThroughTheJdkOnlyBoundaryAndReturnsTheResult()
            throws Exception {
        Map<String, Object> result = DevQueryExecutor.execute(wiring(), db("{\"sub\":\"u1\"}"),
            "{ films { title } }", Map.of("first", 10), Map.of("userId", "u1"));
        assertThat((String) result.get("data"))
            .contains("dialect=POSTGRES")
            .contains("query={ films { title } }")
            .contains("session=false")
            .contains("vars=1")
            .contains("userId=u1")
            .contains("conn=true")
            // The thread context classloader points at the generated world during the call.
            .contains("tccl=true");
    }

    @Test
    void resultValues_arePlainOnceTheConsumersClassloaderHasClosed() throws Exception {
        var expected = new java.util.LinkedHashMap<String, Object>();
        expected.put("own", "NOK 5");
        expected.put("ownNumber", new java.math.BigDecimal("500"));
        expected.put("date", "2026-01-02");
        expected.put("nan", null);
        expected.put("none", null);
        expected.put("list", java.util.Arrays.asList(1, "NOK 5", null));
        expected.put("array", List.of(1, "NOK 5"));
        expected.put("primitives", List.of(1, 2));
        assertThat(DevQueryExecutor.execute(wiring(), db("c"), "{ values }", null, null))
            .isEqualTo(Map.of("data", expected));
    }

    @Test
    void anExecutorOfAnotherShape_isRefusedAsStaleBeforeConnecting() throws Exception {
        compile("""
            package com.example.stale;
            public final class GraphitronDevExecutor {
                public static String execute(java.sql.Connection connection, String dialect, String query,
                        java.util.Map<String, Object> variables,
                        java.util.function.Function<javax.sql.DataSource, Object> session,
                        java.util.Map<String, Object> contextArgs) {
                    return "{}";
                }
            }
            """, "com/example/stale/GraphitronDevExecutor.java", classesDir);
        var stale = new DevQueryExecutor.Wiring("com.example.stale", classesDir, List.of(libDir));
        assertThatThrownBy(() -> DevQueryExecutor.execute(stale, db("c"), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("likely stale");
        assertThat(System.getProperty(CLOSED)).as("no connection was opened").isNull();
    }

    @Test
    void execute_closesTheConnectionAfterTheCall() throws Exception {
        DevQueryExecutor.execute(wiring(), db("c"), "{ ping }", null, null);
        assertThat(System.getProperty(CLOSED)).isEqualTo("true");
    }

    @Test
    void executorFailure_surfacesTheCauseMessageVerbatim() {
        // The hook is the validator and its errors are the feedback loop: an executor-side
        // failure (here the synthetic connect-hook rejection) must reach the caller with its own
        // message, not a reflection wrapper's.
        assertThatThrownBy(() ->
            DevQueryExecutor.execute(wiring(), db("c"), "{ boom }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessage("mount method rejected the payload: missing claim 'sub'");
        assertThat(System.getProperty(CLOSED)).as("connection closed on failure too").isEqualTo("true");
    }

    @Test
    void leftoverOpenTransaction_isRolledBackBeforeClose() throws Exception {
        System.setProperty(AUTOCOMMIT, "false");
        DevQueryExecutor.execute(wiring(), db("c"), "{ ping }", null, null);
        assertThat(System.getProperty(ROLLED_BACK)).isEqualTo("true");
        assertThat(System.getProperty(CLOSED)).isEqualTo("true");
    }

    @Test
    void settledConnection_isNotRolledBack() throws Exception {
        DevQueryExecutor.execute(wiring(), db("c"), "{ ping }", null, null);
        assertThat(System.getProperty(ROLLED_BACK)).isNull();
    }

    @Test
    void missingExecutorClass_failsNamingAFailedRegenerationAndPointingAtDiagnostics() {
        var wrongPackage = new DevQueryExecutor.Wiring("com.absent", classesDir, List.of(libDir));
        assertThatThrownBy(() ->
            DevQueryExecutor.execute(wrongPackage, db("c"), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("com.absent.GraphitronDevExecutor")
            .hasMessageContaining("regenerat")
            .hasMessageContaining("diagnostics")
            .hasMessageNotContaining("federation");
    }

    @Test
    void noAcceptingDriver_failsWithTheConfiguredUrlInTheMessage() {
        var unknownUrl = new DevQueryExecutor.DbConfig(
            "jdbc:nosuchdb:dev", null, null, "POSTGRES", "c");
        assertThatThrownBy(() ->
            DevQueryExecutor.execute(wiring(), unknownUrl, "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("No JDBC driver")
            .hasMessageContaining("jdbc:nosuchdb:dev");
    }

    @Test
    void executorClassIsIsolatedFromTheHostClassloader() throws Exception {
        // The child loader is platform-parented: the synthetic executor must not be visible to
        // (or loaded from) the host's classloader, mirroring how the real generated world resolves
        // jOOQ/graphql-java only from the consumer's classpath.
        DevQueryExecutor.execute(wiring(), db("c"), "{ ping }", null, null);
        assertThatThrownBy(() -> Class.forName("com.example.GraphitronDevExecutor"))
            .isInstanceOf(ClassNotFoundException.class);
    }

    private DevQueryExecutor.Wiring sessionWiring() {
        return new DevQueryExecutor.Wiring("com.example.sess", classesDir, List.of(libDir));
    }

    private DevQueryExecutor.DbConfig sessionDb(String claims, String session) {
        return new DevQueryExecutor.DbConfig("jdbc:fake:dev", "dev", "secret", "POSTGRES", claims, session);
    }

    @Test
    void sessionMethod_isResolvedOnTheProjectClassesAndRunBeforeTheExecutor() throws Exception {
        Map<String, Object> result = DevQueryExecutor.execute(sessionWiring(),
            sessionDb("{\"sub\":\"u1\"}", "com.example.sess.DevSession#of"), "{ ping }", null, null);
        assertThat(result).isEqualTo(Map.of("data", "session={\"sub\":\"u1\"}"));
    }

    @Test
    void missingSessionMethod_failsLoudNamingTheConfigurationKnob() {
        assertThatThrownBy(() -> DevQueryExecutor.execute(sessionWiring(),
                sessionDb("c", null), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("<devDatabase><session>")
            .hasMessageContaining("GRAPHITRON_DEV_SESSION");
        assertThat(System.getProperty(CLOSED)).as("connection closed on failure too").isEqualTo("true");
    }

    @Test
    void sessionMethodOfTheWrongShape_isRejectedWithItsOwnMessage() {
        for (String wrong : List.of("com.example.sess.DevSession#wrongReturn",
                "com.example.sess.DevSession#notStatic")) {
            assertThatThrownBy(() -> DevQueryExecutor.execute(sessionWiring(),
                    sessionDb("c", wrong), "{ ping }", null, null))
                .as(wrong)
                .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
                .hasMessageContaining(wrong)
                .hasMessageContaining("public static method taking the claims String and a DataSource")
                .hasMessageContaining("ConnectionSource");
        }
    }

    @Test
    void sessionMethodThatDoesNotResolveOrIsMalformed_isRejectedNamingTheReference() {
        assertThatThrownBy(() -> DevQueryExecutor.execute(sessionWiring(),
                sessionDb("c", "com.example.sess.DevSession#absent"), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("does not resolve")
            .hasMessageContaining("com.example.sess.DevSession#absent");
        assertThatThrownBy(() -> DevQueryExecutor.execute(sessionWiring(),
                sessionDb("c", "DevSession"), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessageContaining("fqcn#method");
    }

    @Test
    void sessionMethodThatThrows_surfacesItsMessageVerbatim() {
        assertThatThrownBy(() -> DevQueryExecutor.execute(sessionWiring(),
                sessionDb("reject", "com.example.sess.DevSession#of"), "{ ping }", null, null))
            .isInstanceOf(DevQueryExecutor.DevExecutionException.class)
            .hasMessage("claims refused by the session builder");
    }
}
