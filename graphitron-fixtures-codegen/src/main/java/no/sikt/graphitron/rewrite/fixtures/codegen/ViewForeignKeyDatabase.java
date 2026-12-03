package no.sikt.graphitron.rewrite.fixtures.codegen;

import org.jooq.meta.ColumnDefinition;
import org.jooq.meta.DefaultRelations;
import org.jooq.meta.SchemaDefinition;
import org.jooq.meta.TableDefinition;
import org.jooq.meta.postgres.PostgresDatabase;

import java.sql.SQLException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fixture catalog's PostgreSQL reader, adding foreign keys the database cannot hold. A view
 * carries no constraints, so a consumer keys one through jOOQ's synthetic objects; synthetic
 * foreign keys are in jOOQ's commercial distribution only, and this reactor builds on the open
 * source one so no contributor or CI run needs a licence. This reader adds the key while jOOQ
 * reads the database, which gives the generated {@code Keys} class the same constant a synthetic
 * foreign key would, so the fixture exercises the consumer's shape. Synthetic primary keys are in
 * the open source distribution and stay in {@code <syntheticObjects>}.
 *
 * <p>The keys are the {@value #FOREIGN_KEYS_PROPERTY} property in the codegen execution's
 * {@code <database><properties>}, semicolon-separated, each
 * {@code <name>:<schema>.<table>(<column>,...)-><schema>.<table>.<referenced key name>}. The
 * referenced key is named rather than looked up, since the table's keys are being loaded when
 * this runs. A key whose table or column is missing fails the run rather than being skipped, so
 * a renamed fixture cannot silently lose its key.
 */
public class ViewForeignKeyDatabase extends PostgresDatabase {

    /** The {@code <database><properties>} key declaring the added foreign keys. */
    public static final String FOREIGN_KEYS_PROPERTY = "viewForeignKeys";

    private static final Pattern KEY = Pattern.compile(
        "\\s*([\\w]+)\\s*:\\s*(\\w+)\\.(\\w+)\\(([\\w\\s,]+)\\)\\s*->\\s*(\\w+)\\.(\\w+)\\.(\\w+)\\s*");

    @Override
    protected void loadForeignKeys(DefaultRelations relations) throws SQLException {
        super.loadForeignKeys(relations);
        String declared = getProperties().getProperty(FOREIGN_KEYS_PROPERTY);
        if (declared == null || declared.isBlank()) {
            return;
        }
        for (String entry : declared.split(";")) {
            if (entry.isBlank()) {
                continue;
            }
            Matcher m = KEY.matcher(entry);
            if (!m.matches()) {
                throw new IllegalStateException(FOREIGN_KEYS_PROPERTY + " entry '" + entry.strip()
                    + "' is not <name>:<schema>.<table>(<column>,...)-><schema>.<table>.<key>");
            }
            TableDefinition table = table(m.group(2), m.group(3));
            TableDefinition referenced = table(m.group(5), m.group(6));
            for (String columnName : m.group(4).split(",")) {
                ColumnDefinition column = table.getColumn(columnName.strip());
                if (column == null) {
                    throw new IllegalStateException(FOREIGN_KEYS_PROPERTY + " names column '"
                        + columnName.strip() + "', which " + table.getQualifiedName() + " does not have");
                }
                relations.addForeignKey(m.group(1), table, column, m.group(7), referenced, true);
            }
        }
    }

    private TableDefinition table(String schemaName, String tableName) {
        SchemaDefinition schema = getSchema(schemaName);
        TableDefinition table = schema == null ? null : getTable(schema, tableName);
        if (table == null) {
            throw new IllegalStateException(FOREIGN_KEYS_PROPERTY + " names table '" + schemaName
                + "." + tableName + "', which the database being read does not have");
        }
        return table;
    }
}
