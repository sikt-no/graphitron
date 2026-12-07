package no.sikt.graphitron.model.capture.store;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.sink.Progress;
import no.sikt.graphitron.model.config.OutboxConfig;
import no.sikt.graphitron.model.config.SessionStateConfig;
import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.model.config.WorkspaceModule;
import no.sikt.graphitron.model.lint.LintConfig;
import no.sikt.graphitron.model.run.OutputCoordinates;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static no.sikt.graphitron.model.Tables.STORE_GRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MODULE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MODULE_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_LINT_DISABLED_RULE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_LINT_EXCLUDED_TYPE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_ROLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTPUT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SCHEMA_EXTENSION;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SCHEMA_INPUT;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_HANDLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SESSION_SUPPLIED;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SUPERGRAPH;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_TENANT_COLUMN;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes what the run was configured with, as configured. Sixteen relations and twelve methods,
 * one per parameter or per group of parameters that arrive together, so a method is changed alone;
 * the mount and the unmount share theirs because one sealed value carries both.
 *
 * <p>Transcription and nothing else. The value types were validated by whoever built them, the
 * sealed ones already say which arm they are, and this class resolves nothing, compares nothing and
 * defaults nothing. A parameter the run was not asked for has no value to write, so no row is
 * written: absence is a missing row, which is the one spelling of it a reader cannot confuse with a
 * configured blank.
 *
 * <p>The rows say what the run held rather than what the run then did with it. The recipe's
 * patterns are recorded including ones that matched no file, which is what lets a currency check
 * re-expand them over the base directory without building the module; which files they actually
 * resolved to is the reading's business and lands in {@code store_graph_source}.
 *
 * <p>Staged, per graph. A changed configuration stages every relation's rows, deletes the graph's
 * rows the stage lacks, which are the parameters the author removed from the build file and which
 * an upsert cannot find, and merges the stage in, a row written only where it changed. The
 * relations are listed parents first; the prune walks the list backwards and the merge forwards,
 * which is what lets {@code store_graph_session_handle} hold a foreign key into the supplied row
 * beside it. An unchanged configuration is not staged at all.
 *
 * <p>The graph's own anchor row is not written here. Every relation below holds a foreign key into
 * {@code store_graph}, so the reading that mints it has to have run first; {@code ModelCapture}
 * orders the two.
 */
public final class StoreEntries {

    private StoreEntries() {}

    /**
     * The three {@code store_graph_schema_input.kind} values. Closed by the relation's own
     * {@code CHECK}, which is the taxonomy of record: a value spelled here that the constraint does
     * not admit is refused at the insert rather than stored.
     *
     * <p>The decode that reads these rows back spells them a second time, in the gatherer this one
     * stands beside, and the constraint only catches a value neither of them admits. What holds the
     * two spellings together meanwhile is a round trip over this writer and that decode, and it is
     * a case rather than a constraint because that is the shape the question has: the taxonomy is
     * agreed on or it is not, and only reading a row back can say which.
     */
    private static final String KIND_PATTERN = "pattern";
    private static final String KIND_FILE = "file";
    private static final String KIND_NAMED = "named";

    /**
     * Makes {@code graph}'s configuration rows be exactly what {@code config} declares.
     *
     * <p>The graph is a parameter rather than read off the configuration: a run that declared
     * nothing at all still has rows to prune and nothing left to say whose they were.
     *
     * <p>Vouched as the classpath and the catalog are: the graph's row keeps a stamp of what this
     * was last handed, written after the rows commit, so a capture stopped before it reads as
     * changed next time. A configuration whose stamp has not moved is not gathered at all, so an
     * unchanged reading writes no row of these relations.
     *
     * @param classpath the compile classpath the build tool resolved for the run, which is
     *                  configuration the build declares rather than a corpus this reads
     * @return whether the configuration is what the graph was last captured with
     */
    public static boolean write(DSLContext dsl, String graph, SubjectConfig config,
                                List<ClasspathEntry> classpath) {
        String stamp = stampOf(config, classpath);
        boolean unchanged = stamp.equals(dsl.select(STORE_GRAPH.CONFIGURATION_STAMP).from(STORE_GRAPH)
            .where(STORE_GRAPH.GRAPH_NAME.eq(graph)).fetchOne(STORE_GRAPH.CONFIGURATION_STAMP));
        Progress.started(dsl, graph, GATHERER);
        if (!unchanged) {
            dsl.transaction(tx -> gather(tx.dsl(), graph, config, classpath));
            dsl.update(STORE_GRAPH).set(STORE_GRAPH.CONFIGURATION_STAMP, stamp)
                .where(STORE_GRAPH.GRAPH_NAME.eq(graph)).execute();
        }
        Progress.completed(dsl, graph, GATHERER);
        return unchanged;
    }

