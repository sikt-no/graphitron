package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.model.AccessorRef;
import no.sikt.graphitron.model.diagnostics.Arity;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.KeyLift;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.model.jooq.TableRef;

import java.util.List;

/**
 * Shared utilities and resolved name records used across all generator classes.
 *
 * <p>The {@code ClassName} constants below are package-private so generators in this package
 * can import them via {@code import static GeneratorUtils.*}. Having one definition prevents
 * drift between generators that target the same runtime types.
 */
class GeneratorUtils {

    // -----------------------------------------------------------------------
    // Shared ClassName constants (package-private — imported via static import)
    // -----------------------------------------------------------------------

    /** {@code org.jooq.Record} */
    static final ClassName RECORD           = ClassName.get("org.jooq", "Record");
    /** {@code org.jooq.Row} */
    static final ClassName ROW              = ClassName.get("org.jooq", "Row");
    /** {@code org.jooq.Result} */
    static final ClassName RESULT           = ClassName.get("org.jooq", "Result");
    /** {@code org.jooq.ResultQuery} */
    static final ClassName RESULT_QUERY     = ClassName.get("org.jooq", "ResultQuery");
    /** {@code org.jooq.Condition} */
    static final ClassName CONDITION        = ClassName.get("org.jooq", "Condition");
    /** {@code org.jooq.SortField} */
    static final ClassName SORT_FIELD       = ClassName.get("org.jooq", "SortField");
    /** {@code org.jooq.impl.DSL} */
    static final ClassName DSL              = ClassName.get("org.jooq.impl", "DSL");
    /** {@code java.util.List} */
    static final ClassName LIST             = ClassName.get("java.util", "List");
    /** {@code graphql.schema.DataFetchingEnvironment} */
    static final ClassName ENV              = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    /** {@code graphql.schema.SelectedField} */
    static final ClassName SELECTED_FIELD   = ClassName.get("graphql.schema", "SelectedField");

    /**
     * Reserved SQL-alias prefix for result-key-distinct projection of inline reference and
     * computed fields. Aliasing a duplicate reference selection under its runtime <em>result
     * key</em> rather than the schema field name lets {@code a: ref { x } b: ref { y }} mint two
     * distinct SELECT terms instead of two colliding {@code .as(fieldName)} aliases. The prefix
     * reaches generated code only inside string literals: the write side emits
     * {@code .as("__rk_" + <entry>.getKey())} in {@code $project}
     * (the projection renderer's multiset, scalar-subselect, and helper-call arms), the
     * read side
     * {@code DSL.field("__rk_" + env.getField().getResultKey())} ({@link FetcherEmitter}); the
     * concatenation happens at runtime and this constant is the single home both sides drive off.
     *
     * <p>The reserved {@code __}-lead moves the alias out of the client-reachable namespace:
     * GraphQL reserves leading-{@code __} names for introspection only in the schema, and
     * document aliases are unrestricted, so a client could write {@code __actor_id__: ref}
     * or {@code __discriminator__: ref}. The prefix keeps a
     * client-chosen alias from ever colliding with a base-column projection, the polymorphic
     * discriminator projection, or another result key (result keys are unique within one
     * selection set by construction; an adversarial {@code __rk_foo} alias mints
     * {@code __rk___rk_foo}, still distinct). It is a string literal in generated output, never a
     * Java identifier, so the dunder-identifier lints do not see it.
     *
     * <p>The literal's one home is {@link no.sikt.graphitron.command.ReservedAliases} (this
     * package may not be imported from {@code render}, whose projection renderer writes the
     * same prefix); this constant is the legacy tree's read of it.
     */
    static final String RESERVED_RK_ALIAS_PREFIX =
        no.sikt.graphitron.command.ReservedAliases.RESULT_KEY_PREFIX;

    /**
     * The owner-aware prefix mint, the legacy tree's read of
     * {@link no.sikt.graphitron.command.ReservedAliases#resultKeyPrefix}. A read whose field
     * carries a qualified {@link no.sikt.graphitron.rewrite.model.AliasOwner} must spell the same
     * prefix the projection wrote, so both halves route through the one mint rather than
     * concatenating the qualifier themselves.
     */
    static String resultKeyPrefix(no.sikt.graphitron.rewrite.model.AliasOwner owner) {
        return no.sikt.graphitron.command.ReservedAliases.resultKeyPrefix(owner);
    }

