package no.sikt.graphitron.rewrite.test;

import org.jooq.DSLContext;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Rolls back what each test wrote on its class's {@link SakilaDatabase#rolledBackDsl} contexts
 * when the test ends: every static {@link DSLContext} field of the test class holding one gets a
 * savepoint before the test and is rolled back to it after, so a test starts from the class's
 * {@code @BeforeAll} fixtures, whatever an earlier test wrote, and a statement that failed and left
 * the transaction aborted does not reach the next test. Nothing a context writes is ever committed
 * either way; this extension narrows it from the class to the test.
 */
public final class EachTestRolledBack implements BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NAMESPACE =
        ExtensionContext.Namespace.create(EachTestRolledBack.class);

    @Override
    public void beforeEach(ExtensionContext context) throws Exception {
        var savepoints = new LinkedHashMap<Connection, Savepoint>();
        for (var connection : connections(context.getRequiredTestClass())) {
            savepoints.put(connection, connection.setSavepoint());
        }
        context.getStore(NAMESPACE).put(EachTestRolledBack.class, savepoints);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void afterEach(ExtensionContext context) throws SQLException {
        var savepoints = (Map<Connection, Savepoint>) context.getStore(NAMESPACE).remove(EachTestRolledBack.class);
        if (savepoints == null) {
            return;
        }
        for (var entry : savepoints.entrySet()) {
            entry.getKey().rollback(entry.getValue());
        }
    }

    private static ArrayList<Connection> connections(Class<?> testClass) throws IllegalAccessException {
        var connections = new ArrayList<Connection>();
        for (Class<?> c = testClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (var field : c.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || !DSLContext.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                field.setAccessible(true);
                if (field.get(null) instanceof DSLContext dsl) {
                    var connection = SakilaDatabase.rolledBackConnection(dsl);
                    if (connection != null && !connections.contains(connection)) {
                        connections.add(connection);
                    }
                }
            }
        }
        return connections;
    }
}