    /**
     * Everything {@link #gather} writes from, as one stamp. The lint's rule ids are a set, whose
     * order can differ between JVMs, so they are sorted; every other part iterates in its declared
     * order.
     */
    private static String stampOf(SubjectConfig config, List<ClasspathEntry> classpath) {
        var parts = List.of(config.recipe(), config.jooqPackage(), config.supergraph(), config.output(),
            config.tenantColumn(), new TreeSet<>(config.lint().disabledRuleIds()),
            config.lint().excludedTypePatterns(), config.sessionState(), config.maxAllowedPageSize(),
            config.outbox(), classpath);
        var text = parts.stream().map(String::valueOf).collect(Collectors.joining("\n"));
        return SourceStamp.of(text.getBytes(StandardCharsets.UTF_8));
    }

    /** This gatherer's row in {@code store_graph_progress}. */
    private static final String GATHERER = "store";

    /**
     * Stages every relation's rows, then prunes the graph's rows the stage lacks, leaf to root, and
     * merges the stage in, root to leaf. Every level is filled, an absent parameter's with no row,
     * so a stage table never carries a previous reading's rows into this one.
     */
    private static void gather(DSLContext dsl, String graph, SubjectConfig config,
                               List<ClasspathEntry> classpath) {
        var rows = new Staged(graph);
        config.recipe().ifPresent(recipe -> {
            schemaInputs(rows, recipe);
            schemaExtensions(rows, recipe);
        });
        config.supergraph().ifPresent(name -> supergraph(rows, name));
        config.output().ifPresent(output -> output(rows, output));
        config.tenantColumn().ifPresent(column -> tenantColumn(rows, column));
        config.maxAllowedPageSize().ifPresent(max -> maxAllowedPageSize(rows, max));
        lintExcludedTypes(rows, config.lint());
        lintDisabledRules(rows, config.lint());
        sessionState(rows, config.sessionState());
        outbox(rows, config.outbox());
        dependencies(rows, classpath);
        modules(rows, classpath);
        for (Level level : LEVELS) {
            RuleText.fill(dsl, level.target(), level.key(), level.columns(), rows.of(level));
        }
        for (Level level : LEVELS.reversed()) {
            RuleText.prune(dsl, level.target(), level.key(), noCondition(), graph);
        }
        for (Level level : LEVELS) {
            RuleText.merge(dsl, level.target(), level.key(), level.key(), level.columns(), graph);
        }
    }

    /**
     * One relation this gatherer writes, and the columns it stages, every column the relation has.
     * Its identity is its key: no dependent's foreign key holds a column outside it.
     */
    private record Level(Table<?> target, List<Field<?>> columns) {

        Level(Table<?> target, Field<?>... columns) {
            this(target, List.of(columns));
        }

        List<Field<?>> key() {
            return List.copyOf(target.getPrimaryKey().getFields());
        }
    }

