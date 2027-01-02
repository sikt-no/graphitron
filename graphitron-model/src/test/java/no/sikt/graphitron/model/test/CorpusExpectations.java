package no.sikt.graphitron.model.test;

import no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax;
import graphql.language.StringValue;
import graphql.parser.Parser;
import graphql.schema.idl.SchemaParser;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.RowN;
import org.jooq.Select;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The corpus's fact expectations: what each document says its own graph's rows are, read out of the
 * store rather than off the AST.
 *
 * <p>A document states an expectation by applying the prelude's {@code @expectEquals} directive to the
 * schema, once per asserted relation:
 *
 * <pre>{@code
 * extend schema @expectEquals(relation: "graphitron_occurrence_column", rows: """
 *   coordinate,   table_name, column_name
 *   Country.name, country,    country
 *   """)
 * }</pre>
 *
 * <p><b>The block is a relation literal.</b> The header names columns, each line is a row, and the
 * coordinate is a column like any other, so a use-keyed relation a coordinate-level directive
 * structurally cannot key is assertable on the same mechanism. {@code graph_name} is the one column a
 * document never spells: it is the document's own identity, supplied here.
 *
 * <p><b>Nothing here owns a CSV parser.</b> Capture writes the application as rows
 * ({@code graphql_directive_application} at the schema block's coordinate, plus its argument child, the argument value in
 * {@code AstPrinter} form), {@link Parser#parseValue} recovers the block's text, and
 * {@link DSLContext#fetchFromCSV} turns it into a result whose field names are the header. Quoting,
 * embedded separators and escaping are graphql-java's and jOOQ's problem. Cells and headers are
 * trimmed, so a document may pad its columns for legibility.
 *
 * <p><b>The comparison is set equality per document and relation</b>, and a failure is a row. The
 * union of a document's blocks for one relation equals that relation's rows in that document's graph,
 * projected onto the named columns, which is what makes a coordinate that silently starts producing a
 * row fail. It runs as one query per relation and column list: an anti-join in both directions
 * between the expectation rows, standing in the query as a {@code VALUES} table, and the relation's
 * own rows.
 */
public final class CorpusExpectations {

    private CorpusExpectations() {}

    /** The directive a document applies to the schema to state an expectation. */
    public static final String DIRECTIVE = "expectEquals";

    /**
     * The subset directive's name. Where {@link #DIRECTIVE} says these are the relation's rows,
     * this one says these are among them, which is the difference between a document that owns a
     * relation's whole population and one that has something to say about part of it.
     *
     * <p>Both are needed and neither subsumes the other. Set equality is the stronger claim and the
     * one that catches a coordinate that silently starts producing a row, so a document about a
     * sparse relation should keep it. It is unusable on a relation that is total by design: one row
     * per field of the graph means every document restating the prelude's own fields, which buries
     * the row the document is actually about and freezes the prelude. Containment is what lets such
     * a relation be asserted at all.
     */
    public static final String CONTAINS_DIRECTIVE = "assertContains";

    /**
     * The absence directive's name: these rows are not among the relation's. The claim containment
     * cannot make, and the one a relation that is total by design needs when the point is a row
     * that must not be there, a declaration that lost or a location nobody granted.
     */
    public static final String ABSENT_DIRECTIVE = "assertAbsent";

    /**
     * The emptiness directive's name: the relation holds no row, for the document's graph where the
     * relation carries one and in the store where it does not, the rule every mode shares. Takes no
     * rows, so it reads as what it claims rather than as an equality block with nothing in it.
     */
    public static final String EMPTY_DIRECTIVE = "assertEmpty";

    /**
     * What a block claims about the relation: all of its rows, some of them, none of them, or that it
     * holds none at all.
     */
    public enum Mode {
        /** The relation's rows are exactly the declared ones. */
        EQUALS,
        /** The declared rows are among the relation's, which may hold others. */
        CONTAINS,
        /** None of the declared rows is among the relation's. */
        ABSENT,
        /** The relation holds no row, in the document's graph or, for a relation with none, the store. */
        EMPTY
    }

    /** The column every expectation carries and no document spells: the document's own identity. */
    public static final String GRAPH_COLUMN = "graph_name";

    /** The column a relation keyed by an ordered classpath leads with in place of a graph. */
    private static final String CLASSPATH_COLUMN = "classpath_id";

    /**
     * The store's identifiers are unquoted DDL, so the engine folds them upward and a quoted
     * lower-case name finds nothing. Every name a document writes goes through here, which is also
     * what lets a document spell a relation the way its own DDL and its comments do.
     */
    private static org.jooq.Name id(String... parts) {
        return DSL.name(java.util.Arrays.stream(parts)
            .map(part -> part.toUpperCase(java.util.Locale.ROOT))
            .toArray(String[]::new));
    }

    /**
     * One assertion application: the graph that wrote it, its relation, its header and its rows, plus
     * any line whose cell count disagrees with the header, the mode its directive names, and the
     * {@code where} that narrows the relation, or none. A ragged line is carried rather than thrown
     * on, so the well-formedness floor reports it as the defect it is.
     */
    public record Block(String graph, String relation, List<String> columns, List<List<String>> rows,
                        List<String> raggedLines, Mode mode, String where) {

        /** A block in the equality mode, which is what every caller predating containment wants. */
        public Block(String graph, String relation, List<String> columns, List<List<String>> rows,
                     List<String> raggedLines) {
            this(graph, relation, columns, rows, raggedLines, Mode.EQUALS);
        }

        /** A block over the whole relation, which is every block that states no {@code where}. */
        public Block(String graph, String relation, List<String> columns, List<List<String>> rows,
                     List<String> raggedLines, Mode mode) {
            this(graph, relation, columns, rows, raggedLines, mode, null);
        }
    }

    /**
     * One divergence between a document's expectation and its graph's rows, which is the failure
     * shape: the side that is missing the row names which of the two it is.
     */
    public record Divergence(String relation, String graph, Side side, List<String> values) {

        /** Which side lacks the row: the store produced it and no block declared it, or the reverse. */
        public enum Side {
            /** A block declares the row and the relation does not hold it. */
            NOT_PRODUCED,
            /** The relation holds the row and no block declares it. */
            NOT_DECLARED,
            /** A block declares the row absent and the relation holds it. */
            PRESENT
        }

        @Override
        public String toString() {
            return "%-13s %-40s %s %s".formatted(side, relation, graph, values);
        }
    }

    /**
     * Every assertion application in the store, in graph and application order. Both directives, and
     * the application's own directive name is what carries the mode: two applications of different
     * directives on one schema are two blocks making two different claims, and the name is the only
     * thing that distinguishes them once they are rows.
     */
    public static List<Block> blocks(DSLContext dsl) {
        return blocks(dsl, DSL.noCondition());
    }


    private static List<Block> blocks(DSLContext dsl, Condition written) {
        var arguments = dsl
            .select(DSL.field(id("d", "graph_name"), String.class),
                DSL.field(id("d", "ordinal"), Integer.class),
                DSL.field(id("a", "directive_argument_name"), String.class),
                DSL.field(id("a", "value_sdl"), String.class),
                DSL.field(id("d", "directive_name"), String.class))
            .from(DSL.table(id("graphql_directive_application")).as("D"))
            .join(DSL.table(id("graphql_directive_application_arg")).as("A"))
            .on(DSL.field(id("a", "graph_name"), String.class)
                .eq(DSL.field(id("d", "graph_name"), String.class)))
            .and(DSL.field(id("a", "coordinate"), String.class)
                .eq(DSL.field(id("d", "coordinate"), String.class)))
            .and(DSL.field(id("a", "directive_name"), String.class)
                .eq(DSL.field(id("d", "directive_name"), String.class)))
            .and(DSL.field(id("a", "ordinal"), Integer.class)
                .eq(DSL.field(id("d", "ordinal"), Integer.class)))
            // The schema block's own applications, which is what these expectations are written
            // on: one relation holds every site now, and the coordinate is what selects this one.
            .where(DSL.field(id("d", "coordinate"), String.class)
                .eq(SchemaCoordinateSyntax.ofSchema()))
            .and(DSL.field(id("d", "directive_name"), String.class)
                .in(DIRECTIVE, CONTAINS_DIRECTIVE, ABSENT_DIRECTIVE, EMPTY_DIRECTIVE))
            .and(written)
            .orderBy(DSL.field(id("d", "graph_name")), DSL.field(id("d", "ordinal")))
            .fetch();

        record Application(String graph, int ordinal, String directive) {}
        var byApplication = new LinkedHashMap<Application, Map<String, String>>();
        for (var row : arguments) {
            byApplication
                .computeIfAbsent(new Application(row.value1(), row.value2(), row.value5()),
                    k -> new LinkedHashMap<>())
                .put(row.value3(), text(row.value4()));
        }

        var blocks = new ArrayList<Block>();
        for (var entry : byApplication.entrySet()) {
            String relation = entry.getValue().get("relation");
            String where = entry.getValue().get("where");
            if (EMPTY_DIRECTIVE.equals(entry.getKey().directive())) {
                blocks.add(empty(entry.getKey().graph(), relation, where));
                continue;
            }
            String csv = entry.getValue().get("rows");
            if (relation == null || csv == null) {
                throw new AssertionError("document " + entry.getKey().graph() + " applies @"
                    + DIRECTIVE + " without both arguments, which the directive's own signature "
                    + "makes impossible: " + entry.getValue().keySet());
            }
            var block = decode(dsl, entry.getKey().graph(), relation.strip(), csv);
            blocks.add(new Block(block.graph(), block.relation(), block.columns(), block.rows(),
                block.raggedLines(), mode(entry.getKey().directive()), predicate(where)));
        }
        return List.copyOf(blocks);
    }

    /** The mode an assertion directive's name carries. */
    private static Mode mode(String directive) {
        return switch (directive) {
            case CONTAINS_DIRECTIVE -> Mode.CONTAINS;
            case ABSENT_DIRECTIVE -> Mode.ABSENT;
            case EMPTY_DIRECTIVE -> Mode.EMPTY;
            default -> Mode.EQUALS;
        };
    }

    /** An {@code @assertEmpty} block, which has a relation and at most a predicate. */
    private static Block empty(String graph, String relation, String where) {
        if (relation == null) {
            throw new AssertionError("document " + graph + " applies @" + EMPTY_DIRECTIVE
                + " without a relation, which the directive's own signature makes impossible");
        }
        return new Block(graph, relation.strip(), List.of(), List.of(), List.of(), Mode.EMPTY,
            predicate(where));
    }

    /** A {@code where} as the condition it states, or none where it states none. */
    private static String predicate(String where) {
        return where == null || where.isBlank() ? null : where.strip();
    }

    /**
     * The blocks one document declares, read off its own SDL instead of out of a capture.
     *
     * <p>The sibling of {@link #blocks(DSLContext)}, for the one reader that needs a document's
     * declarations without standing up a store: a documentation example showing a fact document's
     * asserted rows, rendered by {@code ManualExamples}. Both entry points end in {@link #decode}, so the CSV half is one
     * implementation and cannot answer two ways; what differs is only how the application is
     * located, a graphql-java parse here against the transcribed directive rows there.
     *
     * <p>What a declaration read this way is worth is not this method's claim to make. A block
     * says a relation holds these rows, and only {@code FactExpectationTest} checks that, in
     * both directions, against a real capture. A reader deriving coverage from these rows is
     * leaning on that check having run, which it has: the two are gates in the same build.
     *
     * @param csvReader any {@link DSLContext}, used only for {@link DSLContext#fetchFromCSV}; a
     *                  connectionless {@code DSL.using(SQLDialect.SQLITE)} is enough
     */
    public static List<Block> declaredBlocks(DSLContext csvReader, String graph, String sdl) {
        var blocks = new ArrayList<Block>();
        for (var extension : new SchemaParser().parse(sdl).getSchemaExtensionDefinitions()) {
            for (var directive : extension.getDirectives(EMPTY_DIRECTIVE)) {
                blocks.add(empty(graph, stringArgument(directive, "relation"),
                    optionalStringArgument(directive, "where")));
            }
            for (var name : List.of(DIRECTIVE, CONTAINS_DIRECTIVE, ABSENT_DIRECTIVE)) {
                for (var directive : extension.getDirectives(name)) {
                    var block = decode(csvReader, graph,
                        stringArgument(directive, "relation").strip(),
                        stringArgument(directive, "rows"));
                    blocks.add(new Block(block.graph(), block.relation(), block.columns(),
                        block.rows(), block.raggedLines(), mode(name),
                        predicate(optionalStringArgument(directive, "where"))));
                }
            }
        }
        return List.copyOf(blocks);
    }

    /** One string-valued argument a parsed directive application may leave out. */
    private static String optionalStringArgument(graphql.language.Directive directive, String name) {
        return directive.getArgument(name) == null ? null : stringArgument(directive, name);
    }

    /** One string-valued argument of a parsed directive application. */
    private static String stringArgument(graphql.language.Directive directive, String name) {
        var argument = directive.getArgument(name);
        if (argument == null || !(argument.getValue() instanceof StringValue value)) {
            throw new AssertionError("@" + DIRECTIVE + " applied without a string " + name
                + " argument, which the directive's own signature makes impossible");
        }
        return value.getValue();
    }

    /**
     * The divergences between every block in the store and the relations it names, one query per
     * relation and column list. An empty list is agreement.
     */
    public static List<Divergence> divergences(DSLContext dsl, List<Block> blocks) {
        // Grouped by mode as well as by relation and columns, because the two modes are two
        // different questions about one relation and folding them would let a containment block
        // widen an equality block's declared set.
        record Group(String relation, List<String> columns, Mode mode, String where) {}
        var grouped = new LinkedHashMap<Group, List<Block>>();
        for (Block block : blocks) {
            grouped.computeIfAbsent(
                new Group(block.relation(), block.columns(), block.mode(), block.where()),
                k -> new ArrayList<>()).add(block);
        }
        var divergences = new ArrayList<Divergence>();
        for (var entry : grouped.entrySet()) {
            divergences.addAll(compare(dsl, entry.getKey().relation(), entry.getKey().columns(),
                entry.getKey().mode(), entry.getKey().where(), entry.getValue()));
        }
        return List.copyOf(divergences);
    }

    /**
     * Whether {@code relation} carries the document's identity, which decides whether an
     * expectation over it is scoped to the document that stated it.
     *
     * <p>A relation without one is not a loophole: the classpath and the catalog are read once for
     * the store and carry no graph, so what a document says about them is a claim about the store
     * every document shares. Stating such a claim is the point, a document naming a class being
     * the only way to assert what a reading of that class found. Such a claim can only add to or
     * subtract from that store: a document owns its graph, and no document owns the store.
     *
     * <p>A relation keyed by an ordered classpath rather than by a graph carries the document's
     * identity too, through the classpath its graph reads: what it holds for that classpath is what
     * the document's graph resolves, and it is compared on those rows alone.
     */
    public static boolean partitioned(DSLContext dsl, String relation) {
        return PARTITIONED.computeIfAbsent(relation.toUpperCase(Locale.ROOT), ignored -> dsl.fetchCount(
            DSL.table(id("INFORMATION_SCHEMA", "COLUMNS")),
            DSL.field(id("TABLE_NAME"), String.class).equalIgnoreCase(relation)
                .and(DSL.field(id("COLUMN_NAME"), String.class).equalIgnoreCase(GRAPH_COLUMN))) > 0
            || throughClasspath(relation));
    }

    /**
     * {@link #partitioned} and {@link #timestampColumns} by upper-cased relation, asked of the catalog
     * once a JVM: every store is booted from the one fact schema, and the case-blind match on a
     * catalog view scans every column the schema has, once per claim when asked each time.
     */
    private static final Map<String, Boolean> PARTITIONED = new ConcurrentHashMap<>();

    private static final Map<String, Set<String>> TIMESTAMP_COLUMNS = new ConcurrentHashMap<>();

    /**
     * Whether {@code relation} is keyed by an ordered classpath and carries no graph of its own, so
     * a graph reaches its rows through the classpath {@code code_graph_classpath} names for it.
     */
    private static boolean throughClasspath(String relation) {
        for (var table : no.sikt.graphitron.model.Public.PUBLIC.getTables()) {
            if (table.getName().equalsIgnoreCase(relation)) {
                return table.field(CLASSPATH_COLUMN.toUpperCase(java.util.Locale.ROOT)) != null
                    && table.field(GRAPH_COLUMN.toUpperCase(java.util.Locale.ROOT)) == null;
            }
        }
        return false;
    }

    /**
     * The rows of a classpath-keyed relation, each beside every graph reading its classpath, so
     * the document's identity is a column of them as it is of a graph-keyed relation.
     */
    private static Table<?> withGraphs(String relation) {
        var r = DSL.table(id(relation)).as("R");
        var g = DSL.table(id("code_graph_classpath")).as("G");
        return DSL.select(r.asterisk(), DSL.field(id("G", GRAPH_COLUMN)))
            .from(r)
            .join(g).on(DSL.field(id("G", CLASSPATH_COLUMN)).eq(DSL.field(id("R", CLASSPATH_COLUMN))))
            .asTable("BY_GRAPH");
    }

    private static List<Divergence> compare(DSLContext dsl, String relation, List<String> columns,
                                            Mode mode, String where, List<Block> blocks) {
        // Whether the document's identity is a column of this relation at all. Every graphql_ and
        // graphitron_ relation carries one; nothing read from the classpath or the catalog does,
        // those corpora being the store's rather than any graph's. Asked of the catalog, because a
        // list kept here would be a second answer to a question the schema already settles.
        boolean partitioned = partitioned(dsl, relation);
        if (mode == Mode.EMPTY) {
            return emptyDivergences(dsl, relation, where, partitioned, blocks);
        }
        var graphs = new LinkedHashSet<String>();
        var expectedRows = new LinkedHashSet<List<String>>();
        for (Block block : blocks) {
            graphs.add(block.graph());
            for (List<String> row : block.rows()) {
                var keyed = new ArrayList<String>(row.size() + 1);
                if (partitioned) {
                    keyed.add(block.graph());
                }
                keyed.addAll(row);
                expectedRows.add(java.util.Collections.unmodifiableList(keyed));
            }
        }

        List<String> allColumns = new ArrayList<>();
        if (partitioned) {
            allColumns.add(GRAPH_COLUMN);
        }
        allColumns.addAll(columns);

        Table<Record> produced = produced(relation, where, partitioned ? graphs : Set.of());
        var instants = timestampColumns(dsl, relation);
        List<Field<String>> producedFields = allColumns.stream()
            .map(column -> instants.contains(column.toUpperCase(java.util.Locale.ROOT))
                ? epochSeconds(DSL.field(id("produced", column)))
                : text(dsl, relation, column))
            .toList();

        var divergences = new ArrayList<Divergence>();
        if (!expectedRows.isEmpty()) {
            Table<Record> expected = DSL.values(expectedRows.stream()
                    .map(row -> DSL.row(row.stream()
                        .map(cell -> DSL.val(cell, String.class))
                        .toArray(Field[]::new)))
                    .toArray(RowN[]::new))
                .as("EXPECTED", allColumns.stream().map(c -> c.toUpperCase(java.util.Locale.ROOT)).toArray(String[]::new));
            List<Field<String>> expectedFields = allColumns.stream()
                .map(column -> DSL.field(id("expected", column), String.class))
                .toList();

            if (mode == Mode.ABSENT) {
                dsl.select(expectedFields)
                    .from(expected)
                    .whereExists(dsl.selectOne().from(produced)
                        .where(match(producedFields, expectedFields)))
                    .fetch()
                    .forEach(row -> divergences.add(divergence(relation, row, Divergence.Side.PRESENT)));
                return divergences;
            }
            dsl.select(expectedFields)
                .from(expected)
                .whereNotExists(dsl.selectOne().from(produced).where(match(producedFields, expectedFields)))
                .fetch()
                .forEach(row -> divergences.add(divergence(relation, row, Divergence.Side.NOT_PRODUCED)));

            if (mode == Mode.EQUALS) {
                dsl.select(producedFields)
                    .from(produced)
                    .where(ofGraphs(partitioned, graphs))
                    .andNotExists(dsl.selectOne().from(expected)
                        .where(match(producedFields, expectedFields)))
                    .fetch()
                    .forEach(row ->
                        divergences.add(divergence(relation, row, Divergence.Side.NOT_DECLARED)));
            }
        } else if (mode == Mode.EQUALS) {
            dsl.select(producedFields)
                .from(produced)
                .where(ofGraphs(partitioned, graphs))
                .fetch()
                .forEach(row -> divergences.add(divergence(relation, row, Divergence.Side.NOT_DECLARED)));
        }
        return divergences;
    }

    /**
     * The rows of {@code block}'s relation that its declared rows matched, as the store holds them
     * and projected onto {@code keys}: a claim's grip on the store, which is what it pins. Only a
     * claim that rows are there grips any; an absence or an emptiness matches nothing by its own
     * statement. Within the block's graph, on the terms {@link #divergences} compares by.
     */
    public static java.util.Optional<Select<Record>> matched(DSLContext dsl, Block block, List<String> keys) {
        if (block.rows().isEmpty() || (block.mode() != Mode.EQUALS && block.mode() != Mode.CONTAINS)) {
            return java.util.Optional.empty();
        }
        var produced = produced(block.relation(), block.where(), Set.of(block.graph()));
        List<String> allColumns = new ArrayList<>();
        allColumns.add(GRAPH_COLUMN);
        allColumns.addAll(block.columns());
        var instants = timestampColumns(dsl, block.relation());
        List<Field<String>> producedFields = allColumns.stream()
            .map(column -> instants.contains(column.toUpperCase(java.util.Locale.ROOT))
                ? epochSeconds(DSL.field(id("produced", column)))
                : text(dsl, block.relation(), column))
            .toList();
        Table<Record> expected = DSL.values(block.rows().stream()
                .map(row -> {
                    var cells = new ArrayList<Field<String>>();
                    cells.add(DSL.val(block.graph(), String.class));
                    row.forEach(cell -> cells.add(DSL.val(cell, String.class)));
                    return DSL.row(cells.toArray(Field[]::new));
                })
                .toArray(RowN[]::new))
            .as("EXPECTED", allColumns.stream().map(c -> c.toUpperCase(java.util.Locale.ROOT)).toArray(String[]::new));
        List<Field<String>> expectedFields = allColumns.stream()
            .map(column -> DSL.field(id("expected", column), String.class))
            .toList();
        return java.util.Optional.of(DSL.selectDistinct(
                keys.stream().map(key -> DSL.field(id("produced", key))).toList())
            .from(produced)
            // The graph as stored, so the relation's key finds the block's rows; the match below
            // reads every column as text and narrows nothing by itself.
            .where(DSL.field(id("produced", GRAPH_COLUMN), String.class).eq(block.graph()))
            .andExists(DSL.selectOne().from(expected).where(match(producedFields, expectedFields))));
    }

    /**
     * The rows a relation holds where documents said it holds none, each reported as undeclared:
     * within those documents' graphs for a relation carrying one, and across the store for a relation
     * carrying none, as every other mode ranges.
     */
    private static List<Divergence> emptyDivergences(DSLContext dsl, String relation, String where,
                                                     boolean partitioned, List<Block> blocks) {
        var graphs = blocks.stream().map(Block::graph)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (!partitioned) {
            int rows = dsl.fetchCount(produced(relation, where));
            return rows == 0 ? List.of() : graphs.stream()
                .map(graph -> new Divergence(relation, graph, Divergence.Side.NOT_DECLARED,
                    List.of(rows + " rows in the store")))
                .toList();
        }
        var graph = DSL.field(id("produced", GRAPH_COLUMN), String.class);
        return dsl.select(graph, DSL.count().cast(String.class))
            .from(produced(relation, where))
            .where(graph.in(graphs))
            .groupBy(graph)
            .fetch()
            .map(row -> new Divergence(relation, row.value1(), Divergence.Side.NOT_DECLARED,
                List.of(row.value2() + " rows")));
    }

    /**
     * The relation a block compares against: the whole of it, or the rows its {@code where} keeps.
     * The predicate is SQL over the relation's own columns and is applied as written, inside a
     * derived table so its names resolve against the relation and never against the expected rows
     * the comparison correlates with.
     */
    private static Table<Record> produced(String relation, String where) {
        return produced(relation, where, Set.of());
    }

    /**
     * The rows of {@code relation} a claim ranges over: those its {@code where} keeps, within
     * {@code graphs} where it names any. The graphs are compared as stored, so the relation's
     * graph-led key finds the claim's rows; the match a caller applies reads every column as text
     * and narrows nothing by itself, so without them each expected row scanned every graph the
     * store holds.
     */
    private static Table<Record> produced(String relation, String where, Set<String> graphs) {
        boolean viaClasspath = throughClasspath(relation);
        if (where == null && graphs.isEmpty() && !viaClasspath) {
            return DSL.table(id(relation)).as("PRODUCED");
        }
        var condition = graphs.isEmpty() ? DSL.noCondition() : DSL.field(id(GRAPH_COLUMN), String.class).in(graphs);
        return DSL.select(DSL.asterisk()).from(viaClasspath ? withGraphs(relation) : DSL.table(id(relation)))
            .where(where == null ? condition : condition.and(DSL.condition(where)))
            .asTable("PRODUCED");
    }

    /**
     * The produced rows an expectation of equality ranges over: the documents' own graphs, or for a
     * relation carrying no graph the whole store, which is what every document stating one shares.
     */
    private static org.jooq.Condition ofGraphs(boolean partitioned, Set<String> graphs) {
        return partitioned
            ? DSL.field(id("produced", GRAPH_COLUMN), String.class).in(graphs)
            : DSL.noCondition();
    }

    /**
     * The relation's timestamp columns, upper-cased, asked of the catalog on {@link #partitioned}'s
     * terms. A document spells an instant as epoch seconds, the number a stepped document's name
     * carries and the instant its reading ran at, so a mark column reads as the step that wrote it.
     */
    private static Set<String> timestampColumns(DSLContext dsl, String relation) {
        return TIMESTAMP_COLUMNS.computeIfAbsent(relation.toUpperCase(Locale.ROOT), ignored ->
            Set.copyOf(dsl.select(DSL.field(id("COLUMN_NAME"), String.class))
                .from(DSL.table(id("INFORMATION_SCHEMA", "COLUMNS")))
                .where(DSL.field(id("TABLE_NAME"), String.class).equalIgnoreCase(relation))
                .and(DSL.field(id("DATA_TYPE"), String.class).eq("TIMESTAMP"))
                .fetch(DSL.field(id("COLUMN_NAME"), String.class))));
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Set<String>> BOOLEAN_COLUMNS =
        new java.util.concurrent.ConcurrentHashMap<>();

    /** A column's value as text; a boolean is an integer in SQLite, so it is spelled here. */
    private static Field<String> text(DSLContext dsl, String relation, String column) {
        var booleans = BOOLEAN_COLUMNS.computeIfAbsent(relation.toUpperCase(Locale.ROOT), ignored ->
            Set.copyOf(dsl.select(DSL.field(id("COLUMN_NAME"), String.class))
                .from(DSL.table(id("INFORMATION_SCHEMA", "COLUMNS")))
                .where(DSL.field(id("TABLE_NAME"), String.class).equalIgnoreCase(relation))
                .and(DSL.field(id("DATA_TYPE"), String.class).eq("BOOLEAN"))
                .fetch(DSL.field(id("COLUMN_NAME"), String.class))));
        var field = DSL.field(id("produced", column));
        return booleans.contains(column.toUpperCase(Locale.ROOT))
            ? DSL.field("case {0} when 1 then 'TRUE' when 0 then 'FALSE' end", String.class, field)
            : field.cast(String.class);
    }

    /** An instant as whole epoch seconds, its wall time read as UTC, which is how a step writes one. */
    private static Field<String> epochSeconds(Field<?> instant) {
        return DSL.field("cast(strftime('%s', {0}) as integer)", Long.class, instant)
            .cast(String.class);
    }

    /**
     * The row-equality predicate, column by column, on {@code IS NOT DISTINCT FROM} rather than
     * {@code =} so a NULL on both sides matches: an empty cell is how a document spells one.
     */
    private static Condition match(List<Field<String>> left, List<Field<String>> right) {
        Condition condition = DSL.noCondition();
        for (int i = 0; i < left.size(); i++) {
            condition = condition.and(left.get(i).isNotDistinctFrom(right.get(i)));
        }
        return condition;
    }

    private static Divergence divergence(String relation, Record row, Divergence.Side side) {
        var values = new ArrayList<String>(row.size());
        for (int i = 0; i < row.size(); i++) {
            values.add((String) row.get(i));
        }
        return new Divergence(relation, values.getFirst(), side,
            java.util.Collections.unmodifiableList(new ArrayList<>(values.subList(1, values.size()))));
    }

    /** Decodes one block's CSV into a header and its rows, every cell trimmed. */
    static Block decode(DSLContext dsl, String graph, String relation, String csv) {
        List<String> lines = csv.lines().filter(line -> !line.isBlank()).toList();
        List<String> columns = lines.isEmpty() ? List.of()
            : java.util.Arrays.stream(lines.getFirst().split(",", -1)).map(String::strip).toList();
        List<String> ragged = lines.stream().skip(1)
            .filter(line -> !line.contains("\"") && line.split(",", -1).length != columns.size())
            .toList();

        var rows = new ArrayList<List<String>>();
        if (ragged.isEmpty()) {
            for (Record record : dsl.fetchFromCSV(csv, true, ',')) {
                var row = new ArrayList<String>(columns.size());
                for (int i = 0; i < record.size(); i++) {
                    Object value = record.get(i);
                    String cell = value == null ? null : value.toString().strip();
                    row.add(cell == null || cell.isEmpty() ? null : cell);
                }
                rows.add(java.util.Collections.unmodifiableList(row));
            }
        }
        return new Block(graph, relation, columns, java.util.Collections.unmodifiableList(rows), ragged);
    }

    /** The text of a stored argument value, recovered from its printed form. */
    private static String text(String valueSdl) {
        var value = Parser.parseValue(valueSdl);
        if (!(value instanceof StringValue string)) {
            throw new AssertionError("@" + DIRECTIVE + " takes String arguments; the store holds "
                + valueSdl);
        }
        return string.getValue();
    }

    /**
     * The names a block gets wrong: its relation, or a header cell the relation does not have.
     * Resolution is against the store's own catalog, passed in as columns by relation, so a
     * misspelling fails loudly instead of comparing nothing.
     */
    public static List<String> unresolvedNames(Block block, Map<String, Set<String>> columnsByRelation) {
        var columns = columnsByRelation.get(block.relation().toLowerCase(java.util.Locale.ROOT));
        if (columns == null) {
            return List.of(block.graph() + ": no relation named '" + block.relation() + "'");
        }
        return block.columns().stream()
            .filter(column -> !columns.contains(column.toLowerCase(java.util.Locale.ROOT)))
            .map(column -> block.graph() + ": " + block.relation() + " has no column '" + column + "'")
            .toList();
    }

    /**
     * The ways a block is malformed: a repeated header cell, a spelled {@link #GRAPH_COLUMN}, a row
     * whose cell count disagrees with the header, or an empty block naming a relation whose comment
     * does not say what its silence means. That last one is the fact model's own rule that "not
     * reached" is not "resolves to nothing": a relation that does not own its silence cannot be
     * asserted empty, so the document says nothing instead.
     */
    public static List<String> defects(Block block, boolean relationOwnsItsSilence) {
        String where = block.graph() + " -> " + block.relation() + ": ";
        var defects = new ArrayList<String>();
        if (block.columns().size() != new LinkedHashSet<>(block.columns()).size()) {
            defects.add(where + "the header repeats a column: " + block.columns());
        }
        if (block.columns().stream().anyMatch(c -> c.equalsIgnoreCase(GRAPH_COLUMN))) {
            defects.add(where + "spells " + GRAPH_COLUMN + ", which is the document's own identity "
                + "and never a column of the block");
        }
        for (String line : block.raggedLines()) {
            defects.add(where + "this row does not have " + block.columns().size() + " cells: " + line);
        }
        if (block.rows().isEmpty() && block.raggedLines().isEmpty() && !relationOwnsItsSilence) {
            defects.add(where + "asserts the relation holds nothing, but the relation's own comment "
                + "does not say what its silence means, and 'not reached' is not 'resolves to nothing'");
        }
        return List.copyOf(defects);
    }

    /**
     * The declared values outside a column's closed set, where the store closes one. Only a base
     * table carries a {@code CHECK (x IN (...))}; a view column has none, and its vocabulary lives in
     * the reading side's decode, so a typo there surfaces as a row mismatch and the report's own
     * "no row in any document carries this value" line is what reads it back as a typo.
     */
    public static List<String> membershipViolations(Block block, Map<String, Set<String>> vocabularies) {
        var violations = new ArrayList<String>();
        for (int i = 0; i < block.columns().size(); i++) {
            var admitted = vocabularies.get(block.columns().get(i).toLowerCase(java.util.Locale.ROOT));
            if (admitted == null) {
                continue;
            }
            for (List<String> row : block.rows()) {
                String value = i < row.size() ? row.get(i) : null;
                if (value != null && !admitted.contains(value)) {
                    violations.add(block.graph() + " -> " + block.relation() + "."
                        + block.columns().get(i) + ": '" + value + "' is outside the column's CHECK "
                        + "vocabulary " + admitted);
                }
            }
        }
        return List.copyOf(violations);
    }

    /** The relations every block in {@code blocks} names, for the floors that resolve them. */
    public static Set<String> relations(List<Block> blocks) {
        return blocks.stream().map(Block::relation)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    /** Comment phrasings that say what a relation's silence means. */
    private static final java.util.List<String> SILENCE_IS_STATED =
        java.util.List.of("no row", "absent", "silence", "never a decline", "nothing");

    /** {@code CHECK (COL IN ('A', 'B'))}, the only closed-set shape the store spells in DDL. */
    public static final java.util.regex.Pattern CHECKED_MEMBERSHIP =
        java.util.regex.Pattern.compile("\"?(\\w+)\"?\\s+IN\\s*\\(([^)]*)\\)",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Whether a relation's own comment says what its silence means, which is what an empty
     * expectation block needs in order to assert anything.
     */
    public static boolean ownsItsSilence(String comment) {
        String text = comment == null ? "" : comment.toLowerCase(java.util.Locale.ROOT);
        return SILENCE_IS_STATED.stream().anyMatch(text::contains);
    }

    /**
     * Every problem capture recorded for {@code graph} when its document does not state
     * {@code graphql_schema_problem} in {@code blocks}, one line each. Capture never refuses a
     * schema: it records the refusal and keeps what it could read, so a document that redeclares a
     * prelude type loses the declaration, and everything written in it, to the older one without a
     * word, and a block asserting an absence then passes for the wrong reason. A document meaning to
     * state a problem states that relation, and its graph is the one place a problem is expected.
     */
    public static List<String> unstatedProblems(DSLContext dsl, String graph, List<Block> blocks) {
        var p = no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
        if (blocks.stream().anyMatch(block -> block.graph().equals(graph)
                && block.relation().equalsIgnoreCase(p.getName()))) {
            return List.of();
        }
        return dsl
            .select(p.GRAPH_NAME, p.STAGE, p.SOURCE_NAME, p.SOURCE_LINE, p.ERROR_CLASS, p.MESSAGE)
            .from(p)
            .where(p.GRAPH_NAME.eq(graph))
            .orderBy(p.STAGE, p.ORDINAL)
            .fetch(r -> r.value1() + " " + r.value2() + " "
                + (r.value3() == null ? ""
                    : java.nio.file.Path.of(r.value3()).getFileName() + ":" + r.value4() + " ")
                + r.value5() + ": " + r.value6().lines().findFirst().orElse(""));
    }
}
