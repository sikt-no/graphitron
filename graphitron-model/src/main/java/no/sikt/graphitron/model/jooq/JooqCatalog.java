package no.sikt.graphitron.model.jooq;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.ForeignKeyRef;
import no.sikt.graphitron.model.jooq.TableRef;
import org.jooq.Catalog;
import org.jooq.ForeignKey;
import org.jooq.Schema;
import org.jooq.Table;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Thin wrapper around jOOQ's {@link Catalog}. Loads the catalog once via reflection
 * ({@code DefaultCatalog.DEFAULT_CATALOG}); each lookup method queries the catalog on demand
 * through the jOOQ API, with no pre-built maps.
 *
 * <p>When the generated jOOQ package is not on the classpath (e.g. in unit tests that do not
 * depend on jOOQ codegen output), all lookup methods return empty/empty-list rather than
 * throwing, and {@link #warnings} says so, so misconfiguration is visible in the build's log.
 */
public class JooqCatalog {

    /** The type-id constant a generated table class publishes for a node-bearing table. */
    private static final String NODE_TYPE_ID = "__NODE_TYPE_ID";

    /** The key-columns constant beside it, in the positional order encoded ids depend on. */
    private static final String NODE_KEY_COLUMNS = "__NODE_KEY_COLUMNS";
    private static final String NODE_LEGACY_KEY_COLUMNS = "__NODE_LEGACY_KEY_COLUMNS";

    private final Set<String> warnings = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Catalog catalog;
    private final ClassLoader codegenLoader;
    private final Map<String, NodeIdMetadataLookup> metadataCache = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> qualifierMapCache = new ConcurrentHashMap<>();

    public JooqCatalog(String generatedJooqPackage, ClassLoader codegenLoader) {
        this.codegenLoader = codegenLoader;
        this.catalog = loadDefaultCatalog(generatedJooqPackage, codegenLoader);
        if (this.catalog != null) {
            this.catalog.schemaStream().forEach(s -> verifyTablesClassPresent(s, codegenLoader));
        }
    }

    /**
     * Defaults {@code codegenLoader} to the current thread's context classloader. For unit-tier
     * test sites that reflect against classes on their own module's classpath.
     */
    public JooqCatalog(String generatedJooqPackage) {
        this(generatedJooqPackage, Thread.currentThread().getContextClassLoader());
    }

    /**
     * What this catalog has met so far that its author should hear of, each once: a jOOQ package
     * with no catalog in it, and a table class whose node metadata cannot be used. Collected rather
     * than logged, so a run shows them with its warnings.
     */
    public List<String> warnings() {
        synchronized (warnings) {
            return List.copyOf(warnings);
        }
    }

    /**
     * The classloader this catalog was loaded through: the run's codegen classpath. Exposed so a
     * capture pass that has to resolve a consumer class by name reads the same classpath the
     * catalog came from rather than assembling a second one.
     */
    public ClassLoader codegenLoader() {
        return codegenLoader;
    }

    /**
     * Build-time precondition: every schema in the live jOOQ catalog must publish a generated
     * {@code Tables} class. A missing {@code Tables} class is a degenerate codegen state (jOOQ's
     * {@code <tables>false</tables>} flag, or equivalent) that breaks every per-table emit site;
     * surfacing it once at construction is friendlier than letting downstream lookups fail one
     * by one. The Mojo wraps the thrown {@link IllegalStateException} into a build-boundary
     * diagnostic.
     */
    public static void verifyTablesClassPresent(Schema schema, ClassLoader codegenLoader) {
        verifyTablesClassPresent(schema.getName(), schema.getClass().getPackageName(), codegenLoader);
    }

    public static void verifyTablesClassPresent(String schemaName, String packageName, ClassLoader codegenLoader) {
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            Class.forName(packageName + ".Tables", false, codegenLoader);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(
                "jOOQ codegen produced no `Tables` class for schema '" + schemaName
                + "' (expected " + packageName + ".Tables). Set `<tables>true</tables>` in the"
                + " jOOQ codegen configuration; graphitron's catalog resolution depends on the"
                + " generated Tables constants and refuses to start when they are absent.");
        }
    }

    /**
     * Find a table by its SQL name, accepting both unqualified ({@code "film"}) and qualified
     * ({@code "public.film"}) values. Matching is case-insensitive on both halves (consistent
     * with {@link #findColumn}). Qualified values never surface {@link TableResolution.Ambiguous};
     * qualification eliminates that branch by construction, so only collision sites are forced
     * to qualify.
     */
    public TableResolution findTable(String sqlName) {
        return parseQualifiedTableName(sqlName)
            .map(qn -> qn.isQualified()
                ? findTable(qn.schema().get(), qn.table())
                    .<TableResolution>map(TableResolution.Resolved::new)
                    .orElseGet(TableResolution.NotInCatalog::new)
                : resolveUnqualified(qn.table()))
            .orElseGet(TableResolution.NotInCatalog::new);
    }

    private TableResolution resolveUnqualified(String unqualifiedSqlName) {
        var matches = findUnqualifiedTable(unqualifiedSqlName);
        return switch (matches.size()) {
            case 0 -> new TableResolution.NotInCatalog();
            case 1 -> new TableResolution.Resolved(matches.get(0));
            default -> new TableResolution.Ambiguous(matches.stream()
                .map(e -> e.table().getSchema().getName())
                .toList());
        };
    }

    /**
     * Table-within-schema lookup for callers that already hold a resolved schema name.
     * Returns empty when the schema is not in the catalog or the table does not exist in it;
     * both halves are matched case-insensitively.
     */
    public Optional<TableEntry> findTable(String schemaSqlName, String tableSqlName) {
        if (catalog == null) return Optional.empty();
        return catalog.schemaStream()
            .filter(s -> s.getName().equalsIgnoreCase(schemaSqlName))
            .findFirst()
            .flatMap(s -> entriesIn(s)
                .filter(e -> e.table().getName().equalsIgnoreCase(tableSqlName))
                .findFirst());
    }

    /**
     * Class-keyed lookup: returns the entry whose generated jOOQ table class is the given class.
     * Each table's generated class is uniquely owned by its schema, so class identity maps to
     * exactly one catalog entry across the whole schema set. Comparison is exact class identity
     * ({@code ==}), not assignability; wildcard types ({@code Table<?>}) and non-table classes
     * are caller responsibility. Empty when the catalog is unavailable or nothing matches.
     */
    public Optional<TableEntry> findTableByClass(Class<?> jooqTableClass) {
        if (catalog == null || jooqTableClass == null) return Optional.empty();
        return catalog.schemaStream()
            .flatMap(this::entriesIn)
            .filter(e -> e.table().getClass() == jooqTableClass)
            .findFirst();
    }

    /**
     * The entry a {@link TableRef} was built from, found by its generated table class name
     * ({@link TableRef#tableClassName()}) across every schema: the string form of
     * {@link #findTableByClass}, for a consumer past the parse boundary that holds the ref and not
     * the loaded class. Unlike {@link #findTable(String)} on the ref's bare
     * {@link TableRef#tableName()}, this never collapses two schemas' same-named tables, since each
     * generated class belongs to one schema. Empty only when no generated table has that class
     * name, which a catalog-built ref never meets.
     */
    public Optional<TableEntry> findTable(TableRef ref) {
        if (catalog == null || ref == null || ref.tableClassName() == null) return Optional.empty();
        return catalog.schemaStream()
            .flatMap(this::entriesIn)
            .filter(e -> ref.tableClassName().equals(e.tableClassName()))
            .findFirst();
    }

    /**
     * Resolves a {@code @routine(name:)} value against the catalog as a table-valued read function.
     * jOOQ models such a function as a first-class catalog {@code Table<R>} tagged
     * {@code TableOptions.function()}, plus a convenience method on the schema's global
     * {@code Routines} class that returns the configured table for use in {@code FROM}. This resolves
     * both: the result table (so the caller binds the existing {@code @table} return-type machinery)
     * and the {@code Routines}-class call surface with the routine's IN parameters in declaration
     * order. Outcomes are the {@link RoutineResolution} arms, documented there.
     */
    public RoutineResolution resolveTableValuedFunction(String routineName) {
        var resolution = findTable(routineName);
        if (!(resolution instanceof TableResolution.Resolved r)) {
            var nonTableValued = findNonTableValuedRoutine(routineName);
            return nonTableValued != null ? nonTableValued : new RoutineResolution.NotInCatalog();
        }
        var entry = r.entry();
        var table = entry.table();
        if (!table.getOptions().type().isFunction()) {
            return new RoutineResolution.NotATableValuedFunction();
        }

        String schemaPackage = table.getSchema().getClass().getPackageName();
        Class<?> routinesClass = routinesClassOf(table);
        if (routinesClass == null) {
            return new RoutineResolution.NoConvenienceMethod(
                "no generated Routines class at " + schemaPackage + ".Routines");
        }

        var method = tableFormMethodOf(routinesClass, table);
        if (method == null) {
            return new RoutineResolution.NoConvenienceMethod(
                "no table-form convenience method returning " + table.getClass().getName()
                + " on " + routinesClass.getName());
        }

        var params = Arrays.stream(method.getParameters())
            .map(p -> new RoutineParam(p.getName(), p.getType().getCanonicalName()))
            .toList();
        return new RoutineResolution.Resolved(
            routinesClass.getCanonicalName(), method.getName(), params, entry.toTableRef(routineName));
    }

    /** The generated {@code Routines} class beside the table's schema, or null when there is none. */
    private Class<?> routinesClassOf(Table<?> table) {
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            return Class.forName(
                table.getSchema().getClass().getPackageName() + ".Routines", true, codegenLoader);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    /**
     * The table-form convenience overload for a table-valued function: the one returning the
     * function's table class with value parameters rather than {@code org.jooq.Field} expressions.
     * Those two filters are what skip the {@code Field}-expression overload and the
     * {@code Configuration}-first {@code Result<...>} execute form, which describe the same routine
     * with different parameter lists.
     *
     * @return the method, or null when the generated class carries no such overload
     */
    private static java.lang.reflect.Method tableFormMethodOf(Class<?> routinesClass, Table<?> table) {
        return Arrays.stream(routinesClass.getMethods())
            .filter(m -> m.getReturnType() == table.getClass())
            .filter(m -> Arrays.stream(m.getParameterTypes())
                .noneMatch(org.jooq.Field.class::isAssignableFrom))
            .findFirst()
            .orElse(null);
    }

    /**
     * The call surface of a table-valued function, read off a resolved table rather than a written
     * name. The table-scoped counterpart to {@link #resolveTableValuedFunction(String)}, standing to
     * it as {@link #candidateKeys(Table)} stands to {@link #candidateKeys(String)}: a caller already
     * holding the table (the catalog census does) has nothing to gain from a name lookup that would
     * re-run {@link #findTable} and collapse a function name two schemas both declare.
     *
     * <p>Returns values rather than emit vocabulary, {@link RoutineParam} carrying javapoet where
     * this carries the type's own name, so the facts can cross into a relation. A table the
     * generated model exposes no call surface for yields a record with null class and method names
     * and no parameters, which is a different answer from a routine that genuinely takes none.
     */
    public RoutineCallFacts routineCallFactsOf(Table<?> table) {
        Class<?> routinesClass = table.getSchema() == null ? null : routinesClassOf(table);
        var method = routinesClass == null ? null : tableFormMethodOf(routinesClass, table);
        if (method == null) {
            return new RoutineCallFacts(null, null, List.of());
        }
        return new RoutineCallFacts(routinesClass.getName(), method.getName(),
            Arrays.stream(method.getParameters())
                .map(p -> new RoutineParamFacts(p.getName(), p.getType().getName()))
                .toList());
    }

    /**
     * Every generated routine that is no table, as the call surface jOOQ gives it: a procedure, or a
     * scalar or void function, called through the {@code Routines} class's {@code Configuration}-first
     * method. The table census cannot see these, a table-valued function being the only routine it
     * reaches, so this reads the {@code Routines} class of each schema and pairs each such method with
     * its generated {@code Routine} class, which carries the SQL name, the IN parameters' SQL names
     * and whether a value comes back.
     *
     * <p>A SQL name that two methods share is dropped, both: the store keys a routine by its name, so
     * keeping either would pick an overload the parameters never chose. A method whose routine class is
     * not where jOOQ's default naming puts it is skipped, which is a probe miss rather than a guess.
     */
    public List<ExecutableRoutineFacts> executableRoutineFacts() {
        if (catalog == null) {
            return List.of();
        }
        var found = new ArrayList<ExecutableRoutineFacts>();
        catalog.schemaStream().forEach(schema -> found.addAll(executableRoutinesIn(schema)));
        return List.copyOf(found);
    }

    private List<ExecutableRoutineFacts> executableRoutinesIn(Schema schema) {
        String schemaPackage = schema.getClass().getPackageName();
        Class<?> routinesClass;
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            routinesClass = Class.forName(schemaPackage + ".Routines", true, codegenLoader);
        } catch (ClassNotFoundException | LinkageError e) {
            return List.of();
        }
        var bySqlName = new LinkedHashMap<String, List<ExecutableRoutineFacts>>();
        for (var method : routinesClass.getMethods()) {
            if (!java.lang.reflect.Modifier.isStatic(method.getModifiers())
                    || method.getParameterCount() == 0
                    || method.getParameterTypes()[0] != org.jooq.Configuration.class
                    || org.jooq.Result.class.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            var facts = executableRoutineOf(schema, schemaPackage, routinesClass, method);
            if (facts != null) {
                bySqlName.computeIfAbsent(facts.sqlName(), k -> new ArrayList<>()).add(facts);
            }
        }
        return bySqlName.values().stream().filter(group -> group.size() == 1)
            .map(List::getFirst).toList();
    }

    private ExecutableRoutineFacts executableRoutineOf(Schema schema, String schemaPackage,
                                                       Class<?> routinesClass,
                                                       java.lang.reflect.Method method) {
        String name = method.getName();
        String routineClass = schemaPackage + ".routines." + Character.toUpperCase(name.charAt(0))
            + name.substring(1);
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            Class<?> c = Class.forName(routineClass, true, codegenLoader);
            if (!org.jooq.Routine.class.isAssignableFrom(c)) {
                return null;
            }
            var routine = (org.jooq.Routine<?>) c.getDeclaredConstructor().newInstance();
            var in = routine.getInParameters();
            var parameters = method.getParameters();
            if (parameters.length - 1 != in.size()) {
                return null;
            }
            var facts = new ArrayList<ExecutableParamFacts>();
            for (int i = 0; i < in.size(); i++) {
                var p = parameters[i + 1];
                facts.add(new ExecutableParamFacts(in.get(i).getName(), p.getName(),
                    p.getType().getName()));
            }
            return new ExecutableRoutineFacts(schema.getName(), schemaPackage, routine.getName(),
                routine.getReturnParameter() != null, routinesClass.getName(), name, facts);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    /**
     * One routine that is no table, reduced to values: where it lives, what the database calls it and
     * how jOOQ calls it. {@code parameters} are the IN parameters in declaration order, the
     * {@code Configuration} the method takes first not among them.
     */
    public record ExecutableRoutineFacts(String schemaName, String schemaPackage, String sqlName,
                                         boolean returnsValue, String routinesClassFqn,
                                         String methodName, List<ExecutableParamFacts> parameters) {
        public ExecutableRoutineFacts { parameters = List.copyOf(parameters); }
    }

    /**
     * One IN parameter of an executable routine: the database's own name, the reflected Java name of
     * the method parameter (so {@code arg0} unless jOOQ's output was compiled with
     * {@code -parameters}) and the Java type the method takes.
     */
    public record ExecutableParamFacts(String sqlName, String javaName, String bindingType) {}

    /**
     * A table-valued function's generated call surface reduced to values: the {@code Routines}
     * class and method the parameters belong to, and those parameters in declaration order. Both
     * names are null when the generated model exposes no such method.
     */
    public record RoutineCallFacts(String routinesClassFqn, String methodName,
                                   List<RoutineParamFacts> parameters) {
        public RoutineCallFacts { parameters = List.copyOf(parameters); }
    }

    /**
     * One IN parameter of a generated call surface. {@code javaName} is reflected, so it reads
     * {@code arg0} unless the consumer compiled their jOOQ output with {@code -parameters}; the
     * generator's {@code @routine(argMapping:)} matching already depends on that flag.
     */
    public record RoutineParamFacts(String javaName, String bindingType) {}

    /**
     * Probe behind {@link #resolveTableValuedFunction(String)}'s not-a-table path: looks for a
     * generated routine class matching {@code routineName} in each schema's {@code routines}
     * sub-package (scoped to the named schema when the value is qualified). jOOQ generates one
     * class per database routine there under its default PascalCase naming strategy; the loaded
     * candidate is verified by instantiating it and comparing {@link org.jooq.Routine#getName()}
     * against the SQL name, so a naming-strategy mismatch degrades to a probe miss (the caller
     * falls back to {@link RoutineResolution.NotInCatalog}), never a false positive.
     *
     * @return the populated {@link RoutineResolution.NonTableValuedRoutine} arm, or {@code null}
     *         when no schema carries a generated routine by that name
     */
    private RoutineResolution.NonTableValuedRoutine findNonTableValuedRoutine(String routineName) {
        if (catalog == null) return null;
        var qn = parseQualifiedTableName(routineName).orElse(null);
        if (qn == null) return null;
        String routineClassName = pascalCase(qn.table());
        return catalog.schemaStream()
            .filter(s -> qn.schema().map(sch -> s.getName().equalsIgnoreCase(sch)).orElse(true))
            .map(s -> {
                String candidateClass = s.getClass().getPackageName() + ".routines." + routineClassName;
                try {
                    // nameability: exempt (jOOQ catalog class, read through the catalog)
                    Class<?> c = Class.forName(candidateClass, true, codegenLoader);
                    if (!org.jooq.Routine.class.isAssignableFrom(c)) return null;
                    var routine = (org.jooq.Routine<?>) c.getDeclaredConstructor().newInstance();
                    if (!routine.getName().equalsIgnoreCase(qn.table())) return null;
                    return new RoutineResolution.NonTableValuedRoutine(
                        "'" + routineName + "' exists as a database routine (" + candidateClass
                        + ") but is not table-valued — no RETURNS TABLE(...) form, so jOOQ exposes "
                        + "it through the Routines call surface rather than as a catalog table");
                } catch (ReflectiveOperationException | LinkageError e) {
                    return null;
                }
            })
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    }

    /**
     * jOOQ's default naming transform for generated routine classes: underscore-separated SQL
     * segments become capitalized PascalCase segments ({@code rental_count_for_customer} to
     * {@code RentalCountForCustomer}). Only used to form the probe candidate in
     * {@link #findNonTableValuedRoutine}, where the {@code getName()} verification makes a
     * transform miss harmless.
     */
    private static String pascalCase(String sqlName) {
        var sb = new StringBuilder(sqlName.length());
        boolean upper = true;
        for (char ch : sqlName.toCharArray()) {
            if (ch == '_' || ch == ' ' || ch == '-') {
                upper = true;
                continue;
            }
            sb.append(upper ? Character.toUpperCase(ch) : ch);
            upper = false;
        }
        return sb.toString();
    }

    /**
     * True when {@code sqlName} resolves to a table-valued function's result table
     * ({@code TableOptions.function()}). The keying gate: an FK-less routine result cannot
     * key a hop through the FK machinery, so a {@code {table:}} path element whose current source
     * is one derives the name-matched key instead (see
     * {@code BuildContext.synthesizeNameMatchedJoin}). False for unresolved names; the caller's
     * ordinary unknown-table handling fires there.
     */
    public boolean isTableValuedFunction(String sqlName) {
        return findTable(sqlName) instanceof TableResolution.Resolved r
            && r.entry().table().getOptions().type().isFunction();
    }

    /**
     * Enumerate every table in the catalog as a {@link TableEntry}, in schema-then-table order
     * (the generated {@code Tables} class field order within each schema). Returns the live
     * {@link Table} handles; callers must consume them within the same build pass and never
     * retain them past the codegen loader's lifetime.
     */
    public List<TableEntry> allTableEntries() {
        return tablesClassEntries().stream().flatMap(t -> t.entries().stream()).toList();
    }

    /**
     * One schema's {@code Tables} class and the tables enumerated through it, in its field order.
     * A table is found only through its schema's {@code Tables} class, so a table always comes with
     * the class that named it.
     */
    public record TablesClassEntries(String tablesClassFqn, List<TableEntry> entries) {

        public TablesClassEntries {
            entries = List.copyOf(entries);
        }
    }

    /**
     * Every table in the catalog grouped under the generated {@code Tables} class it was enumerated
     * through, in schema order, the per-schema sibling of {@link #allTableEntries}. The class is
     * resolved by loading it off the codegen classpath, never by concatenating a configured package,
     * the two diverging under multi-schema layouts where each schema's {@code Tables} sits in that
     * schema's own package. It is what capture records as a schema's constants class: a
     * {@code Tables} name is reachable only while the codegen loader is open, so it is captured or
     * it is guessed later. A schema publishing no {@code Tables} class enumerates no table and is
     * left out, which the construction precondition {@link #verifyTablesClassPresent} rules out in
     * a live catalog anyway.
     */
    public List<TablesClassEntries> tablesClassEntries() {
        if (catalog == null) return List.of();
        return catalog.schemaStream()
            .flatMap(schema -> tablesClass(schema).stream()
                .map(cls -> new TablesClassEntries(cls.getName(), entriesOf(cls))))
            .toList();
    }

    private List<TableEntry> findUnqualifiedTable(String unqualifiedSqlName) {
        if (catalog == null) return List.of();
        return catalog.schemaStream()
            .flatMap(s -> entriesIn(s)
                .filter(e -> e.table().getName().equalsIgnoreCase(unqualifiedSqlName)))
            .toList();
    }

    private java.util.stream.Stream<TableEntry> entriesIn(Schema schema) {
        return tablesClass(schema).stream().flatMap(cls -> entriesOf(cls).stream());
    }

    private List<TableEntry> entriesOf(Class<?> tablesClass) {
        return Arrays.stream(tablesClass.getFields())
            .filter(f -> Table.class.isAssignableFrom(f.getType()))
            .map(f -> new TableEntry(f.getName(), (Table<?>) fieldValue(f), this))
            .toList();
    }

    /**
     * Parses a {@code @table(name:)} directive value into schema and table components.
     * Splits on the first {@code .}: {@code "public.film"} → schema {@code "public"}, table
     * {@code "film"}; {@code "film"} → schema empty, table {@code "film"}.
     *
     * <p>Returns empty for malformed input: {@code null}, blank, {@code "film."}, or
     * {@code ".film"}. Both halves must be non-empty when a {@code .} is present;
     * quoted-identifier syntax with literal dots ({@code "my.schema"."weird.table"}) is out
     * of scope and parses as malformed (the unmatched quote leaves a blank half).
     *
     * <p>Inputs with multiple dots ({@code "a.b.c"}) parse as schema {@code "a"}, table
     * {@code "b.c"}; the resulting two-arg lookup will return empty because PostgreSQL
     * identifiers can't contain unquoted dots, so the classifier routes such values to
     * {@code GraphitronType.UnclassifiedType}.
     */
    public static Optional<QualifiedTableName> parseQualifiedTableName(String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        int dotIdx = value.indexOf('.');
        if (dotIdx < 0) {
            return Optional.of(new QualifiedTableName(Optional.empty(), value));
        }
        String schema = value.substring(0, dotIdx);
        String table = value.substring(dotIdx + 1);
        if (schema.isBlank() || table.isBlank()) return Optional.empty();
        return Optional.of(new QualifiedTableName(Optional.of(schema), table));
    }

    /**
     * A {@code @table(name:)} directive value parsed into its (optional schema, table) pair.
     * {@code schema} is empty for unqualified values; both halves are case-preserved from the
     * input so error messages can echo what the user wrote.
     */
    public record QualifiedTableName(Optional<String> schema, String table) {
        public boolean isQualified() {
            return schema.isPresent();
        }
    }

    /**
     * Parses a {@code @reference(key:)} directive value into schema and constraint-name components,
     * the FK-namespace sibling of {@link #parseQualifiedTableName(String)}. Splits on the first
     * {@code .}: {@code "multischema_a.note_event_fk"} → schema {@code "multischema_a"}, name
     * {@code "note_event_fk"}; {@code "note_event_fk"} → schema empty, name {@code "note_event_fk"}.
     *
     * <p>Returns empty for malformed input: {@code null}, blank, {@code "note_event_fk."}, or
     * {@code ".note_event_fk"} (both halves must be non-empty when a {@code .} is present). Author
     * sites treat a malformed value as unqualified (they pass the raw string on as the bare name),
     * so a stray-dot value degrades to the ordinary {@link RoutineResolution.NotInCatalog} rejection.
     *
     * <p>A quoted PostgreSQL identifier can technically carry a {@code .} in a constraint name,
     * but a dot signals a schema qualifier here, matching the {@code @table} dot-grammar (the
     * jOOQ Java-constant namespace uses {@code __}). A distinct record (not reusing
     * {@link QualifiedTableName}) keeps the two grammars independently evolvable.
     */
    public static Optional<QualifiedForeignKeyName> parseQualifiedForeignKeyName(String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        int dotIdx = value.indexOf('.');
        if (dotIdx < 0) {
            return Optional.of(new QualifiedForeignKeyName(Optional.empty(), value));
        }
        String schema = value.substring(0, dotIdx);
        String name = value.substring(dotIdx + 1);
        if (schema.isBlank() || name.isBlank()) return Optional.empty();
        return Optional.of(new QualifiedForeignKeyName(Optional.of(schema), name));
    }

    /**
     * A {@code @reference(key:)} directive value parsed into its (optional schema, constraint name)
     * pair. {@code schema} is empty for unqualified values; both halves are case-preserved from the
     * input so error messages can echo what the author wrote. The qualifier binds the FK-holder
     * (child / referencing) schema, which is where jOOQ's generated {@code Keys} class declares the
     * constraint; see {@link #findForeignKey(String, String, String)}.
     */
    public record QualifiedForeignKeyName(Optional<String> schema, String name) {
        public boolean isQualified() {
            return schema.isPresent();
        }
    }

    /**
     * Returns the SQL names of all tables known to the catalog, in the order they appear in the
     * generated {@code Tables} class. Used to build candidate hints in error messages.
     */
    public java.util.List<String> allTableSqlNames() {
        if (catalog == null) return java.util.List.of();
        return catalog.schemaStream()
            .flatMap(schema -> tablesClass(schema).stream())
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> Table.class.isAssignableFrom(f.getType()))
            .map(f -> ((Table<?>) fieldValue(f)).getName())
            .toList();
    }

    /**
     * Returns the SQL constraint names of all foreign keys known to the catalog.
     * Used to build candidate hints when a {@code @reference(key:)} name cannot be resolved.
     */
    public java.util.List<String> allForeignKeySqlNames() {
        if (catalog == null) return java.util.List.of();
        return catalog.schemaStream()
            .flatMap(schema -> schema.getTables().stream())
            .flatMap(table -> table.getReferences().stream())
            .map(fk -> fk.getName())
            .toList();
    }

    /**
     * Returns the jOOQ-generated Java constant names (the {@code TABLE__CONSTRAINT} field names in
     * each schema's {@code Keys} class) of all foreign keys known to the catalog. Companion to
     * {@link #allForeignKeySqlNames()}: {@link #findForeignKey(String, String)} resolves keys in either
     * namespace, so a candidate hint must be able to render in either to match the form a schema
     * author used in {@code @reference(key:)}.
     */
    public java.util.List<String> allForeignKeyConstantNames() {
        if (catalog == null) return java.util.List.of();
        return catalog.schemaStream()
            .flatMap(schema -> keysClass(schema).stream())
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> ForeignKey.class.isAssignableFrom(f.getType()))
            .map(Field::getName)
            .toList();
    }

    /**
     * Returns all foreign keys with an endpoint on {@code tableSqlName}, in either direction (the
     * table is the FK source or the referenced key side; case-insensitive). Used to scope a
     * {@code @reference(key:)} candidate hint to the FKs that are actually valid at a given path
     * position, rather than ranking the author's typo against every FK in the catalog. Returns an
     * empty list when the catalog is unavailable or {@code tableSqlName} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public List<ForeignKey<?, ?>> foreignKeysTouchingTable(String tableSqlName) {
        if (catalog == null || tableSqlName == null) return List.of();
        return (List<ForeignKey<?, ?>>) (List<?>) catalog.schemaStream()
            .flatMap(schema -> schema.getTables().stream())
            .flatMap(table -> table.getReferences().stream())
            .filter(fk -> fk.getTable().getName().equalsIgnoreCase(tableSqlName)
                || fk.getKey().getTable().getName().equalsIgnoreCase(tableSqlName))
            .toList();
    }

    /**
     * Returns the jOOQ record class for the table with the given SQL name, or empty when the
     * table cannot be found or the catalog is unavailable. The returned class is whatever
     * {@link org.jooq.Table#getRecordType()} returns for the matching table, typically the
     * generated {@code *Record} class.
     */
    public Optional<Class<?>> findRecordClass(String tableSqlName) {
        return switch (findTable(tableSqlName)) {
            case TableResolution.Resolved r -> Optional.of(r.entry().table().getRecordType());
            case TableResolution.NotInCatalog n -> Optional.empty();
            case TableResolution.Ambiguous a -> Optional.empty();
        };
    }

    /**
     * Find a table by its jOOQ record class. Returns the table whose
     * {@link org.jooq.Table#getRecordType()} equals {@code recordClass}, or empty when no match
     * is found (e.g. the record comes from a different catalog).
     */
    public Optional<TableEntry> findTableByRecordClass(Class<?> recordClass) {
        if (catalog == null) return Optional.empty();
        return catalog.schemaStream()
            .flatMap(schema -> tablesClass(schema).stream())
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> Table.class.isAssignableFrom(f.getType()))
            .map(f -> new TableEntry(f.getName(), (Table<?>) fieldValue(f), this))
            .filter(e -> e.table().getRecordType().equals(recordClass))
            .findFirst();
    }

    /**
     * Scoped, sealed foreign-key lookup by name. The result is a {@link ForeignKeyLookup} so a
     * cross-schema constraint-name collision reaches author-facing call sites as a typed
     * {@link ForeignKeyLookup.Ambiguous} rejection instead of collapsing into "not found" or a
     * silent first-hit; the collision is exactly the wrong-join hazard this surfaces.
     *
     * <p>Matching is dual-namespace: first the SQL constraint name
     * (e.g. {@code "film_language_id_fkey"}), then, only if that finds nothing, the jOOQ-generated
     * Java constant name (e.g. {@code "FILM__FILM_LANGUAGE_ID_FKEY"}) via the {@code Keys} class.
     * Both are case-insensitive.
     *
     * <p>{@code sourceSqlName} (nullable) scopes the candidate set. When it resolves through
     * {@link #findTable(String)} to a single catalog table, candidates are filtered to the FKs
     * that touch that table (class identity via {@link #foreignKeyTouchesTable}), so a cross-schema
     * collision disambiguates naturally to the one FK on the author's table. When it is
     * {@code null}, does not resolve, or a residual collision survives scoping,
     * {@link ForeignKeyLookup.Ambiguous} names the colliding schemas.
     *
     * <p>Two-arg form: no author schema qualifier; delegates to
     * {@link #findForeignKey(String, String, String)} with a {@code null} scope.
     */
    public ForeignKeyLookup findForeignKey(String name, String sourceSqlName) {
        return findForeignKey(name, sourceSqlName, null);
    }

    /**
     * Schema-scoped form of {@link #findForeignKey(String, String)}: adds an author-supplied
     * {@code schemaScope} that a schema-qualified {@code @reference(key:)} value
     * ({@code "multischema_a.note_event_fk"}) feeds after
     * {@link #parseQualifiedForeignKeyName(String)} splits it. The scope binds the FK-holder
     * (child / referencing) schema, matched case-insensitively.
     *
     * <p>Scoping precedence is <em>qualifier hard, source-scope soft</em>, reflecting provenance:
     * an author {@code schema.} qualifier is stated intent, so if it eliminates every candidate
     * the result is {@link ForeignKeyLookup.NotInCatalog} for that schema, never a fallback to the
     * unscoped set; source-scoping is derived context ("I'm standing on table T") and narrows only
     * when it leaves something. Two or more same-named FKs <em>within</em> the named schema (legal
     * in PostgreSQL, constraint names are table-scoped) can therefore still land in
     * {@link ForeignKeyLookup.Ambiguous} when the soft scope fails to narrow.
     */
    public ForeignKeyLookup findForeignKey(String name, String sourceSqlName, String schemaScope) {
        return findForeignKey(name, sourceSqlName, schemaScope, null);
    }

    /**
     * {@link #findForeignKey(String, String, String)} for an element that names a table beside the
     * key: {@code landingSqlName} is hard, stated intent, so of the keys the name answers only those
     * between {@code sourceSqlName} and that table are candidates. {@code null} where none is named.
     */
    @SuppressWarnings("unchecked")
    public ForeignKeyLookup findForeignKey(String name, String sourceSqlName, String schemaScope,
                                           String landingSqlName) {
        if (catalog == null) return new ForeignKeyLookup.NotInCatalog();
        List<ForeignKey<?, ?>> bySql = (List<ForeignKey<?, ?>>) (List<?>) catalog.schemaStream()
            .flatMap(schema -> schema.getTables().stream())
            .flatMap(table -> table.getReferences().stream())
            .filter(fk -> fk.getName().equalsIgnoreCase(name))
            .toList();
        List<ForeignKey<?, ?>> candidates = bySql.isEmpty()
            ? (List<ForeignKey<?, ?>>) (List<?>) catalog.schemaStream()
                .flatMap(schema -> keysClass(schema).stream())
                .flatMap(cls -> Arrays.stream(cls.getFields()))
                .filter(f -> ForeignKey.class.isAssignableFrom(f.getType()))
                .filter(f -> f.getName().equalsIgnoreCase(name))
                .map(f -> (ForeignKey<?, ?>) fieldValue(f))
                .toList()
            : bySql;
        if (candidates.isEmpty()) return new ForeignKeyLookup.NotInCatalog();
        if (schemaScope != null) {
            // Qualifier is hard: an author scope that eliminates every candidate is NotInCatalog for
            // that schema, not a fallback to the unscoped set. Schema names are unique in the catalog
            // by construction, so this is an exact filter on a non-colliding namespace.
            candidates = candidates.stream()
                .filter(fk -> fk.getTable().getSchema().getName().equalsIgnoreCase(schemaScope))
                .toList();
            if (candidates.isEmpty()) return new ForeignKeyLookup.NotInCatalog();
        }
        if (sourceSqlName != null && landingSqlName != null) {
            var between = findForeignKeysBetweenTables(sourceSqlName, landingSqlName);
            candidates = candidates.stream().filter(between::contains).toList();
            if (candidates.isEmpty()) return new ForeignKeyLookup.NotInCatalog();
        }
        if (sourceSqlName != null) {
            var scoped = candidates.stream()
                .filter(fk -> foreignKeyTouchesTable(fk, sourceSqlName))
                .toList();
            if (!scoped.isEmpty()) candidates = scoped;
        }
        var distinct = candidates.stream().distinct().toList();
        if (distinct.size() == 1) return new ForeignKeyLookup.Resolved(distinct.get(0));
        List<String> schemas = distinct.stream()
            .map(fk -> fk.getTable().getSchema().getName())
            .distinct()
            .sorted()
            .toList();
        return new ForeignKeyLookup.Ambiguous(schemas);
    }

    /**
     * Scoped, sealed primary-key lookup by name: the {@code @reference(key:)} sibling of
     * {@link #findForeignKey(String, String, String)} for an element naming a table's own primary
     * key. The same dual namespace (first the SQL constraint name, e.g. {@code "film_pkey"}, then,
     * only if that finds nothing, the jOOQ-generated {@code Keys} constant, e.g.
     * {@code "FILM_PKEY"}), both case-insensitive, and the same scoping precedence: the author's
     * {@code schemaScope} qualifier is hard and binds the key's table's schema, {@code sourceSqlName}
     * is soft and narrows only when it leaves something.
     */
    public PrimaryKeyLookup findPrimaryKey(String name, String sourceSqlName, String schemaScope) {
        if (catalog == null) return new PrimaryKeyLookup.NotInCatalog();
        List<org.jooq.UniqueKey<?>> primaryKeys = catalog.schemaStream()
            .flatMap(schema -> schema.getTables().stream())
            .<org.jooq.UniqueKey<?>>map(Table::getPrimaryKey)
            .filter(Objects::nonNull)
            .toList();
        List<org.jooq.UniqueKey<?>> bySql = primaryKeys.stream()
            .filter(pk -> pk.getName().equalsIgnoreCase(name))
            .toList();
        List<org.jooq.UniqueKey<?>> candidates = bySql.isEmpty()
            ? catalog.schemaStream()
                .flatMap(schema -> keysClass(schema).stream())
                .flatMap(cls -> Arrays.stream(cls.getFields()))
                .filter(f -> org.jooq.UniqueKey.class.isAssignableFrom(f.getType()))
                .filter(f -> f.getName().equalsIgnoreCase(name))
                .map(f -> fieldValue(f))
                .filter(v -> primaryKeys.stream().anyMatch(pk -> pk == v))
                .<org.jooq.UniqueKey<?>>map(v -> (org.jooq.UniqueKey<?>) v)
                .toList()
            : bySql;
        if (candidates.isEmpty()) return new PrimaryKeyLookup.NotInCatalog();
        if (schemaScope != null) {
            candidates = candidates.stream()
                .filter(pk -> pk.getTable().getSchema().getName().equalsIgnoreCase(schemaScope))
                .toList();
            if (candidates.isEmpty()) return new PrimaryKeyLookup.NotInCatalog();
        }
        if (sourceSqlName != null) {
            Optional<Class<?>> resolved = findTable(sourceSqlName).asEntry().map(e -> e.table().getClass());
            var scoped = candidates.stream()
                .filter(pk -> endpointMatches(pk.getTable(), sourceSqlName, resolved))
                .toList();
            if (!scoped.isEmpty()) candidates = scoped;
        }
        var distinct = candidates.stream().distinct().toList();
        if (distinct.size() == 1) return new PrimaryKeyLookup.Resolved(distinct.get(0));
        List<String> schemas = distinct.stream()
            .map(pk -> pk.getTable().getSchema().getName())
            .distinct()
            .sorted()
            .toList();
        return new PrimaryKeyLookup.Ambiguous(schemas);
    }

    /**
     * The primary key's name of the table {@code tableSqlName} names, in the namespace an author
     * attempt is spelled in: the jOOQ {@code Keys} constant when {@code constantNamespace}, the SQL
     * constraint name otherwise. Empty when the table does not resolve or has no primary key.
     * Feeds the candidate hint of an unresolved {@code @reference(key:)} on a same-table field.
     */
    public Optional<String> primaryKeyName(String tableSqlName, boolean constantNamespace) {
        return findTable(tableSqlName).asEntry()
            .map(te -> te.table().getPrimaryKey())
            .filter(Objects::nonNull)
            .map(pk -> constantNamespace ? primaryKeyConstantName(pk).orElse(pk.getName()) : pk.getName());
    }

    /**
     * The jOOQ {@code Keys} constant naming {@code pk}, by reference identity over the key's own
     * schema's {@code Keys} class, as {@link #findForeignKeyRef} resolves a foreign key's.
     */
    public Optional<String> primaryKeyConstantName(org.jooq.UniqueKey<?> pk) {
        if (catalog == null) return Optional.empty();
        return keysClass(pk.getTable().getSchema()).stream()
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> org.jooq.UniqueKey.class.isAssignableFrom(f.getType()))
            .filter(f -> fieldValue(f) == pk)
            .map(Field::getName)
            .findFirst();
    }

    /**
     * Returns the Java constant name (e.g. {@code "FK_FILM__FILM_LANGUAGE_ID_FKEY"}) of a foreign
     * key in the generated {@code Keys} class, given the jOOQ {@link ForeignKey} instance
     * (resolved by class identity via {@link #findForeignKeyRef}, not by re-looking-up the
     * bare SQL name). A message offers it to an author who wrote a key in that spelling.
     *
     * <p>Returns empty when the catalog or Keys class is not available (e.g. unit tests that do
     * not depend on jOOQ codegen output) or when the FK is not in the catalog.
     */
    public Optional<String> fkJavaConstantName(ForeignKey<?, ?> fk) {
        return findForeignKeyRef(fk).asRef().map(ForeignKeyRef::constantName);
    }

    /**
     * Resolves a jOOQ {@link ForeignKey} instance into a typed {@link ForeignKeyRef} carrying the
     * schema-correct {@code Keys} class name together with the Java constant name, by
     * <em>reference identity</em>. Scans only the {@code Keys} class of the FK-holder schema
     * (the schema of {@code fk.getTable()}) and matches the constant whose value {@code == fk}.
     * jOOQ's generated {@link Table#getReferences()} returns the same {@code Keys.FK_*} singletons,
     * so identity holds for every FK that flows out of the catalog; that singleton assumption is
     * an invariant whose named enforcer is {@code JooqCatalogMultiSchemaTest.findForeignKeyRef_*}.
     * No name matching anywhere, so a constraint name colliding across schemas cannot mis-resolve.
     *
     * <p>The keys class is read from the live {@link Class} of the matching FK constant, so
     * multi-schema codegen layouts produce schema-segmented FQNs (e.g. {@code multischema_a.Keys})
     * without any caller-side derivation.
     */
    public ForeignKeyResolution findForeignKeyRef(ForeignKey<?, ?> fk) {
        if (catalog == null) return new ForeignKeyResolution.NotInCatalog();
        return keysClass(fk.getTable().getSchema()).stream()
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> ForeignKey.class.isAssignableFrom(f.getType()))
            .filter(f -> fieldValue(f) == fk)
            .map(f -> new ForeignKeyRef(
                fk.getName(),
                f.getDeclaringClass().getCanonicalName(),
                f.getName()))
            .findFirst()
            .<ForeignKeyResolution>map(ForeignKeyResolution.Resolved::new)
            .orElseGet(ForeignKeyResolution.NotInCatalog::new);
    }

    /**
     * True when {@code sourceSqlName} names a catalog table that is an endpoint of {@code fk}
     * (either the FK-child side or the referenced-key side). This is the FK source-side membership
     * predicate the {@code @reference} connection check needs: it answers "does this FK touch the
     * table the author is standing on", regardless of orientation.
     *
     * <p>Comparison is by <em>jOOQ table class identity</em> once {@code sourceSqlName} resolves
     * through {@link #findTable(String)} to a single catalog table (schema-aware, case-insensitive).
     * Class identity is schema-unique by construction (each table's generated class is owned by one
     * schema), so a schema-qualified or case-mismatched {@code @table(name:)} echo
     * ({@code "multischema_a.signal"}, {@code "multischema_a.SIGNAL"}) still matches jOOQ's
     * always-unqualified endpoint, and {@code multischema_a.signal} is told apart from a same-named
     * {@code multischema_b.signal}.
     *
     * <p>Fallback: when {@code sourceSqlName} does not resolve to a single class ({@code Ambiguous}
     * or {@link RoutineResolution.NotInCatalog}), identity cannot fire, so the predicate falls back to a bare
     * {@code equalsIgnoreCase} against the endpoint names, keeping the diagnostic surface for
     * genuinely-unknown or unqualified-ambiguous names.
     */
    public boolean foreignKeyTouchesTable(ForeignKey<?, ?> fk, String sourceSqlName) {
        if (fk == null || sourceSqlName == null) return false;
        Optional<Class<?>> resolved = findTable(sourceSqlName).asEntry().map(e -> e.table().getClass());
        return endpointMatches(fk.getTable(), sourceSqlName, resolved)
            || endpointMatches(fk.getKey().getTable(), sourceSqlName, resolved);
    }

    /**
     * Which end of {@code fk} the source sits on: {@code true} when {@code sourceSqlName} is the
     * FK-child (referencing) side, {@code false} when it is the referenced-key side. This is the FK
     * <em>orientation</em> predicate {@code BuildContext#synthesizeFkJoin} and
     * {@code BuildContext#resolveFkSlots} share to decide join/population direction.
     *
     * <p>Self-referential FKs (both endpoints are the same table, hence the same generated class)
     * cannot be told apart by identity or by name, so the caller's {@code selfRefHint} decides.
     * For non-self-ref FKs the decision is by class identity when {@code sourceSqlName} resolves,
     * and by a bare {@code equalsIgnoreCase} against the FK-child endpoint name otherwise; see
     * {@link #foreignKeyTouchesTable} for the identity-vs-name rationale.
     */
    public boolean foreignKeyOnSource(ForeignKey<?, ?> fk, String sourceSqlName, boolean selfRefHint) {
        if (fk.getTable().getClass() == fk.getKey().getTable().getClass()) {
            return selfRefHint;
        }
        Optional<Class<?>> resolved = findTable(sourceSqlName).asEntry().map(e -> e.table().getClass());
        return endpointMatches(fk.getTable(), sourceSqlName, resolved);
    }

    /**
     * True when {@code endpoint} denotes the table named by {@code sqlName}: by jOOQ table class
     * identity when {@code resolvedClass} is present (the source resolved to a single catalog table),
     * otherwise by the historical bare case-insensitive endpoint-name compare (the source did not
     * resolve). Shared by {@link #foreignKeyTouchesTable}, {@link #foreignKeyOnSource}, and
     * {@link #findForeignKeysBetweenTables} so the resolve-to-identity-or-fall-back-to-name contract
     * lives in exactly one place.
     */
    private static boolean endpointMatches(Table<?> endpoint, String sqlName, Optional<Class<?>> resolvedClass) {
        return resolvedClass
            .map(c -> endpoint.getClass() == c)
            .orElseGet(() -> endpoint.getName().equalsIgnoreCase(sqlName));
    }

    /**
     * Returns all foreign keys that connect {@code tableA} and {@code tableB}, in either direction.
     * A FK is included when one endpoint is {@code tableA} and the other is {@code tableB}.
     * Used to resolve {@code @reference(path: [{table: "..."}])} elements when no explicit FK name
     * is given, and the empty-path FK inference.
     *
     * <p>Each argument is resolved through {@link #findTable(String)} and matched by jOOQ table
     * class identity when it resolves to a single catalog table, falling back to a bare
     * {@code equalsIgnoreCase} against the endpoint names otherwise; see
     * {@link #foreignKeyTouchesTable} for the rationale.
     */
    @SuppressWarnings("unchecked")
    public List<ForeignKey<?, ?>> findForeignKeysBetweenTables(String tableA, String tableB) {
        if (catalog == null) return List.of();
        Optional<Class<?>> classA = findTable(tableA).asEntry().map(e -> e.table().getClass());
        Optional<Class<?>> classB = findTable(tableB).asEntry().map(e -> e.table().getClass());
        return (List<ForeignKey<?, ?>>) (List<?>) catalog.schemaStream()
            .flatMap(schema -> schema.getTables().stream())
            .flatMap(table -> table.getReferences().stream())
            .filter(fk -> {
                Table<?> fkSide  = fk.getTable();
                Table<?> keySide = fk.getKey().getTable();
                return (endpointMatches(fkSide, tableA, classA) && endpointMatches(keySide, tableB, classB))
                    || (endpointMatches(fkSide, tableB, classB) && endpointMatches(keySide, tableA, classA));
            })
            .toList();
    }

    /**
     * Searches for a single outgoing FK from {@code sourceTableSqlName} to
     * {@code targetTableSqlName}, and answers with what the search found rather than with a
     * presence. The success arm carries the resolved jOOQ {@link ForeignKey} rather than its bare
     * constraint name, so the caller can hand it straight to
     * {@code BuildContext#synthesizeFkJoin} by class identity instead of round-tripping through a
     * name re-lookup that would reintroduce cross-schema collision.
     *
     * <p>Directional: only FKs where {@code sourceTableSqlName} is the FK source (not the target)
     * are counted, via the identity-based {@link #foreignKeyOnSource}, so a schema-qualified
     * source is not silently dropped. The FKs the direction filter removes are what
     * {@link OutgoingFkLookup.NoneInDirection} carries, because they are the constraints an author
     * can name to reach the target the other way round.
     */
    public OutgoingFkLookup findOutgoingFkToTable(String sourceTableSqlName, String targetTableSqlName) {
        var between = findForeignKeysBetweenTables(sourceTableSqlName, targetTableSqlName);
        var outgoing = between.stream()
            .filter(fk -> foreignKeyOnSource(fk, sourceTableSqlName, /*selfRefHint=*/true))
            .toList();
        if (outgoing.size() == 1) {
            return new OutgoingFkLookup.Unique(outgoing.get(0));
        }
        if (outgoing.size() > 1) {
            return new OutgoingFkLookup.Ambiguous(outgoing.stream().map(ForeignKey::getName).toList());
        }
        return new OutgoingFkLookup.NoneInDirection(
            between.stream().map(ForeignKey::getName).toList());
    }

    /**
     * Builds and caches a field-name → FK-constraint-name lookup map for all outgoing FKs from
     * {@code sourceTableSqlName}. For each FK three lowercase keys are inserted:
     * <ul>
     *   <li>the raw qualifier lowercased ({@code role + targetTable + "_id"}), matching
     *       {@code @field(name:)} values case-insensitively (e.g. {@code "language_id"});</li>
     *   <li>{@code lowerFirst(qualifier).toLowerCase()}, matching bare singular field names
     *       (e.g. {@code "languageid"});</li>
     *   <li>the plural of the above (e.g. {@code "languageids"}), matching bare list field names
     *       like {@code languageIds: [ID!]}.</li>
     * </ul>
     * The shim arm looks up {@code columnName.toLowerCase()} so SDL case differences never miss.
     * The map is cached; if two FKs on the same source table produce a colliding key (implying
     * duplicate methods in the generated record class) {@link IllegalStateException} is thrown.
     * Returns an empty map when the catalog is unavailable or the table has no outgoing FKs.
     */
    public Map<String, String> buildQualifierMap(String sourceTableSqlName) {
        return qualifierMapCache.computeIfAbsent(sourceTableSqlName, this::doBuildQualifierMap);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> doBuildQualifierMap(String sourceTableSqlName) {
        var tableEntry = findTable(sourceTableSqlName).asEntry();
        if (tableEntry.isEmpty()) return Map.of();
        var result = new HashMap<String, String>();
        for (var fk : (List<ForeignKey<?, ?>>) (List<?>) tableEntry.get().table().getReferences()) {
            var qualifier = localGetQualifier(fk);
            var raw = (generateRolePrefix(fk) + fk.getKey().getTable().getName() + "_id").toLowerCase();
            var camel = lowerFirst(qualifier).toLowerCase();
            for (var key : List.of(raw, camel, camel + "s")) {
                var prev = result.put(key, fk.getName());
                if (prev != null && !prev.equals(fk.getName())) {
                    throw new IllegalStateException(
                        "FK qualifier map collision on key '" + key + "' for table '"
                        + sourceTableSqlName + "': FKs '" + prev + "' and '" + fk.getName()
                        + "' produce the same map key.");
                }
            }
        }
        return Map.copyOf(result);
    }

    /**
     * Returns the UpperCamelCase qualifier that {@code KjerneJooqGenerator.getQualifier} would
     * produce for the FK named {@code fkName} on {@code sourceTableSqlName}
     * (e.g. {@code "LanguageId"} for {@code film_language_id_fkey} on {@code film}).
     * Empty when the FK is not found or does not originate from {@code sourceTableSqlName}.
     */
    public Optional<String> qualifierForFk(String sourceTableSqlName, String fkName) {
        // Scope the lookup by the source table so a constraint name colliding across schemas
        // resolves to this table's FK instead of the first-hit wrong schema. Keeps the Optional
        // contract (non-author-facing): NotInCatalog / Ambiguous both map to empty; scoping makes
        // the collision resolve, so callers' "unreachable" guards stay genuine can't-happens.
        if (!(findForeignKey(fkName, sourceTableSqlName) instanceof ForeignKeyLookup.Resolved r)) {
            return Optional.empty();
        }
        return Optional.of(r.fk())
            .filter(fk -> foreignKeyOnSource(fk, sourceTableSqlName, /*selfRefHint=*/true))
            .map(JooqCatalog::localGetQualifier);
    }

    /**
     * The generated {@code Keys}-class constant name for any key, resolved the same way
     * {@link #findForeignKeyRef} resolves a foreign key: by <em>reference identity</em> over the
     * fields of the {@code Keys} class belonging to the key's own table's schema. Generalized from
     * foreign keys to {@link org.jooq.Key} because {@code sql_constraint} holds unique and primary
     * keys too, and each of those is a {@code Keys} constant an author can name.
     *
     * <p>Identity rather than name matching, for the reason the FK resolver gives: a constraint name
     * that collides across schemas cannot mis-resolve, and jOOQ hands out the same singletons from
     * {@code Table.getKeys()} and {@code Table.getReferences()} that the {@code Keys} class holds.
     *
     * <p>Empty when the key resolves to no constant, which is a real outcome rather than a failure:
     * the generated model need not have a {@code Keys} class at all, and a key it did not emit a
     * constant for is a key nobody can name. The caller stores the absence.
     */
    public Optional<String> keyJavaConstantName(org.jooq.Key<?> key) {
        if (catalog == null || key == null || key.getTable() == null) return Optional.empty();
        Schema schema = key.getTable().getSchema();
        if (schema == null) return Optional.empty();
        return keysClass(schema).stream()
            .flatMap(cls -> Arrays.stream(cls.getFields()))
            .filter(f -> org.jooq.Key.class.isAssignableFrom(f.getType()))
            .filter(f -> fieldValue(f) == key)
            .map(Field::getName)
            .findFirst();
    }

    /**
     * The package a schema's generated classes are written into: the catalog's own package when
     * the codegen was pinned to one schema, that schema's sub-package when it read several. Read off
     * the schema class itself, which sits in it under either layout. Empty for a table with no
     * schema.
     */
    public static Optional<String> schemaPackageOf(Schema schema) {
        return schema == null ? Optional.empty() : Optional.of(schema.getClass().getPackageName());
    }

    /**
     * The fully qualified name of the generated {@code Keys} class holding a schema's key constants,
     * resolved by loading the class off the codegen classpath. Empty when the generated model carries
     * none for the schema.
     *
     * <p>Deliberately not the configured package concatenated with {@code ".Keys"}. The two diverge
     * under multi-schema layouts, where each schema's {@code Keys} sits in that schema's own package,
     * and only the classpath can say which. Resolving it needs the codegen loader, so it is captured
     * or it is guessed later.
     */
    public Optional<String> keysClassFqn(Schema schema) {
        if (schema == null) return Optional.empty();
        return keysClass(schema).map(Class::getName);
    }

    private Optional<Class<?>> keysClass(Schema schema) {
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            return Optional.of(Class.forName(schema.getClass().getPackageName() + ".Keys", false, codegenLoader));
        } catch (ClassNotFoundException e) {
            return Optional.empty();
        }
    }

    /**
     * Return the columns of the named index on a table, in index-field order. Each column is
     * resolved via {@link #findColumn(Table, String)}. Returns empty when the index is not found
     * in the table or when any column cannot be resolved.
     */
    public Optional<java.util.List<ColumnEntry>> findIndexColumns(String tableSqlName, String indexName) {
        return findTable(tableSqlName).asEntry().flatMap(te ->
            te.table().getIndexes().stream()
                .filter(idx -> idx.getName().equalsIgnoreCase(indexName))
                .findFirst()
                .map(idx -> idx.getFields().stream()
                    .map(sf -> findColumn(te.table(), sf.getName()))
                    .<ColumnEntry>flatMap(Optional::stream)
                    .toList()));
    }

    /**
     * Return the primary-key columns of a table in key-field order, or an empty list when the
     * table has no primary key or cannot be found. Each column is resolved via
     * {@link #findColumn(Table, String)}.
     */
    public java.util.List<ColumnEntry> findPkColumns(String tableSqlName) {
        return findTable(tableSqlName).asEntry().map(te -> {
            var pk = te.table().getPrimaryKey();
            if (pk == null) return java.util.List.<ColumnEntry>of();
            return pk.getFields().stream()
                .map(f -> findColumn(te.table(), f.getName()))
                .flatMap(Optional::stream)
                .toList();
        }).orElse(java.util.List.of());
    }

    /**
     * A candidate row-identifying key on a table: the primary key or a unique key, with its
     * columns resolved in key-declaration order. {@code primary} distinguishes the PK from a unique
     * key (the walker prefers the PK when both are covered). {@code keyName} echoes jOOQ's
     * {@code Key.getName()} for diagnostics.
     */
    public record KeyEntry(boolean primary, String keyName, java.util.List<ColumnEntry> columns) {
        public KeyEntry { columns = java.util.List.copyOf(columns); }
    }

    /**
     * Enumerate the table's row-identifying candidate keys: the
     * primary key first (when present), then every unique key in jOOQ declaration order, deduplicated
     * on column set so a unique key coinciding with the PK is not listed twice. Reads
     * {@code Table.getPrimaryKey()} and {@code Table.getKeys()} (jOOQ's {@code getKeys()} returns the
     * table's unique keys, PK included). Returns an empty list when the table cannot be found or has
     * no primary key and no unique key.
     */
    public java.util.List<KeyEntry> candidateKeys(String tableSqlName) {
        return findTable(tableSqlName).asEntry()
            .map(te -> candidateKeys(te.table()))
            .orElse(java.util.List.of());
    }

    /**
     * Table-scoped overload of {@link #candidateKeys(String)}: enumerates a resolved table's
     * row-identifying candidate keys directly, without a (potentially ambiguous) SQL-name lookup.
     * For a caller that already holds the live {@link Table}.
     */
    public java.util.List<KeyEntry> candidateKeys(Table<?> table) {
        var out = new ArrayList<KeyEntry>();
        var seenColumnSets = new java.util.HashSet<java.util.Set<String>>();
        var pk = table.getPrimaryKey();
        if (pk != null) {
            var cols = resolveKeyColumns(table, pk);
            if (seenColumnSets.add(sqlNameSet(cols))) {
                out.add(new KeyEntry(true, pk.getName(), cols));
            }
        }
        for (org.jooq.UniqueKey<?> uk : table.getKeys()) {
            var cols = resolveKeyColumns(table, uk);
            if (cols.isEmpty()) continue;
            if (seenColumnSets.add(sqlNameSet(cols))) {
                out.add(new KeyEntry(false, uk.getName(), cols));
            }
        }
        return java.util.List.copyOf(out);
    }

    private java.util.List<ColumnEntry> resolveKeyColumns(Table<?> table, org.jooq.UniqueKey<?> key) {
        return key.getFields().stream()
            .map(f -> findColumn(table, f.getName()))
            .flatMap(Optional::stream)
            .toList();
    }

    private static java.util.Set<String> sqlNameSet(java.util.List<ColumnEntry> columns) {
        return columns.stream().map(ColumnEntry::sqlName).collect(Collectors.toSet());
    }

    /**
     * Probe for KjerneJooqGenerator's node-identity metadata on the table class with the given
     * SQL name. Reads two static fields via reflection:
     *
     * <ul>
     *   <li>{@code public static final String __NODE_TYPE_ID}: the {@code typeId} that identifies
     *       the node type in encoded IDs (same value a consumer would write as
     *       {@code @node(typeId:)} in SDL for the same table).</li>
     *   <li>{@code public static final Field<?>[] __NODE_KEY_COLUMNS}: the underlying
     *       {@link org.jooq.Field} references in positional order. Each is resolved to a
     *       {@link ColumnRef} by {@link #columnOf}, as the table's own column; any entry that is
     *       no column of the table fails the probe.</li>
     * </ul>
     *
     * <p>Returns {@link Optional#empty()} when the catalog is unavailable, the table cannot be
     * found, either constant is absent on the table class, or the constants fail validation
     * ({@code __NODE_TYPE_ID} non-empty String; {@code __NODE_KEY_COLUMNS} non-empty and every
     * entry resolvable to a column on the same table). Malformed metadata logs a warning keyed on
     * the table SQL name; the classifier boundary surfaces it as an {@code GraphitronType.UnclassifiedType} via
     * {@link #nodeIdMetadataDiagnostic(String)}.
     *
     * <p>Consumer-side: {@code NodeIdStrategy.createId(typeId, keyFields)} and
     * {@code NodeIdStrategy.hasIds(typeId, ids, keyFields)} both depend on the positional order of
     * {@code __NODE_KEY_COLUMNS}; reordering between releases would encode new IDs in a different
     * order than IDs produced pre-upgrade, and {@code hasIds} would fail to match. The probe
     * treats the order as opaque but stable.
     */
    public Optional<NodeIdMetadata> nodeIdMetadata(String tableSqlName) {
        return lookup(tableSqlName) instanceof NodeIdMetadataLookup.Present p
            ? Optional.of(p.metadata())
            : Optional.empty();
    }

    /**
     * Sibling of {@link #nodeIdMetadata(String)} that surfaces malformed-metadata reasons at the
     * classifier boundary. Returns the reason string (without the {@code "KjerneJooqGenerator
     * metadata on table 'X' is malformed: "} prefix, which the caller prepends) when the constants
     * are present but fail validation; empty when the constants are absent or well-formed.
     *
     * <p>Classifier usage: call this first; if present, fail the type as {@code GraphitronType.UnclassifiedType}
     * with the prefixed message, otherwise call {@link #nodeIdMetadata(String)} for the
     * synthesized values. Results share a cache so reflection runs once per table per build.
     */
    public Optional<String> nodeIdMetadataDiagnostic(String tableSqlName) {
        return lookup(tableSqlName) instanceof NodeIdMetadataLookup.Malformed m
            ? Optional.of(m.reason())
            : Optional.empty();
    }

    private NodeIdMetadataLookup lookup(String tableSqlName) {
        return metadataCache.computeIfAbsent(tableSqlName, this::doLookup);
    }

    private NodeIdMetadataLookup doLookup(String tableSqlName) {
        return findTable(tableSqlName).asEntry().<NodeIdMetadataLookup>map(te -> {
            Class<?> tableClass = te.table().getClass();
            StatedConstant typeId = statedConstant(tableClass, NODE_TYPE_ID);
            StatedConstant keyColumns = statedConstant(tableClass, NODE_KEY_COLUMNS);
            if (!typeId.declared() || !keyColumns.declared()) {
                // A class declaring only half the pair reads as absent here, as it always has;
                // nodeMetadataOf records it as an attempt that failed.
                return new NodeIdMetadataLookup.Absent();
            }
            return warned(tableSqlName, validateFields(typeId.value(), keyColumns.value(),
                field -> columnOf(te.table(), field)));
        }).orElseGet(NodeIdMetadataLookup.Absent::new);
    }

    /**
     * What one static constant on a generated table class states: whether the class declares it at
     * all, and the value if it does. Its own type because {@code null} is a value a declared
     * constant may legitimately hold, which an {@link Optional} would fuse with declaring none.
     */
    public record StatedConstant(boolean declared, Object value) {
        public static StatedConstant absent() {
            return new StatedConstant(false, null);
        }

        public static StatedConstant of(Object value) {
            return new StatedConstant(true, value);
        }
    }

    /**
     * Reads one public static constant off a table class. The single definition of "declares the
     * constant", shared by the validating probe behind {@link #nodeIdMetadata(String)} and the
     * capture's reading behind {@link #nodeMetadataOf(Table)}, so the two can never disagree about
     * whether a class published anything.
     */
    private static StatedConstant statedConstant(Class<?> tableClass, String fieldName) {
        try {
            return StatedConstant.of(tableClass.getField(fieldName).get(null));
        } catch (NoSuchFieldException e) {
            return StatedConstant.absent();
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Whether a generated table class publishes node metadata graphitron can use: the capture-facing
     * reading of the two constants, beside {@link #columnFactsOf}, {@link #foreignKeyFactsOf},
     * {@link #indexFactsOf} and {@link #routineCallFactsOf}.
     *
     * <p>{@link NodeIdMetadataLookup.Absent} exactly when the class declares neither constant.
     * Declaring one without the other is an attempt that failed, as is a pair that fails
     * {@link #validateNodeIdMetadata}'s checks, and both are {@link NodeIdMetadataLookup.Malformed}:
     * the store records that the attempt was made and not why it failed.
     *
     * <p>Each array element is resolved by {@link #columnOf}, as the column it is rather than as
     * a name it spells.
     */
    public NodeIdMetadataLookup nodeMetadataOf(Table<?> table) {
        Class<?> tableClass = table.getClass();
        return warned(table.getName(), stateNodeMetadata(
            statedConstant(tableClass, NODE_TYPE_ID), statedConstant(tableClass, NODE_KEY_COLUMNS),
            field -> columnOf(table, field)));
    }

    private NodeIdMetadataLookup warned(String tableSqlName, NodeIdMetadataLookup lookup) {
        if (lookup instanceof NodeIdMetadataLookup.Malformed malformed) {
            warnings.add("KjerneJooqGenerator metadata on table '" + tableSqlName + "' is malformed: "
                + malformed.reason());
        }
        return lookup;
    }

    /**
     * The column of {@code table} that a field reference held in the generated catalog is: a
     * {@code __NODE_KEY_COLUMNS} element, or the field an index sorts by. Both are the table's own
     * field instances, so the reference is matched by identity against the table's public fields; a
     * generated class holding another instance of its own column falls back to the one field whose
     * SQL name is the reference's exactly. A field of another table is no column of this one,
     * whatever it is named, and neither is a name the table does not have. Nothing is folded and
     * nothing is picked: the reference already is the column, and this only finds which.
     */
    public static Optional<ColumnEntry> columnOf(Table<?> table, org.jooq.Field<?> field) {
        if (field instanceof org.jooq.TableField<?, ?> tableField && tableField.getTable() != null
                && !tableField.getTable().getQualifiedName().equals(table.getQualifiedName())) {
            return Optional.empty();
        }
        var columns = columnFields(table)
            .filter(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers()))
            .map(f -> Map.entry(f.getName(), (org.jooq.Field<?>) instanceFieldValue(f, table)))
            .toList();
        var match = columns.stream().filter(c -> c.getValue() == field).toList();
        if (match.isEmpty()) {
            match = columns.stream().filter(c -> c.getValue().getName().equals(field.getName())).toList();
        }
        if (match.size() != 1) {
            return Optional.empty();
        }
        var c = match.getFirst();
        return Optional.of(columnEntry(c.getKey(), c.getValue()));
    }

    /**
     * Whether a generated table class publishes a legacy node key shape graphitron can use: the
     * {@code __NODE_LEGACY_KEY_COLUMNS} array, the column list ids of the table's node type were
     * encoded from before {@code __NODE_KEY_COLUMNS} was narrowed. {@code identity} is the class's
     * {@link #nodeMetadataOf} reading, which the array needs beside it.
     *
     * <p>An independent axis from the identity pair: a malformed legacy array leaves
     * {@link #nodeMetadataOf} and {@link #nodeIdMetadata(String)} exactly as they were.
     */
    public NodeLegacyKeyLookup nodeLegacyKeyOf(Table<?> table, NodeIdMetadataLookup identity) {
        var lookup = stateNodeLegacyKey(
            statedConstant(table.getClass(), NODE_LEGACY_KEY_COLUMNS), identity,
            field -> columnOf(table, field));
        if (lookup instanceof NodeLegacyKeyLookup.Malformed malformed) {
            warnings.add("KjerneJooqGenerator legacy key metadata on table '" + table.getName()
                + "' is malformed: " + malformed.reason());
        }
        return lookup;
    }

    /**
     * The decision behind {@link #nodeLegacyKeyOf}, factored as {@link #stateNodeMetadata} is so
     * tests can reach each outcome with synthetic stated values. {@link NodeLegacyKeyLookup.Absent}
     * exactly when the class does not declare the constant. Declaring it beside an identity pair
     * graphitron cannot use, or as anything but a non-empty array of the table's own columns, is
     * {@link NodeLegacyKeyLookup.Malformed}.
     */
    public static NodeLegacyKeyLookup stateNodeLegacyKey(
            StatedConstant legacyKeyColumns,
            NodeIdMetadataLookup identity,
            java.util.function.Function<org.jooq.Field<?>, Optional<ColumnEntry>> keyColumn) {
        if (!legacyKeyColumns.declared()) {
            return new NodeLegacyKeyLookup.Absent();
        }
        if (!(identity instanceof NodeIdMetadataLookup.Present)) {
            return new NodeLegacyKeyLookup.Malformed("__NODE_LEGACY_KEY_COLUMNS is declared without a usable __NODE_TYPE_ID and __NODE_KEY_COLUMNS");
        }
        if (!(legacyKeyColumns.value() instanceof org.jooq.Field<?>[] fields) || fields.length == 0) {
            return new NodeLegacyKeyLookup.Malformed("__NODE_LEGACY_KEY_COLUMNS must be a non-empty Field<?>[] (got: "
                    + legacyKeyColumns.value() + ")");
        }
        var resolved = new ArrayList<ColumnRef>(fields.length);
        for (int i = 0; i < fields.length; i++) {
            var f = fields[i];
            if (f == null) {
                return new NodeLegacyKeyLookup.Malformed("__NODE_LEGACY_KEY_COLUMNS[" + i + "] is null");
            }
            Optional<ColumnEntry> col = keyColumn.apply(f);
            if (col.isEmpty()) {
                return new NodeLegacyKeyLookup.Malformed("__NODE_LEGACY_KEY_COLUMNS[" + i + "] references column '" + f.getName()
                    + "' which does not belong to this table");
            }
            var e = col.get();
            resolved.add(new ColumnRef(e.sqlName(), e.javaName(), e.columnClass(), e.databaseType()));
        }
        return new NodeLegacyKeyLookup.Present(List.copyOf(resolved));
    }

    /**
     * The decision behind {@link #nodeMetadataOf}, factored so tests can reach each outcome with
     * synthetic stated values instead of a generated class broken one way per case.
     */
    public static NodeIdMetadataLookup stateNodeMetadata(
            StatedConstant typeId,
            StatedConstant keyColumns,
            java.util.function.Function<org.jooq.Field<?>, Optional<ColumnEntry>> keyColumn) {
        if (!typeId.declared() && !keyColumns.declared()) {
            return new NodeIdMetadataLookup.Absent();
        }
        if (!typeId.declared() || !keyColumns.declared()) {
            return new NodeIdMetadataLookup.Malformed("only one of __NODE_TYPE_ID and __NODE_KEY_COLUMNS is declared");
        }
        return validateFields(typeId.value(), keyColumns.value(), keyColumn);
    }

    /**
     * Validation half, factored so tests can exercise each malformed-metadata branch by passing
     * synthetic raw values without having to swap {@code static final} fields on a real table
     * class. Wraps the three-state {@link #validateLookup}.
     */
    public static Optional<NodeIdMetadata> validateNodeIdMetadata(
            Object typeIdRaw,
            Object keyColumnsRaw,
            java.util.function.Function<String, Optional<ColumnEntry>> columnLookup) {
        return validateLookup(typeIdRaw, keyColumnsRaw, columnLookup)
                instanceof NodeIdMetadataLookup.Present p
            ? Optional.of(p.metadata())
            : Optional.empty();
    }

    /** The validator over synthetic values, resolving each element by the name it spells. */
    private static NodeIdMetadataLookup validateLookup(
            Object typeIdRaw,
            Object keyColumnsRaw,
            java.util.function.Function<String, Optional<ColumnEntry>> columnLookup) {
        return validateFields(typeIdRaw, keyColumnsRaw,
            field -> columnLookup.apply(field.getName()));
    }

    private static NodeIdMetadataLookup validateFields(
            Object typeIdRaw,
            Object keyColumnsRaw,
            java.util.function.Function<org.jooq.Field<?>, Optional<ColumnEntry>> keyColumn) {
        if (!(typeIdRaw instanceof String typeId) || typeId.isEmpty()) {
            return new NodeIdMetadataLookup.Malformed("__NODE_TYPE_ID must be a non-empty String (got: " + typeIdRaw + ")");
        }
        if (!(keyColumnsRaw instanceof org.jooq.Field<?>[] keyColumnFields) || keyColumnFields.length == 0) {
            return new NodeIdMetadataLookup.Malformed("__NODE_KEY_COLUMNS must be a non-empty Field<?>[] (got: " + keyColumnsRaw + ")");
        }
        var resolved = new ArrayList<ColumnRef>(keyColumnFields.length);
        for (int i = 0; i < keyColumnFields.length; i++) {
            var f = keyColumnFields[i];
            if (f == null) {
                return new NodeIdMetadataLookup.Malformed("__NODE_KEY_COLUMNS[" + i + "] is null");
            }
            Optional<ColumnEntry> col = keyColumn.apply(f);
            if (col.isEmpty()) {
                return new NodeIdMetadataLookup.Malformed("__NODE_KEY_COLUMNS[" + i + "] references column '" + f.getName()
                    + "' which does not belong to this table");
            }
            var e = col.get();
            resolved.add(new ColumnRef(e.sqlName(), e.javaName(), e.columnClass(), e.databaseType()));
        }
        return new NodeIdMetadataLookup.Present(new NodeIdMetadata(typeId, List.copyOf(resolved)));
    }

    /**
     * Resolves a single column on a table to its fully-resolved {@link ColumnRef} (SQL name,
     * Java field name, column class), matching the column SQL name case-insensitively. Empty
     * when the table or the column cannot be found.
     */
    public Optional<ColumnRef> resolveColumn(String tableSqlName, String columnSqlName) {
        return findTable(tableSqlName).asEntry()
            .flatMap(te -> te.allColumnRefs().stream()
                .filter(c -> c.sqlName().equalsIgnoreCase(columnSqlName))
                .findFirst());
    }

    /**
     * Returns all SQL column names for the given table, in the order they appear in the generated
     * jOOQ table class. Returns an empty list when the table cannot be found.
     */
    public java.util.List<String> columnSqlNamesOf(String tableSqlName) {
        return findTable(tableSqlName).asEntry()
            .map(te -> columnFields(te.table())
                .map(f -> ((org.jooq.Field<?>) instanceFieldValue(f, te.table())).getName())
                .toList())
            .orElse(java.util.List.of());
    }

    /**
     * Returns all Java field names for the given table, in the order they appear in the generated
     * jOOQ table class. Use this for error hints where the schema author is expected to supply
     * a Java field name (e.g. {@code @field(name: "FILM_ID")}). Returns an empty list when the
     * table cannot be found.
     */
    public java.util.List<String> columnJavaNamesOf(String tableSqlName) {
        return findTable(tableSqlName).asEntry()
            .map(te -> columnFields(te.table())
                .map(f -> f.getName())
                .toList())
            .orElse(java.util.List.of());
    }

    /**
     * Returns all columns for the given table, in the order they appear in the generated jOOQ
     * table class. Each entry includes the Java field name, fully qualified column type, SQL name,
     * and nullability. Returns an empty list when the table cannot be found.
     */
    public java.util.List<ColumnEntry> allColumnsOf(String tableSqlName) {
        return findTable(tableSqlName).asEntry()
            .map(te -> columnFields(te.table())
                .map(f -> {
                    var col = (org.jooq.Field<?>) instanceFieldValue(f, te.table());
                    return columnEntry(f.getName(), col);
                })
                .toList())
            .orElse(java.util.List.of());
    }

    /**
     * Full column facts for the catalog-discovery projection: adds the SQL data-type name
     * ({@code DataType.getTypeName()}), the bound Java type ({@code Field.getType()}) and the column
     * comment ({@code Field.getComment()}) to the {@link ColumnEntry} shape. Reads the same
     * reflective field set {@link #allColumnsOf(String)} does, so column order matches. The comment
     * is empty when jOOQ codegen captured none. All values are resolved-immutable, safe to retain
     * past the codegen loader's lifetime.
     *
     * <p>The two types are read from the same {@link org.jooq.Field} and are both facts about the
     * column: {@code getDataType().getTypeName()} is what the database declares,
     * {@code getType().getName()} is what the generator binds it to. Only a live {@code Field} on
     * the codegen classpath can answer the second, so it is captured here or not at all.
     *
     * <p>The declared length is read with {@code DataType.lengthDefined()} rather than
     * {@code hasLength()}: jOOQ answers {@code hasLength()} true with a length of 0 for a
     * {@code CLOB}, PostgreSQL's {@code text} and an unbounded {@code varchar}, none of which
     * declares a length.
     */
    public java.util.List<ColumnFacts> columnFactsOf(Table<?> table) {
        return columnFields(table)
            .map(f -> {
                var col = (org.jooq.Field<?>) instanceFieldValue(f, table);
                String comment = col.getComment();
                var dataType = col.getDataType();
                return new ColumnFacts(
                    col.getName(),
                    f.getName(),
                    dataType.getTypeName(),
                    col.getType().getName(),
                    col.getConverter().fromType().getName(),
                    dataType.nullable(),
                    dataType.defaulted() || dataType.identity(),
                    comment == null ? "" : comment,
                    dataType.lengthDefined() && dataType.length() > 0 ? dataType.length() : null);
            })
            .toList();
    }

    /**
     * Every index on a table as a resolved-immutable (name, SQL-column-names) pair, in index
     * declaration order with columns in index-field order. Each index column is the field the sort
     * wraps, resolved by {@link #columnOf} as the table's own column, falling back to the raw
     * sort-field name when (degenerately) it is no column of the table.
     */
    public java.util.List<IndexFacts> indexFactsOf(Table<?> table) {
        return table.getIndexes().stream()
            .map(idx -> new IndexFacts(
                idx.getName(),
                idx.getFields().stream()
                    .map(sf -> columnOf(table, sf.$field()).map(ColumnEntry::sqlName).orElse(sf.getName()))
                    .toList()))
            .toList();
    }

    /**
     * The outgoing foreign keys of a table reduced to resolved-immutable facts: the SQL
     * constraint name, the schema-qualified source and target table IDs, and the source / target
     * column SQL-name lists. Unlike {@link ForeignKeyRef} (constraint name + {@code Keys} class
     * name + constant, no column pairs), this carries the column pairs the
     * {@code catalog.describe} wire shape promises, pulled from the live {@link ForeignKey} during
     * the build pass and reduced to {@link String} immediately. The build pass groups these
     * catalog-wide to derive each table's incoming edges.
     *
     * <p>Carries the {@code Keys}-class constant name as well, resolved by
     * {@link #keyJavaConstantName} while the live key is still in hand. It is what an author types in
     * {@code @reference(key:)}, it is resolved by reference identity rather than by any formula over
     * the constraint name, and nothing outside the codegen classpath can resolve it afterwards.
     */
    @SuppressWarnings("unchecked")
    public java.util.List<ForeignKeyFacts> foreignKeyFactsOf(Table<?> table) {
        return ((List<ForeignKey<?, ?>>) (List<?>) table.getReferences()).stream()
            .map(fk -> new ForeignKeyFacts(
                fk.getName(),
                qualifiedName(fk.getTable()),
                qualifiedName(fk.getKey().getTable()),
                fk.getKey().getName(),
                keyJavaConstantName(fk).orElse(null),
                fk.getFields().stream().map(org.jooq.Field::getName).toList(),
                fk.getKey().getFields().stream().map(org.jooq.Field::getName).toList(),
                fk.getKeyFields().stream().map(field -> fk.getKey().getFields().indexOf(field)).toList()))
            .toList();
    }

    private static String qualifiedName(Table<?> table) {
        return table.getSchema().getName() + "." + table.getName();
    }

    /**
     * A column's full discovery facts: SQL name, jOOQ Java field name, SQL data-type name, the Java
     * type jOOQ binds the column to, the Java type it exchanges with the database (the converter's
     * {@code fromType()}, equal to the binding type with no converter), nullability, comment (empty
     * when codegen captured none), whether the database fills it when an insert leaves it out (a
     * default or an identity), and the length the column's type declares (null when it
     * declares none). See {@link #columnFactsOf}.
     *
     * <p>Carries every fact {@link ColumnEntry} does. The one thing it does not carry is that
     * record's {@code columnType}, which is the javapoet rendering of the same binding type rather
     * than a further fact about the column: {@link #bindingType()} is that type's fully qualified
     * name, and the javapoet form is a code-emission representation with no meaning in a relation.
     * All values are resolved-immutable, safe to retain past the codegen loader's lifetime, which
     * is what {@link ColumnEntry} is not.
     */
    public record ColumnFacts(String sqlName, String javaName, String sqlType, String bindingType,
                              String databaseType, boolean nullable, boolean defaulted, String comment,
                              Integer declaredLength) {}

    /**
     * One embeddable a table declares: its name, the generated table class's field for it, the record
     * class its value is, and the columns it covers in that record's order.
     */
    public record EmbeddableFacts(String name, String jooqName, String recordClass, java.util.List<String> columns) {}


    /**
     * The embeddables {@code table}'s generated class declares, each a public field jOOQ's code
     * generator builds with {@code Internal.createEmbeddable} beside the columns it covers, which
     * {@code Internal.fieldsRow} reads back. jOOQ marks that reader for removal and offers no other: the
     * embeddable's columns are held by a package-private class, so this is the one public way to them
     * until jOOQ gives another.
     */
    @SuppressWarnings({"unchecked", "rawtypes", "removal"})
    public java.util.List<EmbeddableFacts> embeddableFactsOf(Table<?> table) {
        return tableFields(table)
            .filter(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers()))
            .filter(f -> isEmbeddable(instanceFieldValue(f, table)))
            .map(f -> {
                var embeddable = (org.jooq.TableField) instanceFieldValue(f, table);
                var covered = Arrays.stream(org.jooq.impl.Internal.fieldsRow(embeddable).fields())
                    .map(c -> ((org.jooq.Field<?>) c).getName())
                    .toList();
                return new EmbeddableFacts(embeddable.getName(), f.getName(), embeddable.getType().getName(), covered);
            })
            .toList();
    }

    /**
     * An index's name and its SQL column names in index order. See {@link #indexFactsOf}.
     */
    public record IndexFacts(String name, java.util.List<String> columns) {
        public IndexFacts { columns = java.util.List.copyOf(columns); }
    }

    /**
     * A foreign key reduced to resolved-immutable facts: SQL constraint name, schema-qualified
     * source / target table IDs, the name of the target's constraint the key references, and the
     * source / target column SQL-name lists. See {@link #foreignKeyFactsOf}.
     *
     * <p>{@code referencedConstraintName} is what SQL declares a foreign key against, and
     * {@code targetColumns} is that constraint's own column list; a consumer keying constraints
     * rather than tables needs the name, and one that already has the columns can ignore it.
     *
     * <p>{@code referencedPositions} holds, for each of {@code columns} in order, the position in
     * {@code targetColumns} it references: the key's {@code REFERENCES} list, which may order the
     * referenced key's columns differently from that key's own declaration.
     *
     * <p>{@code jooqName} is the {@code Keys}-class constant name, or null when the key resolves to
     * no constant. Null is a fact rather than a failure: a generated model need not carry a
     * {@code Keys} class, and a key with no constant is a key nobody can name in
     * {@code @reference(key:)}.
     */
    public record ForeignKeyFacts(
        String constraintName,
        String sourceTable,
        String targetTable,
        String referencedConstraintName,
        String jooqName,
        java.util.List<String> columns,
        java.util.List<String> targetColumns,
        java.util.List<Integer> referencedPositions
    ) {
        public ForeignKeyFacts {
            columns = java.util.List.copyOf(columns);
            targetColumns = java.util.List.copyOf(targetColumns);
            referencedPositions = java.util.List.copyOf(referencedPositions);
        }
    }

    /**
     * Find a column in a table by either its Java field name or its SQL name. Java name is tried
     * first (case-insensitive), then SQL name (case-insensitive). Directive values in GraphQL
     * schemas may be either convention; trying Java name first handles custom jOOQ naming
     * strategies where {@code javaName} is not a simple {@code toUpperCase(sqlName)}.
     */
    public Optional<ColumnEntry> findColumn(Table<?> table, String columnName) {
        var entries = columnFields(table)
            .map(f -> {
                var col = (org.jooq.Field<?>) instanceFieldValue(f, table);
                return columnEntry(f.getName(), col);
            })
            .toList();
        return entries.stream().filter(e -> columnName.equalsIgnoreCase(e.javaName())).findFirst()
            .or(() -> entries.stream().filter(e -> columnName.equalsIgnoreCase(e.sqlName())).findFirst());
    }

    /**
     * Find a column by SQL table name and column name (Java or SQL). Delegates to
     * {@link #findTable(String)} followed by {@link #findColumn(Table, String)}.
     */
    public Optional<ColumnEntry> findColumn(String tableSqlName, String columnName) {
        return findTable(tableSqlName).asEntry()
            .flatMap(e -> findColumn(e.table(), columnName));
    }

    private Optional<Class<?>> tablesClass(Schema schema) {
        try {
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            return Optional.of(Class.forName(schema.getClass().getPackageName() + ".Tables", false, codegenLoader));
        } catch (ClassNotFoundException e) {
            return Optional.empty();
        }
    }

    private static Object fieldValue(Field f) {
        try {
            return f.get(null);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * The public fields of a generated table class that are its fields: each an {@code org.jooq.Field},
     * a column or an embeddable.
     */
    private static java.util.stream.Stream<Field> tableFields(Table<?> table) {
        return Arrays.stream(table.getClass().getFields())
            .filter(f -> org.jooq.Field.class.isAssignableFrom(f.getType()));
    }

    /**
     * The table's fields that are database columns: every one but the embeddables jOOQ generates
     * beside the columns they cover, which have no SQL type of their own and stand for several
     * columns (see {@link #embeddableFactsOf}).
     */
    private static java.util.stream.Stream<Field> columnFields(Table<?> table) {
        return tableFields(table).filter(f -> !isEmbeddable(instanceFieldValue(f, table)));
    }

    /**
     * Whether a generated table class's field holds an embeddable: a {@code TableField} whose value type
     * is an {@code EmbeddableRecord}. Read off the value, the field's declared type being the erased
     * {@code TableField} either way.
     */
    private static boolean isEmbeddable(Object value) {
        return value instanceof org.jooq.Field<?> field && org.jooq.EmbeddableRecord.class.isAssignableFrom(field.getType());
    }

    private static Object instanceFieldValue(Field f, Object instance) {
        try {
            return f.get(instance);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    private Catalog loadDefaultCatalog(String generatedJooqPackage, ClassLoader codegenLoader) {
        try {
            // `initialize = true` here: the immediately-following getField("DEFAULT_CATALOG").get(null)
            // triggers static initialization regardless of the flag (JLS §12.4.1), and the catalog
            // value itself depends on those initializers having run. The other three call sites in
            // this class only read class metadata and use `initialize = false`.
            // nameability: exempt (jOOQ catalog class, read through the catalog)
            var cls = Class.forName(generatedJooqPackage + ".DefaultCatalog", true, codegenLoader);
            var field = cls.getField("DEFAULT_CATALOG");
            return (Catalog) field.get(null);
        } catch (ClassNotFoundException e) {
            warnings.add(generatedJooqPackage + " did not contain a DefaultCatalog class — catalog lookups will"
                + " return empty. This is expected in unit tests; in production it indicates a configuration error.");
            return null;
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new RuntimeException(
                "Could not access " + generatedJooqPackage + ".DefaultCatalog.DEFAULT_CATALOG.", e);
        }
    }

    // --- Qualifier reproduction (KjerneJooqGenerator.getQualifier) ---
    // Keep these helpers in sync with upstream KjerneJooqGenerator. They reproduce the
    // qualifier algorithm so the rewrite can map FK constraint names to has<Q>(s) predicate
    // method names and reverse-map field names back to FK constraints without a runtime
    // dependency on KjerneJooqGenerator itself.

    /**
     * Reproduces {@code KjerneJooqGenerator.generateRoleName}. Returns the role discriminator
     * derived from the last source/target column pair. {@code "HAR"} means the columns are equal
     * (no role prefix needed).
     */
    public static String generateRoleName(List<String> sourceColumns, List<String> targetColumns) {
        var last = sourceColumns.size() - 1;
        var src = sourceColumns.get(last);
        var tgt = targetColumns.get(last);
        if (src.equals(tgt))         return "HAR";
        if (src.startsWith(tgt))     return src.substring(tgt.length() + 1);
        if (tgt.startsWith(src))     return tgt.substring(src.length() + 1);
        return src;
    }

    /**
     * Reproduces {@code KjerneJooqGenerator.generateRolePrefix}. Returns {@code ""} when the
     * role is {@code "HAR"} (no distinguishing prefix), otherwise {@code role + "_"}.
     */
    static String generateRolePrefix(ForeignKey<?, ?> fk) {
        var srcCols = fk.getFields().stream().map(f -> f.getName().toLowerCase()).toList();
        var tgtCols = fk.getKey().getFields().stream().map(f -> f.getName().toLowerCase()).toList();
        var role = generateRoleName(srcCols, tgtCols);
        return "HAR".equals(role) ? "" : role + "_";
    }

    /**
     * Reproduces {@code KjerneJooqGenerator.getQualifier}. Returns an UpperCamelCase qualifier
     * derived from the FK's role prefix and target table name, e.g. {@code "LanguageId"} or
     * {@code "OriginalLanguageIdLanguageId"}.
     */
    static String localGetQualifier(ForeignKey<?, ?> fk) {
        var role = generateRolePrefix(fk);
        var raw = (role + fk.getKey().getTable().getName() + "_id").toLowerCase();
        return Arrays.stream(raw.split("_"))
            .map(s -> s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1))
            .collect(Collectors.joining());
    }

    private static String lowerFirst(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * A table resolved from the jOOQ catalog: the {@link Table} instance, its Java field name in
     * the schema's {@code Tables} constants class (e.g. {@code "FILM"}), and a back-reference to
     * the catalog used for derived lookups (PK columns, the schema's {@code Tables} class).
     *
     * <p>The accessor methods ({@link #tableClassName()}, {@link #recordClassName()},
     * {@link #constantsClassName()}, {@link #pkColumnRefs()}) read schema-correct values from the
     * resolved {@link Table}, so single-schema and multi-schema catalog layouts produce the
     * same call shape with no per-caller derivation.
     *
     * <p>The catalog reference is intentionally part of the record's identity; within a build
     * all entries come from one {@code JooqCatalog} instance, so its presence in {@code equals}
     * is a no-op for normal use; tests that compare entries across separate catalog instances
     * should compare {@link #table()} or {@link #javaFieldName()} explicitly.
     */
    public record TableEntry(String javaFieldName, Table<?> table, JooqCatalog catalog) {
        /**
         * The fully qualified name of the jOOQ-generated table class
         * (e.g. {@code multischema_a.tables.Widget}). Read directly from the live class via
         * reflection, so multi-schema layouts produce schema-segmented FQNs without per-caller
         * derivation. A name and not a javapoet type: a consumer emitting it lifts it through
         * {@code CatalogRefs}.
         */
        public String tableClassName() {
            return table.getClass().getCanonicalName();
        }

        /**
         * The fully qualified name of the jOOQ-generated record class
         * (e.g. {@code multischema_a.tables.records.WidgetRecord}). Sourced from
         * {@link Table#getRecordType()}, which is schema-correct for both single- and
         * multi-schema codegen.
         */
        public String recordClassName() {
            return table.getRecordType().getCanonicalName();
        }

        /**
         * The fully qualified name of the schema's {@code Tables} constants class
         * (e.g. {@code multischema_a.Tables}). The catalog-construction precondition
         * (see {@link JooqCatalog#verifyTablesClassPresent}) guarantees every schema in a live
         * catalog has a generated {@code Tables} class; the {@link Optional} return is a
         * defence-in-depth wrapper around reflection and in practice is always present for
         * any {@code TableEntry} produced by {@link JooqCatalog#findTable}.
         */
        public Optional<String> constantsClassName() {
            return catalog.tablesClass(table.getSchema()).map(Class::getCanonicalName);
        }

        /**
         * The primary-key columns of this table in key-field order, materialised as
         * {@link ColumnRef}s with the typed Java field names, SQL names, and column-class
         * FQNs. Empty list when the table has no primary key. Same shape as
         * {@link JooqCatalog#findPkColumns(String)} but scoped to this resolved entry without
         * a second catalog lookup.
         */
        public List<ColumnRef> pkColumnRefs() {
            var pk = table.getPrimaryKey();
            if (pk == null) return List.of();
            return pk.getFields().stream()
                .map(f -> catalog.findColumn(table, f.getName()))
                .<ColumnEntry>flatMap(Optional::stream)
                .map(ce -> new ColumnRef(ce.sqlName(), ce.javaName(), ce.columnClass(), ce.databaseType()))
                .toList();
        }

        /**
         * Every column on the table as fully-resolved {@link ColumnRef}s, in generated-jOOQ-class
         * declaration order (the same order {@code table.fields()} yields at runtime). Backs
         * {@link no.sikt.graphitron.model.jooq.TableRef#allColumns()}: the interface base/detail
         * split and the pivot-column search enumerate this at generation time rather than
         * reflecting the catalog at emit time. Mirrors {@link #allColumnsOf(String)}'s
         * reflection but keyed off this entry's already-resolved {@code table()}.
         */
        public List<ColumnRef> allColumnRefs() {
            return columnFields(table)
                .map(f -> {
                    var col = (org.jooq.Field<?>) instanceFieldValue(f, table);
                    return new ColumnRef(col.getName(), f.getName(), col.getType().getName(),
                        col.getConverter().fromType().getName());
                })
                .toList();
        }

        /**
         * Materialises a {@link no.sikt.graphitron.model.jooq.TableRef} from this entry. The
         * {@code sqlName} argument is the directive-supplied form (case-preserved for error
         * messages), not {@code entry.table().getName()}; the catalog lookup key is preserved
         * from the user-visible name even when jOOQ canonicalises differently.
         *
         * <p>Non-{@link Optional} return: the catalog-construction precondition
         * ({@link JooqCatalog#verifyTablesClassPresent}) guarantees every {@link TableEntry} produced
         * by {@link JooqCatalog#findTable} has a resolvable {@code Tables} constants class. If the
         * precondition is bypassed (only possible by constructing a {@code TableEntry} outside the
         * normal catalog flow), the resulting {@link IllegalStateException} surfaces as a build
         * failure rather than a silent partial result.
         */
        public no.sikt.graphitron.model.jooq.TableRef toTableRef(String sqlName) {
            String cc = constantsClassName().orElseThrow(() -> new IllegalStateException(
                "TableEntry for table '" + sqlName + "' (schema '" + table.getSchema().getName()
                + "') has no resolvable Tables constants class — catalog-construction precondition"
                + " should have rejected this state at JooqCatalog instantiation."));
            return new no.sikt.graphitron.model.jooq.TableRef(
                sqlName,
                javaFieldName,
                tableClassName(),
                recordClassName(),
                cc,
                pkColumnRefs(),
                allColumnRefs());
        }
    }

    /**
     * Node-identity metadata read from a table class by {@link #nodeIdMetadata(String)}.
     *
     * <p>{@code typeId} is the {@code __NODE_TYPE_ID} constant. {@code keyColumns} is the positional
     * resolution of {@code __NODE_KEY_COLUMNS} to {@link ColumnRef}s on the same table.
     */
    public record NodeIdMetadata(String typeId, List<ColumnRef> keyColumns) {}

    /**
     * Three-state outcome of a {@link #nodeIdMetadata} reflection probe. {@link Absent} means the
     * table class has no {@code __NODE_TYPE_ID} / {@code __NODE_KEY_COLUMNS} constants (legal for
     * non-NodeId tables). {@link Present} carries the validated metadata. {@link Malformed}
     * carries a human-readable reason suitable for a classifier-boundary diagnostic; the caller
     * prepends the {@code "KjerneJooqGenerator metadata on table 'X' is malformed: "} prefix.
     *
     * <p>Not part of the primary public API; callers use {@link #nodeIdMetadata(String)} and
     * {@link #nodeIdMetadataDiagnostic(String)}. The sum type itself is public so tests can
     * switch over the three cases directly.
     */
    public sealed interface NodeIdMetadataLookup {
        record Present(NodeIdMetadata metadata) implements NodeIdMetadataLookup {}
        record Absent() implements NodeIdMetadataLookup {}
        record Malformed(String reason) implements NodeIdMetadataLookup {}
    }

    /**
     * Three-state outcome of a {@link #nodeLegacyKeyOf} reading, on {@link NodeIdMetadataLookup}'s
     * terms: {@link Present} carries the legacy array resolved positionally to the table's columns.
     */
    public sealed interface NodeLegacyKeyLookup {
        record Present(List<ColumnRef> legacyKeyColumns) implements NodeLegacyKeyLookup {
            public Present {
                legacyKeyColumns = List.copyOf(legacyKeyColumns);
            }
        }
        record Absent() implements NodeLegacyKeyLookup {}
        record Malformed(String reason) implements NodeLegacyKeyLookup {}
    }

    /**
     * Column resolution result.
     *
     * <p>{@code javaName} is the Java field name in the generated jOOQ table class
     * (e.g. {@code "FILM_ID"}). {@code columnClass} is jOOQ's raw {@code Field.getType().getName()}:
     * a source-form FQCN for a scalar column (e.g. {@code "java.lang.Long"}), the JVM binary
     * descriptor for an array column (e.g. {@code "[Ljava.lang.Boolean;"}). {@code sqlName} is the
     * SQL column name used internally for filtering; it is not exposed beyond the catalog.
     * {@code nullable} reflects the column's nullability as declared in the jOOQ data type.
     * {@code columnType} is the same live {@code Class} decided once via {@code TypeName.get(...)}
     * for codegen, so array columns emit a real {@code ArrayTypeName} rather than crashing
     * {@code ClassName.bestGuess}.
     *
     * <p>{@code databaseType} is the Java type of the value jOOQ exchanges with the database,
     * the column converter's {@code fromType()}. With no converter jOOQ reports its identity
     * converter, whose {@code fromType()} is the bound type, so it equals {@code columnClass} on
     * an unconverted column; on a converter-backed column (a {@code bigint} bound to
     * {@code String}) it names the type behind the conversion ({@code java.lang.Long}).
     */
    public record ColumnEntry(String javaName, String columnClass, String sqlName, boolean nullable,
                              String databaseType) {}

    /** The one reduction of a live column to a {@link ColumnEntry}. */
    private static ColumnEntry columnEntry(String javaName, org.jooq.Field<?> col) {
        return new ColumnEntry(javaName, col.getType().getName(), col.getName(),
            col.getDataType().nullable(), col.getConverter().fromType().getName());
    }

    /**
     * Sub-taxonomy of outcomes for {@link #findTable(String)}. Lookup failures fan out into
     * {@link NotInCatalog} (the name resolves nowhere) and {@link Ambiguous} (the unqualified
     * name resolves in two or more schemas). Diagnostic builders switch on the variant directly
     * so each failure mode reaches the schema author with the right prose; callers that only
     * care about the resolved entry use {@link #asEntry()}.
     */
    public sealed interface TableResolution {
        /** The name resolves to exactly one table in the catalog. */
        record Resolved(TableEntry entry) implements TableResolution {}

        /** No schema in the catalog carries this table name. */
        record NotInCatalog() implements TableResolution {}

        /**
         * Two or more schemas carry this (unqualified) table name. {@code schemas} carries the
         * candidate schema names so the diagnostic builder can suggest qualified forms without
         * a second catalog query. Qualified lookups never produce this variant.
         */
        record Ambiguous(List<String> schemas) implements TableResolution {
            public Ambiguous {
                schemas = List.copyOf(schemas);
            }
        }

        /**
         * Project to {@link Optional}{@code <TableEntry>} for callers that route every failure
         * variant identically (e.g. internal pipeline lookups that already surface their own
         * diagnostic). Diagnostic-bearing callers must switch on the variant instead.
         */
        default Optional<TableEntry> asEntry() {
            return this instanceof Resolved r ? Optional.of(r.entry()) : Optional.empty();
        }
    }

    /**
     * One routine IN parameter, in declaration order: the jOOQ-generated (camelCased) parameter
     * name and its boxed Java type. Read off the table-form convenience method on the generated
     * {@code Routines} class by {@link #resolveTableValuedFunction(String)}.
     */
    public record RoutineParam(String name, String typeName) {}

    /**
     * Outcome of {@link #resolveTableValuedFunction(String)}. {@link Resolved} carries the call
     * surface ({@code Routines} class + method + ordered params) and the routine-result
     * {@link TableRef}; the four failure arms map to the typed validate-time rejections the
     * {@code RoutineDirectiveResolver} surfaces.
     */
    public sealed interface RoutineResolution {
        record Resolved(String routinesClassName, String methodName, List<RoutineParam> params, TableRef resultTable)
            implements RoutineResolution {
            public Resolved { params = List.copyOf(params); }
        }
        record NotInCatalog() implements RoutineResolution {}
        /** The name resolves to a catalog table or view, not a function ({@code TableOptions} is not function-typed). */
        record NotATableValuedFunction() implements RoutineResolution {}
        /**
         * The function's table is in the catalog, but the generated {@code Routines} class has no
         * table-form convenience method for it (degenerate codegen); {@code detail} names what was probed.
         */
        record NoConvenienceMethod(String detail) implements RoutineResolution {}
        /**
         * The name resolves to a generated database routine that is not table-valued (a
         * procedure or a scalar / void function). jOOQ does not place these in {@code getTables()},
         * but it does generate a per-routine class in the schema's {@code routines} sub-package;
         * probing that package is what distinguishes "exists but is not table-valued" (this arm,
         * routed to a typed {@code Deferred}) from a genuinely absent name
         * ({@link NotInCatalog}, the structural rejection a typo gets).
         */
        record NonTableValuedRoutine(String detail) implements RoutineResolution {}
    }

    /**
     * Sub-taxonomy of outcomes for {@link #findForeignKeyRef(ForeignKey)}. Symmetric in spirit to
     * {@link TableResolution} with one failure arm: the reference-identity lookup resolves an FK
     * that already flowed out of the catalog, so ambiguity cannot apply. Lets
     * {@code BuildContext#synthesizeFkJoin} distinguish "endpoint
     * table missing" from "FK not in catalog" instead of conflating both into a single empty.
     */
    public sealed interface ForeignKeyResolution {
        /** The FK instance resolves to exactly one {@code Keys}-class constant in its holder schema. */
        record Resolved(ForeignKeyRef ref) implements ForeignKeyResolution {}

        /** The FK instance is not present in its holder schema's {@code Keys} class (defensive). */
        record NotInCatalog() implements ForeignKeyResolution {}

        /** Project to {@link Optional}{@code <ForeignKeyRef>} for callers that ignore the failure mode. */
        default Optional<ForeignKeyRef> asRef() {
            return this instanceof Resolved r ? Optional.of(r.ref()) : Optional.empty();
        }
    }

    /**
     * Sealed outcome of the scoped name lookup {@link #findForeignKey(String, String)}.
     * A {@code JooqCatalog}-local result type in the same family as {@link TableResolution},
     * {@link ForeignKeyResolution}, and {@link RoutineResolution}. It keeps the raw jOOQ
     * {@link ForeignKey} (a permitted holder inside the catalog boundary) on {@link Resolved} and
     * surfaces {@link Ambiguous} as a first-class arm so a cross-schema constraint-name collision
     * reaches author-facing call sites as a typed rejection instead of a silent first-hit.
     *
     * <p>Not in scope for {@code VariantCoverageTest} (which covers classification leaves) or
     * {@code SealedHierarchyDocCoverageTest} (which walks only the {@code Rejection} hierarchy);
     * documented here by javadoc, in the sibling-result-type convention.
     */
    public sealed interface ForeignKeyLookup {
        /** The name resolves (within scope) to exactly one FK; carries the raw jOOQ instance. */
        record Resolved(ForeignKey<?, ?> fk) implements ForeignKeyLookup {}

        /** No FK matches the name in either the SQL or jOOQ-constant namespace. */
        record NotInCatalog() implements ForeignKeyLookup {}

        /** More than one distinct FK matches after scoping; {@code schemas} names the colliding schemas. */
        record Ambiguous(List<String> schemas) implements ForeignKeyLookup {
            public Ambiguous { schemas = List.copyOf(schemas); }
        }
    }

    /**
     * Sealed outcome of the scoped primary-key name lookup {@link #findPrimaryKey}, the sibling of
     * {@link ForeignKeyLookup}: the raw jOOQ {@link org.jooq.UniqueKey} on {@link Resolved}, and a
     * cross-schema name collision the scope cannot narrow as {@link Ambiguous}.
     */
    public sealed interface PrimaryKeyLookup {
        /** The name resolves (within scope) to exactly one table's primary key. */
        record Resolved(org.jooq.UniqueKey<?> key) implements PrimaryKeyLookup {}

        /** No primary key matches the name in either the SQL or jOOQ-constant namespace. */
        record NotInCatalog() implements PrimaryKeyLookup {}

        /** More than one table's primary key matches after scoping; {@code schemas} names them. */
        record Ambiguous(List<String> schemas) implements PrimaryKeyLookup {
            public Ambiguous { schemas = List.copyOf(schemas); }
        }
    }

    /**
     * Sealed outcome of the directional single-hop FK search
     * {@link #findOutgoingFkToTable(String, String)}. Three arms rather than a presence, because
     * the two ways the search can fail are different facts about the schema and an author acts on
     * them differently: several candidates want one of them named, while none in the searched
     * direction wants either a constraint declared on the target side named explicitly or a path
     * through further tables. An {@link Optional} conflated the two, and the caller's message then
     * had to offer disambiguation to an author who had nothing to disambiguate.
     */
    public sealed interface OutgoingFkLookup {
        /** Exactly one FK leaves the source table for the target; carries the raw jOOQ instance. */
        record Unique(ForeignKey<?, ?> fk) implements OutgoingFkLookup {}

        /** Several FKs leave the source table for the target; {@code fkNames} names all of them. */
        record Ambiguous(List<String> fkNames) implements OutgoingFkLookup {
            public Ambiguous { fkNames = List.copyOf(fkNames); }
        }

        /**
         * No FK leaves the source table for the target. {@code reverseFkNames} names the FKs that
         * connect the two tables the other way round, declared on the target side, which is empty
         * when no foreign key connects them at all.
         */
        record NoneInDirection(List<String> reverseFkNames) implements OutgoingFkLookup {
            public NoneInDirection { reverseFkNames = List.copyOf(reverseFkNames); }
        }
    }
}