    private static final Level SCHEMA_INPUT = new Level(STORE_GRAPH_SCHEMA_INPUT,
        STORE_GRAPH_SCHEMA_INPUT.GRAPH_NAME, STORE_GRAPH_SCHEMA_INPUT.ORDINAL, STORE_GRAPH_SCHEMA_INPUT.KIND,
        STORE_GRAPH_SCHEMA_INPUT.ENTRY_VALUE, STORE_GRAPH_SCHEMA_INPUT.TAG,
        STORE_GRAPH_SCHEMA_INPUT.DESCRIPTION_NOTE);
    private static final Level SCHEMA_EXTENSION = new Level(STORE_GRAPH_SCHEMA_EXTENSION,
        STORE_GRAPH_SCHEMA_EXTENSION.GRAPH_NAME, STORE_GRAPH_SCHEMA_EXTENSION.ORDINAL,
        STORE_GRAPH_SCHEMA_EXTENSION.EXTENSION);
    private static final Level SUPERGRAPH = new Level(STORE_GRAPH_SUPERGRAPH,
        STORE_GRAPH_SUPERGRAPH.GRAPH_NAME, STORE_GRAPH_SUPERGRAPH.SUPERGRAPH_NAME);
    private static final Level OUTPUT = new Level(STORE_GRAPH_OUTPUT,
        STORE_GRAPH_OUTPUT.GRAPH_NAME, STORE_GRAPH_OUTPUT.OUTPUT_PACKAGE, STORE_GRAPH_OUTPUT.JOOQ_PACKAGE,
        STORE_GRAPH_OUTPUT.OUTPUT_DIRECTORY, STORE_GRAPH_OUTPUT.RESOURCES_DIRECTORY);
    private static final Level TENANT_COLUMN = new Level(STORE_GRAPH_TENANT_COLUMN,
        STORE_GRAPH_TENANT_COLUMN.GRAPH_NAME, STORE_GRAPH_TENANT_COLUMN.COLUMN_NAME);
    private static final Level MAX_ALLOWED_PAGE_SIZE = new Level(STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE,
        STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE.GRAPH_NAME, STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE.MAX_PAGE_SIZE);
    private static final Level LINT_EXCLUDED_TYPE = new Level(STORE_GRAPH_LINT_EXCLUDED_TYPE,
        STORE_GRAPH_LINT_EXCLUDED_TYPE.GRAPH_NAME, STORE_GRAPH_LINT_EXCLUDED_TYPE.ORDINAL,
        STORE_GRAPH_LINT_EXCLUDED_TYPE.TYPE_PATTERN);
    private static final Level LINT_DISABLED_RULE = new Level(STORE_GRAPH_LINT_DISABLED_RULE,
        STORE_GRAPH_LINT_DISABLED_RULE.GRAPH_NAME, STORE_GRAPH_LINT_DISABLED_RULE.RULE_ID);
    private static final Level SESSION_SUPPLIED = new Level(STORE_GRAPH_SESSION_SUPPLIED,
        STORE_GRAPH_SESSION_SUPPLIED.GRAPH_NAME);
    private static final Level SESSION_HANDLE = new Level(STORE_GRAPH_SESSION_HANDLE,
        STORE_GRAPH_SESSION_HANDLE.GRAPH_NAME, STORE_GRAPH_SESSION_HANDLE.HANDLE_CLASS);
    private static final Level OUTBOX = new Level(STORE_GRAPH_OUTBOX,
        STORE_GRAPH_OUTBOX.GRAPH_NAME, STORE_GRAPH_OUTBOX.TABLE_NAME, STORE_GRAPH_OUTBOX.FUNCTION_NAME,
        STORE_GRAPH_OUTBOX.PAYLOAD_MAPPING);
    private static final Level OUTBOX_ROLE = new Level(STORE_GRAPH_OUTBOX_ROLE,
        STORE_GRAPH_OUTBOX_ROLE.GRAPH_NAME, STORE_GRAPH_OUTBOX_ROLE.KIND, STORE_GRAPH_OUTBOX_ROLE.ROLE,
        STORE_GRAPH_OUTBOX_ROLE.NAME);
    private static final Level OUTBOX_PAYLOAD_ENTRY = new Level(STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY,
        STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.GRAPH_NAME, STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.POSITION,
        STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.KEY_NAME, STORE_GRAPH_OUTBOX_PAYLOAD_ENTRY.BOUND_TO);
    private static final Level DEPENDENCY = new Level(STORE_GRAPH_DEPENDENCY,
        STORE_GRAPH_DEPENDENCY.GRAPH_NAME, STORE_GRAPH_DEPENDENCY.SOURCE_NAME, STORE_GRAPH_DEPENDENCY.KIND,
        STORE_GRAPH_DEPENDENCY.ORIGIN, STORE_GRAPH_DEPENDENCY.COORDINATE, STORE_GRAPH_DEPENDENCY.POSITION);
    private static final Level MODULE = new Level(STORE_GRAPH_MODULE,
        STORE_GRAPH_MODULE.GRAPH_NAME, STORE_GRAPH_MODULE.COORDINATE, STORE_GRAPH_MODULE.BASE_DIRECTORY,
        STORE_GRAPH_MODULE.CLASSES_DIRECTORY, STORE_GRAPH_MODULE.BUILD_DIRECTORY);
    private static final Level MODULE_ENTRY = new Level(STORE_GRAPH_MODULE_ENTRY,
        STORE_GRAPH_MODULE_ENTRY.GRAPH_NAME, STORE_GRAPH_MODULE_ENTRY.SOURCE_NAME,
        STORE_GRAPH_MODULE_ENTRY.COORDINATE);

    /**
     * Every relation this gatherer writes, parents first, which is the order the merge takes and the
     * prune takes reversed: the supplied row before the handle that references it, the outbox before
     * its roles and payload entries, a dependency and a module before the entry naming both. Listed
     * rather than found by prefix: {@code store_graph} and {@code store_graph_source} share the
     * prefix and are not this gatherer's, and a relation staged above and not here would never reach
     * the store.
     */
    private static final List<Level> LEVELS = List.of(
        SCHEMA_INPUT, SCHEMA_EXTENSION, SUPERGRAPH, OUTPUT, TENANT_COLUMN, MAX_ALLOWED_PAGE_SIZE,
        LINT_EXCLUDED_TYPE, LINT_DISABLED_RULE, SESSION_SUPPLIED, SESSION_HANDLE,
        OUTBOX, OUTBOX_ROLE, OUTBOX_PAYLOAD_ENTRY, DEPENDENCY, MODULE, MODULE_ENTRY);