    /** {@code <outputPackage>.schema.GraphitronContext} — generated per build; see {@link no.sikt.graphitron.rewrite.generators.util.GraphitronContextInterfaceGenerator}. */
    static ClassName graphitronContext(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", "GraphitronContext");
    }

    // -----------------------------------------------------------------------
    // ResolvedTableNames
    // -----------------------------------------------------------------------

    /**
     * The JavaPoet {@link ClassName}s that every SQL-touching generator method resolves
     * from a {@link TableRef} and the return type name.
     *
     * <ul>
     *   <li>{@link #tablesClass} — jOOQ {@code Tables} constants class
     *       (e.g. {@code no.example.jooq.Tables})</li>
     *   <li>{@link #jooqTableClass} — the concrete jOOQ table class
     *       (e.g. {@code no.example.jooq.tables.Film})</li>
     *   <li>{@link #typeClass} — the generated Graphitron type class
     *       (e.g. {@code no.example.types.Film})</li>
     *   <li>{@link #columnValues} — the generated {@code <outputPackage>.util.ColumnValues}, which a
     *       client's wire value is coerced through before it binds at a column</li>
     * </ul>
     */
    record ResolvedTableNames(ClassName tablesClass, ClassName jooqTableClass, ClassName typeClass,
                              ClassName columnValues) {

        static ResolvedTableNames of(TableRef tableRef, String returnTypeName, String outputPackage) {
            return new ResolvedTableNames(
                CatalogRefs.constantsClass(tableRef),
                CatalogRefs.tableClass(tableRef),
                ClassName.get(outputPackage + ".types", returnTypeName),
                no.sikt.graphitron.render.ColumnValuesRef.of(outputPackage));
        }

        /** Resolves all but {@link #typeClass} — use when the type class is not needed. */
        static ResolvedTableNames ofTable(TableRef tableRef, String outputPackage) {
            return new ResolvedTableNames(
                CatalogRefs.constantsClass(tableRef),
                CatalogRefs.tableClass(tableRef),
                null,
                no.sikt.graphitron.render.ColumnValuesRef.of(outputPackage));
        }

        /**
         * {@code ColumnValues.fromWire(<dataType>, <value>)}: a client's wire {@code value} as a value
         * of the column whose {@code DataType} is {@code dataType}, {@code null} where jOOQ's coercion
         * answers none or the value is too large to parse at all.
         */
        CodeBlock fromWire(CodeBlock value, CodeBlock dataType) {
            return CodeBlock.of("$T.fromWire($L, $L)", columnValues, dataType, value);
        }

        /**
         * The name of the jOOQ table-alias local variable declared in the emitted fetcher
         * body (e.g. {@code filmTable}). The jOOQ table class and the generated mapper class
         * typically share a simple name; keeping the local entity-prefixed
         * ({@code filmTable}, not {@code table}) lets the importer import both without
         * qualifying either. One derivation with the launcher renderer's bodies:
         * {@link no.sikt.graphitron.render.TableLocal} owns the formula.
         */
        String tableLocalName() {
            return no.sikt.graphitron.render.TableLocal.name(jooqTableClass);
        }
    }

    // -----------------------------------------------------------------------
    // Common code-block fragments
    // -----------------------------------------------------------------------

    /** Converts a snake_case GraphQL argument name to lowerCamelCase for use as a Java local variable. */
    static String toCamelCase(String snakeName) {
        var parts = snakeName.split("_");
        var sb = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            sb.append(Character.toUpperCase(parts[i].charAt(0)));
            sb.append(parts[i], 1, parts[i].length());
        }
        return sb.toString();
    }

    /**
     * Returns a {@link CodeBlock} that declares a local entity-specific table variable
     * (e.g. {@code filmTable}) from the jOOQ {@code Tables} constants class:
     * <pre>{@code
     * JooqTableClass filmTable = Tables.FILM;
     * }</pre>
     *
     * <p>The local name comes from {@link ResolvedTableNames#tableLocalName()}, which documents
     * the entity-prefixed rationale; the statement itself has one derivation with the launcher
     * renderer's bodies in {@link no.sikt.graphitron.render.TableLocal}.
     */
    static CodeBlock declareTableLocal(ResolvedTableNames names, TableRef tableRef) {
        return no.sikt.graphitron.render.TableLocal.declare(
            names.jooqTableClass(), names.tablesClass(), tableRef.javaFieldName());
    }

    // -----------------------------------------------------------------------
    // SourceKey key-extraction utilities (record-parent fetchers)
    // -----------------------------------------------------------------------

}
