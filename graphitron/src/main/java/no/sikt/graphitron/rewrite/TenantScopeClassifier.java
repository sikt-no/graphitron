package no.sikt.graphitron.rewrite;

import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.rewrite.model.TenantScopes;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeSet;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.jooq.TableRef;

/**
 * Classifies every catalog table into a tenant scope against the configured
 * {@code <tenantColumn>} element: tenant-scoped (carries the column; lives in the per-tenant
 * databases) or global (does not; lives on the default source).
 *
 * <p>Runs once at catalog load, while the codegen loader is open, and reduces every live jOOQ
 * handle to resolved immutable values, so the returned {@link TenantScopes} is readable after
 * the loader closes. The tenant Java type is not configured; it is read off the jOOQ catalog's
 * column type, and all tables carrying the column must agree on it and on the database type
 * behind it, since keys are compared through the first carrying table's column (the
 * representative); disagreement is the store's TENANT_COLUMN_TYPE_DISAGREEMENT, refused before
 * the walk runs. A configured column no catalog table carries is an
 * {@link Rejection.AuthorError.UnknownName} rejection (a typo'd declaration silently classifying
 * every table as global would route tenant data through the default connection, the exact leak
 * the classification exists to prevent), drained through the validator's tenant-binding mirror.
 *
 * <p>Absent the element ({@code tenantColumn == null}), returns {@link TenantScopes.None}: no
 * table carries a tenant scope and none of the downstream tenant machinery exists.
 */
public final class TenantScopeClassifier {

    private TenantScopeClassifier() {}

    public static TenantScopes classify(JooqCatalog catalog, String tenantColumn) {
        if (tenantColumn == null) {
            return TenantScopes.None.INSTANCE;
        }
        var scopedTables = new LinkedHashSet<String>();
        var allColumnNames = new TreeSet<String>();
        TableRef representativeTable = null;
        ColumnRef representativeColumn = null;
        for (var entry : catalog.allTableEntries()) {
            var table = entry.table();
            var column = catalog.findColumn(table, tenantColumn);
            if (column.isEmpty()) {
                for (var ref : entry.allColumnRefs()) {
                    allColumnNames.add(ref.sqlName());
                }
                continue;
            }
            String qualified = table.getSchema().getName() + "." + table.getName();
            scopedTables.add(qualified);
            if (representativeTable == null) {
                String javaName = column.get().javaName();
                representativeTable = entry.toTableRef(table.getName());
                representativeColumn = entry.allColumnRefs().stream()
                    .filter(ref -> ref.javaName().equals(javaName))
                    .findFirst()
                    .orElseThrow();
            }
        }
        var conflicts = new ArrayList<Rejection>();
        if (scopedTables.isEmpty()) {
            conflicts.add(new Rejection.AuthorError.UnknownName(
                "tenant column '" + tenantColumn + "' matches no column on any catalog table,"
                    + " so every table would silently classify as global",
                Rejection.AttemptKind.COLUMN,
                tenantColumn,
                List.copyOf(allColumnNames)));
        }
        // Tables disagreeing on the column's type are the store's TENANT_COLUMN_TYPE_DISAGREEMENT,
        // refused before the walk reads the scopes; the first encountered type (schema-then-table
        // order) is the one type every table agrees on.
        TypeName tenantType = representativeColumn == null ? null
            : CatalogRefs.decodeBindingType(representativeColumn.columnClass());
        return new TenantScopes.Configured(tenantColumn, tenantType, representativeTable,
            representativeColumn, scopedTables, conflicts);
    }
}