    /** The rows one reading stages, by level, each led by the graph. */
    private static final class Staged {

        private final String graph;
        private final Map<Level, List<Object[]>> rows = new HashMap<>();

        Staged(String graph) {
            this.graph = graph;
        }

        /** A row of {@code level}: the graph, then {@code values} in its other columns' order. */
        void add(Level level, Object... values) {
            var row = new Object[values.length + 1];
            row[0] = graph;
            System.arraycopy(values, 0, row, 1, values.length);
            rows.computeIfAbsent(level, ignored -> new ArrayList<>()).add(row);
        }

        List<Object[]> of(Level level) {
            return rows.getOrDefault(level, List.of());
        }
    }

    /**
     * A recipe entry paired with the position that keys it and the taxonomy that spells it. The
     * kind and the value come off one dispatch over the entry seal, so the two cannot be read from
     * different arms of it.
     */
    private record Numbered(int ordinal, SchemaRecipe.Binding binding, String kind, String value) {}

    private static Numbered numbered(int ordinal, SchemaRecipe.Binding binding) {
        return switch (binding.entry()) {
            case SchemaRecipe.Entry.Pattern pattern ->
                new Numbered(ordinal, binding, KIND_PATTERN, pattern.glob());
            case SchemaRecipe.Entry.Literal literal -> new Numbered(ordinal, binding,
                switch (literal.source()) {
                    case SchemaSource.File ignored -> KIND_FILE;
                    case SchemaSource.Named ignored -> KIND_NAMED;
                },
                literal.source().sourceName());
        };
    }

    /**
     * The recipe's bindings, keyed by their position in it. The ordinal is the recipe's spine and
     * the reason the three entry kinds share one relation rather than taking one each: splitting
     * them would shatter the one ordering the recipe has.
     *
     * <p>The tag and the description note are transcribed rather than treated as decoration. A run
     * stamps them onto every element of the source they bind, so a replay that dropped them would
     * mint different rows than the graph's own build did.
     */
    private static void schemaInputs(Staged rows, SchemaRecipe recipe) {
        var bindings = recipe.bindings();
        IntStream.range(0, bindings.size()).mapToObj(i -> numbered(i, bindings.get(i)))
            .forEach(entry -> rows.add(SCHEMA_INPUT, entry.ordinal(), entry.kind(), entry.value(),
                entry.binding().tag().orElse(null), entry.binding().descriptionNote().orElse(null)));
    }

    /**
     * The extensions a schema file has to carry to be read. A per-run set rather than a per-binding
     * one, which is why it is its own relation beside the bindings rather than a column on them.
     */
    private static void schemaExtensions(Staged rows, SchemaRecipe recipe) {
        var extensions = recipe.extensions();
        for (int i = 0; i < extensions.size(); i++) {
            rows.add(SCHEMA_EXTENSION, i, extensions.get(i));
        }
    }

    /**
     * The output coordinates, which travel together: they are present together on a
     * generating run and absent together on a validating one. A validate-only run carries a
     * package sentinel to satisfy its context's non-null contract, and {@link SubjectConfig} has
     * already turned that into the absence it is, so there is nothing to strip here.
     */
    private static void output(Staged rows, OutputCoordinates output) {
        rows.add(OUTPUT, output.outputPackage(), output.jooqPackage(), output.outputDirectory().toString(),
            output.resourcesDirectory().toString());
    }

    /**
     * Which supergraph this graph declared itself a subgraph of. The row's presence is the fact, so
     * a standalone graph and a graph nobody asked leave the same absence, which is the answer both
     * want: not a peer.
     */
    private static void supergraph(Staged rows, String supergraph) {
        rows.add(SUPERGRAPH, supergraph);
    }

    /** The database-per-tenant column, where the build declared one. */
    private static void tenantColumn(Staged rows, String column) {
        rows.add(TENANT_COLUMN, column);
    }

    /** The largest page a connection returns, where the build declared one. */
    private static void maxAllowedPageSize(Staged rows, int max) {
        rows.add(MAX_ALLOWED_PAGE_SIZE, max);
    }

    /**
     * The classpath's entries, as the producer resolved them, each at its position. Keyed by the
     * entry, so an entry a producer lists twice is one row, the first saying what it is and where
     * it stands. Positions count the rows written, so they run without gaps.
     */
    private static void dependencies(Staged rows, List<ClasspathEntry> classpath) {
        var byName = new LinkedHashMap<String, ClasspathEntry>();
        classpath.forEach(entry -> byName.putIfAbsent(entry.path().toString(), entry));
        int position = 0;
        for (var e : byName.entrySet()) {
            rows.add(DEPENDENCY, e.getKey(), e.getValue().kind().name(), e.getValue().origin().name(),
                e.getValue().coordinate(), position++);
        }
    }

    /**
     * The workspace modules the classpath's entries are forms of, and which entry each one is. A
     * module two entries are forms of is one row, the first saying where it lives.
     */
    private static void modules(Staged rows, List<ClasspathEntry> classpath) {
        var modules = new LinkedHashMap<String, WorkspaceModule>();
        var entries = new LinkedHashMap<String, String>();
        for (ClasspathEntry entry : classpath) {
            if (entry.module() == null) continue;
            modules.putIfAbsent(entry.module().coordinate(), entry.module());
            entries.putIfAbsent(entry.path().toString(), entry.module().coordinate());
        }
        modules.values().forEach(module -> rows.add(MODULE, module.coordinate(),
            module.baseDirectory().toString(), module.classesDirectory().toString(),
            module.buildDirectory().toString()));
        entries.forEach((sourceName, coordinate) -> rows.add(MODULE_ENTRY, sourceName, coordinate));
    }

    /**
     * The type-name globs excluded from the lint engine, keyed by position: the configured value is
     * a list and the order is the author's.
     */
    private static void lintExcludedTypes(Staged rows, LintConfig lint) {
        var patterns = lint.excludedTypePatterns();
        for (int i = 0; i < patterns.size(); i++) {
            rows.add(LINT_EXCLUDED_TYPE, i, patterns.get(i));
        }
    }

    /**
     * The rule ids the author disabled, a lint rule's or a warning-severity defect's code, keyed by
     * the id: the configured value is a set.
     */
    private static void lintDisabledRules(Staged rows, LintConfig lint) {
        lint.disabledRuleIds().stream().sorted().forEach(id -> rows.add(LINT_DISABLED_RULE, id));
    }

    /**
     * The {@code <outbox>} block, as authored: the block row, its role bindings and the entries of
     * its payload mapping. Row presence is the fact, so a build with no block writes nothing, and
     * nothing is resolved here: the table, the function and the roles are names the derivation
     * resolves against the catalog. The payload's entries are decoded the way the generic argMapping
     * writer decodes a mapping the SDL carries; a string that does not parse never gets here,
     * {@link OutboxConfig#from} refusing it while the pom is read.
     */
    private static void outbox(Staged rows, OutboxConfig outbox) {
        if (!outbox.isConfigured()) {
            return;
        }
        rows.add(OUTBOX, outbox.table().orElse(null), outbox.function().orElse(null),
            outbox.payload().orElse(null));
        outbox.columns().forEach((name, column) -> rows.add(OUTBOX_ROLE, "COLUMN", name, column));
        outbox.parameters().forEach((name, parameter) -> rows.add(OUTBOX_ROLE, "PARAMETER", name, parameter));
        outbox.payload().ifPresent(mapping -> {
            List<ArgMappingSigil.Entry> entries;
            try {
                entries = ArgMappingSigil.entries(mapping);
            } catch (no.sikt.graphitron.model.selection.GraphQLSelectionParseException e) {
                return;
            }
            for (int position = 0; position < entries.size(); position++) {
                var e = entries.get(position);
                rows.add(OUTBOX_PAYLOAD_ENTRY, position, e.parameter(), e.boundTo());
            }
        });
    }

    /**
     * The session-state configuration, as authored. Row presence is the fact: a block yields the
     * supplied row, and a named handle class adds the handle row beside it. Only the authored
     * class name lands here; what the class offers is read from the classpath corpus, never
     * resolved at capture.
     *
     * <p>The switch is exhaustive over the seal, so a third form of the parameter is a compile
     * error here rather than a configuration nothing transcribes. Two relations rather than a
     * nullable column because the handle is optional and a handle without the switch is a defect,
     * which the foreign key between them states.
     */
    private static void sessionState(Staged rows, SessionStateConfig sessionState) {
        switch (sessionState) {
            case SessionStateConfig.None ignored -> { }
            case SessionStateConfig.Callbacks callbacks -> {
                rows.add(SESSION_SUPPLIED);
                callbacks.handleType().ifPresent(handleClass -> rows.add(SESSION_HANDLE, handleClass));
            }
        }
    }
}
