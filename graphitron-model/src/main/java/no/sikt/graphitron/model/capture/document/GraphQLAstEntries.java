package no.sikt.graphitron.model.capture.document;

import graphql.language.Argument;
import graphql.language.ArrayValue;
import graphql.language.BooleanValue;
import graphql.language.DescribedNode;
import graphql.language.Description;
import graphql.language.Directive;
import no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax;
import graphql.language.DirectiveDefinition;
import graphql.language.DirectiveLocation;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValue;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.FloatValue;
import graphql.language.ImplementingTypeDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.InterfaceTypeDefinition;
import graphql.language.IntValue;
import graphql.language.ListType;
import graphql.language.NamedNode;
import graphql.language.Node;
import graphql.language.NonNullType;
import graphql.language.NullValue;
import graphql.language.ObjectTypeDefinition;
import graphql.language.ObjectValue;
import graphql.language.OperationTypeDefinition;
import graphql.language.SDLExtensionDefinition;
import graphql.language.ScalarTypeDefinition;
import graphql.language.SchemaDefinition;
import graphql.language.StringValue;
import graphql.language.Type;
import graphql.language.TypeDefinition;
import graphql.language.TypeName;
import graphql.language.UnionTypeDefinition;
import graphql.language.Value;
import graphql.language.VariableReference;
import graphql.schema.idl.ScalarInfo;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.sink.BindBatch;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Row;
import org.jooq.Rows;
import org.jooq.Select;
import org.jooq.SelectFieldOrAsterisk;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static graphql.language.AstPrinter.printAstCompact;
import no.sikt.graphitron.model.vocabulary.EntryKind;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TOUCHED_COORDINATE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_FIELD_ARGUMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_IMPLEMENTS_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_INPUT_FIELD_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_UNION_MEMBER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_VALUE_ENTRY;
import static org.jooq.impl.DSL.castNull;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.val;

/**
 * Writes the parsed documents of one reading into the store, as written. One relation per SDL node
 * kind and site, keyed by the position the node was written at, so two documents declaring one name
 * are two rows and this class has nothing to decide: no claim, no first-wins, no ordinal.
 *
 * <p>Eighteen relations and eighteen methods, each saying for itself where in the document its
 * nodes live, so a method is changed alone.
 *
 * <p>A node written inside another names its parent's position, and where that parent is one
 * relation the position is a key into it: both rows come out of one parse of one file and one
 * method writes both, so nothing a document can say breaks the reference. Two of the relations
 * have a parent that is a union and carry a position with no key. A directive applied to an input
 * value has one of three parents, and an argument of an application has one of five. The keys are
 * why the levels merge outermost first.
 *
 * <p>Nothing here resolves, counts or compares. What a written name refers to, which of two
 * declarations the corpus honours, and whether a collision is an error are queries over these rows.
 * The anchors are derived from them afterwards, which is why no row here points at one.
 *
 * <p>Staged, because a store is not always empty and a reading usually restates what it holds.
 * Every level's rows are staged, the supertype's stage derived from its subtypes', and the
 * positions of the documents this reading opened that the stage lacks are deleted, their
 * dependents by cascade; the stages are then merged outermost first, a row written only where it
 * is new or differs. A document read again unchanged writes nothing, and a removed node goes
 * without anything having to be found for it.
 */
public final class GraphQLAstEntries {

    private GraphQLAstEntries() {}

    /** The position every entry relation is keyed by, in the supertype's spelling of its columns. */
    private static final List<Field<?>> KEY = List.of(GRAPHQL_AST_ENTRY.GRAPH_NAME,
        GRAPHQL_AST_ENTRY.SOURCE_NAME, GRAPHQL_AST_ENTRY.SOURCE_LINE, GRAPHQL_AST_ENTRY.SOURCE_COLUMN);

    /**
     * The supertype's identity: the position and the kind written at it. A position that held another
     * kind in the last reading is deleted rather than updated, its subtype row being of the other kind
     * and taken by the cascade, and written again as what it is now.
     */
    private static final List<Field<?>> ENTRY_IDENTITY = List.of(GRAPHQL_AST_ENTRY.GRAPH_NAME,
        GRAPHQL_AST_ENTRY.SOURCE_NAME, GRAPHQL_AST_ENTRY.SOURCE_LINE, GRAPHQL_AST_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_ENTRY.ENTRY_KIND);

    private static final List<Field<?>> ENTRY_COLUMNS = List.of(GRAPHQL_AST_ENTRY.GRAPH_NAME,
        GRAPHQL_AST_ENTRY.SOURCE_NAME, GRAPHQL_AST_ENTRY.SOURCE_LINE, GRAPHQL_AST_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_ENTRY.SOURCE_REF, GRAPHQL_AST_ENTRY.ENTRY_KIND, GRAPHQL_AST_ENTRY.PARENT_LINE,
        GRAPHQL_AST_ENTRY.PARENT_COLUMN);

    /**
     * The round a supertype row is merged in, a column of its stage alone: a row's parent is always
     * of an earlier round, so merging a round at a time inserts no row before the one it names.
     * Declarations are round 0, what is written directly inside one 1, a field's argument 2, an
     * application 3, an applied argument 4, and a value 5 and on by how many values enclose it.
     */
    private static final Field<Integer> ROUND = field(name("ROUND"), Integer.class);

    /** How many values enclose a value, a column of the value stage alone, merged by as the rounds are. */
    private static final Field<Integer> VALUE_DEPTH = field(name("VALUE_DEPTH"), Integer.class);

    /**
     * One subtype level: its relation, the columns its stage holds in the order its rows are built,
     * and how many of them, from the front, are the relation's own; the rest are carried for the
     * supertype's stage, which is derived from these.
     */
    private record Level(Table<?> target, List<Field<?>> columns, int own) {

        List<Field<?>> merged() {
            return columns.subList(0, own);
        }
    }

    private static Level level(Table<?> target, Field<?>... columns) {
        return new Level(target, List.of(columns), columns.length);
    }

    private static final Level ELEMENT = level(GRAPHQL_AST_ELEMENT_ENTRY,
        GRAPHQL_AST_ELEMENT_ENTRY.GRAPH_NAME, GRAPHQL_AST_ELEMENT_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_ELEMENT_ENTRY.SOURCE_LINE, GRAPHQL_AST_ELEMENT_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_ELEMENT_ENTRY.COORDINATE, GRAPHQL_AST_ELEMENT_ENTRY.DECLARATION_KIND,
        GRAPHQL_AST_ELEMENT_ENTRY.DECLARATION_LINE, GRAPHQL_AST_ELEMENT_ENTRY.DECLARATION_COLUMN);

    /**
     * The applications, whose stage carries the kind and the parent besides the name: the five sites
     * differ only in what an application was written inside, which no column of this relation says.
     */
    private static final Level APPLICATION = new Level(GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY, List.of(
        GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY.GRAPH_NAME, GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY.SOURCE_LINE, GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY.NAME,
        GRAPHQL_AST_ENTRY.ENTRY_KIND, GRAPHQL_AST_ENTRY.PARENT_LINE, GRAPHQL_AST_ENTRY.PARENT_COLUMN), 5);

    private static final Level TYPE_DECLARATION = level(GRAPHQL_AST_TYPE_DECLARATION_ENTRY,
        GRAPHQL_AST_TYPE_DECLARATION_ENTRY.GRAPH_NAME, GRAPHQL_AST_TYPE_DECLARATION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_TYPE_DECLARATION_ENTRY.SOURCE_LINE, GRAPHQL_AST_TYPE_DECLARATION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_TYPE_DECLARATION_ENTRY.KIND, GRAPHQL_AST_TYPE_DECLARATION_ENTRY.IS_EXTENSION,
        GRAPHQL_AST_TYPE_DECLARATION_ENTRY.NAME, GRAPHQL_AST_TYPE_DECLARATION_ENTRY.DESCRIPTION);

    private static final Level DIRECTIVE_DEFINITION = level(GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY,
        GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.GRAPH_NAME, GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.SOURCE_LINE, GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.NAME, GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.REPEATABLE,
        GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY.DESCRIPTION);

    private static final Level SCHEMA_DEFINITION = level(GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY,
        GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.GRAPH_NAME, GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.SOURCE_LINE, GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.IS_EXTENSION, GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY.DESCRIPTION);

    private static final Level FIELD_DEFINITION = level(GRAPHQL_AST_FIELD_DEFINITION_ENTRY,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.GRAPH_NAME, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.SOURCE_LINE, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.PARENT_LINE, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.TYPE_NAME, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.NAME,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.TYPE_SDL, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.NAMED_TYPE,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.NON_NULL, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.ITEM_NON_NULL,
        GRAPHQL_AST_FIELD_DEFINITION_ENTRY.LIST_DEPTH, GRAPHQL_AST_FIELD_DEFINITION_ENTRY.DESCRIPTION);

    private static final Level ENUM_VALUE_DEFINITION = level(GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY,
        GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.GRAPH_NAME, GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.SOURCE_LINE, GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.PARENT_LINE, GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.TYPE_NAME, GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.NAME,
        GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY.DESCRIPTION);

    private static final Level IMPLEMENTS = level(GRAPHQL_AST_IMPLEMENTS_ENTRY,
        GRAPHQL_AST_IMPLEMENTS_ENTRY.GRAPH_NAME, GRAPHQL_AST_IMPLEMENTS_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_IMPLEMENTS_ENTRY.SOURCE_LINE, GRAPHQL_AST_IMPLEMENTS_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_IMPLEMENTS_ENTRY.PARENT_LINE, GRAPHQL_AST_IMPLEMENTS_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_IMPLEMENTS_ENTRY.TYPE_NAME, GRAPHQL_AST_IMPLEMENTS_ENTRY.INTERFACE_NAME);

    private static final Level UNION_MEMBER = level(GRAPHQL_AST_UNION_MEMBER_ENTRY,
        GRAPHQL_AST_UNION_MEMBER_ENTRY.GRAPH_NAME, GRAPHQL_AST_UNION_MEMBER_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_UNION_MEMBER_ENTRY.SOURCE_LINE, GRAPHQL_AST_UNION_MEMBER_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_UNION_MEMBER_ENTRY.PARENT_LINE, GRAPHQL_AST_UNION_MEMBER_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_UNION_MEMBER_ENTRY.TYPE_NAME, GRAPHQL_AST_UNION_MEMBER_ENTRY.MEMBER_NAME);

    private static final Level DIRECTIVE_LOCATION = level(GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY,
        GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.GRAPH_NAME, GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.SOURCE_LINE, GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.PARENT_LINE, GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY.LOCATION);

    private static final Level OPERATION_TYPE_DEFINITION = level(GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.GRAPH_NAME,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.SOURCE_LINE,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.PARENT_LINE,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.OPERATION, GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY.TYPE_NAME);

    private static final Level FIELD_ARGUMENT = level(GRAPHQL_AST_FIELD_ARGUMENT_ENTRY,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.GRAPH_NAME, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.SOURCE_LINE, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.PARENT_LINE, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.TYPE_NAME, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.FIELD_NAME,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.NAME, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.TYPE_SDL,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.NAMED_TYPE, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.NON_NULL,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.ITEM_NON_NULL, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.LIST_DEPTH,
        GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.DEFAULT_VALUE_SDL, GRAPHQL_AST_FIELD_ARGUMENT_ENTRY.DESCRIPTION);

    private static final Level INPUT_FIELD = level(GRAPHQL_AST_INPUT_FIELD_ENTRY,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.GRAPH_NAME, GRAPHQL_AST_INPUT_FIELD_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.SOURCE_LINE, GRAPHQL_AST_INPUT_FIELD_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.PARENT_LINE, GRAPHQL_AST_INPUT_FIELD_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.TYPE_NAME, GRAPHQL_AST_INPUT_FIELD_ENTRY.NAME,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.TYPE_SDL, GRAPHQL_AST_INPUT_FIELD_ENTRY.NAMED_TYPE,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.NON_NULL, GRAPHQL_AST_INPUT_FIELD_ENTRY.ITEM_NON_NULL,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.LIST_DEPTH, GRAPHQL_AST_INPUT_FIELD_ENTRY.DEFAULT_VALUE_SDL,
        GRAPHQL_AST_INPUT_FIELD_ENTRY.DESCRIPTION);

    private static final Level DIRECTIVE_ARGUMENT = level(GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.GRAPH_NAME, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.SOURCE_LINE, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.PARENT_LINE, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.NAME, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.TYPE_SDL,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.NAMED_TYPE, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.NON_NULL,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.ITEM_NON_NULL, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.LIST_DEPTH,
        GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.DEFAULT_VALUE_SDL, GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY.DESCRIPTION);

    private static final Level APPLIED_ARGUMENT = level(GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY,
        GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.GRAPH_NAME, GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.SOURCE_LINE, GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.PARENT_LINE, GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.NAME, GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY.VALUE_SDL);

    /** The values, whose stage carries each one's depth, by which a value key into its own relation merges. */
    private static final Level VALUE = new Level(GRAPHQL_AST_VALUE_ENTRY, List.of(
        GRAPHQL_AST_VALUE_ENTRY.GRAPH_NAME, GRAPHQL_AST_VALUE_ENTRY.SOURCE_NAME,
        GRAPHQL_AST_VALUE_ENTRY.SOURCE_LINE, GRAPHQL_AST_VALUE_ENTRY.SOURCE_COLUMN,
        GRAPHQL_AST_VALUE_ENTRY.HOLDER_LINE, GRAPHQL_AST_VALUE_ENTRY.HOLDER_COLUMN,
        GRAPHQL_AST_VALUE_ENTRY.PARENT_LINE, GRAPHQL_AST_VALUE_ENTRY.PARENT_COLUMN,
        GRAPHQL_AST_VALUE_ENTRY.POSITION, GRAPHQL_AST_VALUE_ENTRY.OBJECT_FIELD_NAME,
        GRAPHQL_AST_VALUE_ENTRY.KIND, GRAPHQL_AST_VALUE_ENTRY.WRITTEN_TEXT, VALUE_DEPTH), 12);

    /**
     * The subtype levels in the order they merge, each after every level its keys name: the element
     * and application supertypes, the declarations, what is written directly inside one, a field's
     * arguments, the applied arguments, and the values.
     */
    private static final List<Level> LEVELS = List.of(ELEMENT, APPLICATION, TYPE_DECLARATION,
        DIRECTIVE_DEFINITION, SCHEMA_DEFINITION, FIELD_DEFINITION, ENUM_VALUE_DEFINITION, IMPLEMENTS,
        UNION_MEMBER, DIRECTIVE_LOCATION, OPERATION_TYPE_DEFINITION, INPUT_FIELD, DIRECTIVE_ARGUMENT,
        FIELD_ARGUMENT, APPLIED_ARGUMENT, VALUE);

    /** One reading's rows, by level, gathered across its documents before any is staged. */
    private static final class Transcript {
        private final Map<Level, List<Row>> rows = new LinkedHashMap<>();

        void add(Level level, List<? extends Row> written) {
            rows.computeIfAbsent(level, l -> new ArrayList<>()).addAll(written);
        }

        List<Row> of(Level level) {
            return rows.getOrDefault(level, List.of());
        }
    }

    /**
     * Makes {@code source}'s rows under {@code graph} be exactly what {@code document} wrote: the
     * one-document case of {@link #write(DSLContext, String, Map, LocalDateTime)}.
     */
    public static void write(DSLContext dsl, String graph, String source,
                             TypeDefinitionRegistry document, LocalDateTime readAt) {
        write(dsl, graph, Map.of(source, document), readAt);
    }

    /**
     * Makes each source's rows under {@code graph} be exactly what its document wrote, and leaves
     * every other source's rows alone.
     *
     * <p>The files are the map's keys rather than read off the nodes: a document whose every
     * declaration was deleted still has rows to delete and no nodes left to say which file it was.
     *
     * <p>Every coordinate the files named before the write and after it is left in
     * {@code graphql_ast_touched_coordinate}, under {@code readAt}: before, because the write deletes
     * what a file no longer names, and after, for what it names now. That is the scope the anchors
     * re-derive.
     */
    public static void write(DSLContext dsl, String graph, Map<String, TypeDefinitionRegistry> documents,
                             LocalDateTime readAt) {
        if (documents.isEmpty()) {
            return;
        }
        var sources = documents.keySet();
        touch(dsl, graph, sources, readAt);
        var rows = new Transcript();
        documents.values().forEach(document -> transcribe(rows, graph, document));
        for (Level level : LEVELS) {
            RuleText.fill(dsl, level.target(), KEY, level.columns(), List.of());
            BindBatch.execute(dsl, rows.of(level), markers ->
                dsl.insertInto(RuleText.staged(level.target())).columns(level.columns()).values(markers));
        }
        RuleText.fill(dsl, GRAPHQL_AST_ENTRY, KEY,
            Stream.concat(ENTRY_COLUMNS.stream(), Stream.of(ROUND)).toList(), entries());
        // The supertype alone: every subtype row is a position a supertype row names, of the kind it
        // names, and its keys cascade, so the positions deleted here take everything written at or
        // under them, and a subtype row the stage lacks is one whose position goes too.
        var e = GRAPHQL_AST_ENTRY;
        RuleText.prune(dsl, e, ENTRY_IDENTITY, e.GRAPH_NAME.eq(graph).and(e.SOURCE_NAME.in(sources)));
        mergeByRound(dsl, e, ENTRY_IDENTITY, ENTRY_COLUMNS, graph, ROUND);
        for (Level level : LEVELS) {
            if (level == VALUE) {
                mergeByRound(dsl, level.target(), KEY, level.merged(), graph, VALUE_DEPTH);
            } else {
                RuleText.merge(dsl, level.target(), KEY, KEY, level.merged(), graph);
            }
        }
        touch(dsl, graph, sources, readAt);
    }

    /** Merges {@code target}'s stage a {@code round} at a time, from 0 to the stage's highest. */
    private static void mergeByRound(DSLContext dsl, Table<?> target, List<Field<?>> identity,
                                     List<Field<?>> columns, String graph, Field<Integer> round) {
        Integer last = dsl.select(max(round)).from(RuleText.staged(target)).fetchOne(0, Integer.class);
        for (int at = 0; last != null && at <= last; at++) {
            RuleText.merge(dsl, target, KEY, identity, columns, graph, round, at);
        }
    }

    /**
     * The supertype's rows, derived from the staged subtypes: each level's positions under its kind,
     * the parent a level's rows name, and the round it merges in. An application's kind and parent
     * are its stage's own, five sites sharing the level; a value's parent is the value enclosing it,
     * or the node holding the expression at its root.
     */
    private static Select<org.jooq.Record> entries() {
        var arms = new ArrayList<Select<org.jooq.Record>>();
        arms.add(arm(TYPE_DECLARATION, EntryKind.TYPE_DECLARATION, null, null, inline(0)));
        arms.add(arm(DIRECTIVE_DEFINITION, EntryKind.DIRECTIVE_DEFINITION, null, null, inline(0)));
        arms.add(arm(SCHEMA_DEFINITION, EntryKind.SCHEMA_DEFINITION, null, null, inline(0)));
        for (var nested : List.of(Map.entry(FIELD_DEFINITION, EntryKind.FIELD_DEFINITION),
                Map.entry(ENUM_VALUE_DEFINITION, EntryKind.ENUM_VALUE_DEFINITION),
                Map.entry(IMPLEMENTS, EntryKind.IMPLEMENTS), Map.entry(UNION_MEMBER, EntryKind.UNION_MEMBER),
                Map.entry(DIRECTIVE_LOCATION, EntryKind.DIRECTIVE_LOCATION),
                Map.entry(OPERATION_TYPE_DEFINITION, EntryKind.OPERATION_TYPE_DEFINITION),
                Map.entry(INPUT_FIELD, EntryKind.INPUT_FIELD),
                Map.entry(DIRECTIVE_ARGUMENT, EntryKind.DIRECTIVE_ARGUMENT))) {
            arms.add(arm(nested.getKey(), nested.getValue(), staged(GRAPHQL_AST_ENTRY.PARENT_LINE),
                staged(GRAPHQL_AST_ENTRY.PARENT_COLUMN), inline(1)));
        }
        arms.add(arm(FIELD_ARGUMENT, EntryKind.FIELD_ARGUMENT, staged(GRAPHQL_AST_ENTRY.PARENT_LINE),
            staged(GRAPHQL_AST_ENTRY.PARENT_COLUMN), inline(2)));
        arms.add(arm(APPLICATION, null, staged(GRAPHQL_AST_ENTRY.PARENT_LINE),
            staged(GRAPHQL_AST_ENTRY.PARENT_COLUMN), inline(3)));
        arms.add(arm(APPLIED_ARGUMENT, EntryKind.APPLIED_ARGUMENT, staged(GRAPHQL_AST_ENTRY.PARENT_LINE),
            staged(GRAPHQL_AST_ENTRY.PARENT_COLUMN), inline(4)));
        var v = GRAPHQL_AST_VALUE_ENTRY;
        arms.add(arm(VALUE, EntryKind.VALUE, coalesce(staged(v.PARENT_LINE), staged(v.HOLDER_LINE)),
            coalesce(staged(v.PARENT_COLUMN), staged(v.HOLDER_COLUMN)), inline(5).plus(staged(VALUE_DEPTH))));
        Select<org.jooq.Record> union = arms.getFirst();
        for (var arm : arms.subList(1, arms.size())) {
            union = union.unionAll(arm);
        }
        return union;
    }

    /**
     * One level's supertype rows: its positions, the file again as the registry reference, its
     * kind, or the stage's own where {@code kind} is null, its parent, null at a root, and its round.
     */
    private static Select<org.jooq.Record> arm(Level level, EntryKind kind, Field<Integer> parentLine,
                                 Field<Integer> parentColumn, Field<Integer> round) {
        var e = GRAPHQL_AST_ENTRY;
        List<SelectFieldOrAsterisk> fields = List.of(staged(e.GRAPH_NAME), staged(e.SOURCE_NAME),
            staged(e.SOURCE_LINE), staged(e.SOURCE_COLUMN), staged(e.SOURCE_NAME),
            kind == null ? staged(e.ENTRY_KIND) : inline(kind.name()),
            parentLine == null ? castNull(Integer.class) : parentLine,
            parentColumn == null ? castNull(Integer.class) : parentColumn, round);
        return org.jooq.impl.DSL.select(fields).from(RuleText.staged(level.target()).as("s"));
    }

    /** {@code column} of a stage table read under the alias {@code s}. */
    private static <T> Field<T> staged(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }

    /** Every level's rows of one document, outermost first. */
    private static void transcribe(Transcript rows, String graph, TypeDefinitionRegistry document) {
        typeDeclarations(rows, graph, document);
        directiveDefinitions(rows, graph, document);
        schemaDefinitions(rows, graph, document);
        fieldDefinitions(rows, graph, document);
        enumValueDefinitions(rows, graph, document);
        implementsClauses(rows, graph, document);
        unionMembers(rows, graph, document);
        directiveLocations(rows, graph, document);
        operationTypeDefinitions(rows, graph, document);
        fieldArguments(rows, graph, document);
        inputFields(rows, graph, document);
        directiveArguments(rows, graph, document);
        applications(rows, graph, EntryKind.TYPE_DIRECTIVE, directivesOnTypes(document));
        applications(rows, graph, EntryKind.FIELD_DIRECTIVE, directivesOnFields(document));
        // All three input-value sites under one entry kind: the parent is a union whichever way this
        // is cut.
        applications(rows, graph, EntryKind.INPUT_VALUE_DIRECTIVE, directivesOnInputValues(document));
        applications(rows, graph, EntryKind.ENUM_VALUE_DIRECTIVE, directivesOnEnumValues(document));
        applications(rows, graph, EntryKind.SCHEMA_DIRECTIVE, directivesOnSchemas(document));
        appliedArguments(rows, graph, document);
        values(rows, graph, document);
    }

    /** Marks every coordinate {@code source} names now as touched by this reading. */
    static void touch(DSLContext dsl, String graph, String source, LocalDateTime readAt) {
        touch(dsl, graph, List.of(source), readAt);
    }

    private static void touch(DSLContext dsl, String graph, Collection<String> sources, LocalDateTime readAt) {
        var e = GRAPHQL_AST_ELEMENT_ENTRY;
        var t = GRAPHQL_AST_TOUCHED_COORDINATE;
        dsl.insertInto(t, t.GRAPH_NAME, t.COORDINATE, t.TOUCHED_AT)
            .select(org.jooq.impl.DSL.selectDistinct(e.GRAPH_NAME, e.COORDINATE, val(readAt, t.TOUCHED_AT))
                .from(e)
                .where(e.GRAPH_NAME.eq(graph))
                .and(e.SOURCE_NAME.in(sources)))
            .onConflictDoNothing()
            .execute();
    }

    /**
     * The element row for each node one arm writes: the coordinate that declaration names, in the
     * specification's grammar, and the declaration it was written inside.
     *
     * <p>The spelling is the caller's, because it is the one thing the five kinds do not share: a
     * named type is its own name, a field and an enum value and an input field are the parent's
     * name and a dot, and an argument goes one deeper. Everything around it is shared, which is why
     * this takes the coordinate already spelled rather than a rule for spelling it. The declaration
     * is the caller's for the same reason: a declaration is its own, a member is its parent's, and a
     * field argument is its field's parent's, which the caller already holds.
     *
     * <p>Not an anchor, whatever the position grain is classified as. The anchors are what
     * {@link GraphQLAstCapture#anchor} writes, resolving what several documents said into one
     * answer; a row here is one document saying it wrote something at a position.
     */
    private static void element(Transcript out, String graph, List<? extends Written> nodes,
                                Function<Written, String> coordinate,
                                Function<Written, Node<?>> declaration) {
        var e = GRAPHQL_AST_ELEMENT_ENTRY;
        out.add(ELEMENT, nodes.stream().collect(Rows.toRowList(
            nested -> val(graph, e.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> val(coordinate.apply(nested), e.COORDINATE),
            nested -> val(declarationKind(declaration.apply(nested)), e.DECLARATION_KIND),
            nested -> sourceLine(declaration.apply(nested)),
            nested -> sourceColumn(declaration.apply(nested)))));
    }

    /**
     * The application row for each directive one site writes: the name it applies, and, for the
     * supertype's stage, the site's kind and the node it was written on.
     *
     * <p>No spelling rule to pass in, unlike the element row beside it: every site writes the name
     * the same way, which is exactly why the five have a supertype to write into at all.
     */
    private static void applications(Transcript out, String graph, EntryKind kind, List<Nested<Directive>> nodes) {
        var a = GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
        out.add(APPLICATION, nodes.stream().collect(Rows.toRowList(
            nested -> val(graph, a.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> val(nested.node().getName(), a.NAME),
            nested -> val(kind, GRAPHQL_AST_ENTRY.ENTRY_KIND),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()))));
    }

    /** A root: written inside nothing, so the supertype's parent columns are null together. */
    private static Written root(Node<?> node) {
        return new Nested<>(null, node);
    }

    private static void typeDeclarations(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, declarations(document).map(GraphQLAstEntries::root).toList(),
            nested -> ((TypeDefinition<?>) nested.node()).getName(), Written::node);
        var t = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        out.add(TYPE_DECLARATION, declarations(document).collect(Rows.toRowList(
            node -> val(graph, t.GRAPH_NAME),
            node -> sourceName(node),
            node -> sourceLine(node),
            node -> sourceColumn(node),
            node -> val(kind(node), t.KIND),
            node -> val(node instanceof SDLExtensionDefinition, t.IS_EXTENSION),
            node -> val(node.getName(), t.NAME),
            node -> val(text(node), t.DESCRIPTION))));
    }

    private static void directiveDefinitions(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, directives(document).map(GraphQLAstEntries::root).toList(),
            nested -> "@" + ((DirectiveDefinition) nested.node()).getName(), Written::node);
        var t = GRAPHQL_AST_DIRECTIVE_DEFINITION_ENTRY;
        out.add(DIRECTIVE_DEFINITION, directives(document).collect(Rows.toRowList(
            node -> val(graph, t.GRAPH_NAME),
            node -> sourceName(node),
            node -> sourceLine(node),
            node -> sourceColumn(node),
            node -> val(node.getName(), t.NAME),
            node -> val(node.isRepeatable(), t.REPEATABLE),
            node -> val(text(node), t.DESCRIPTION))));
    }

    private static void schemaDefinitions(Transcript out, String graph, TypeDefinitionRegistry document) {
        // The schema block declares a coordinate like every other site, and the coordinate is a
        // constant because a schema block has no name to compose one from. A dollar sign is
        // illegal in a GraphQL name, so this can never be a type an author wrote.
        element(out, graph, schemas(document).map(GraphQLAstEntries::root).toList(),
            nested -> SchemaCoordinateSyntax.ofSchema(), Written::node);
        var t = GRAPHQL_AST_SCHEMA_DEFINITION_ENTRY;
        out.add(SCHEMA_DEFINITION, schemas(document).collect(Rows.toRowList(
            node -> val(graph, t.GRAPH_NAME),
            node -> sourceName(node),
            node -> sourceLine(node),
            node -> sourceColumn(node),
            node -> val(node instanceof SDLExtensionDefinition, t.IS_EXTENSION),
            node -> val(text(node), t.DESCRIPTION))));
    }

    private static void fieldDefinitions(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, fields(document),
            nested -> nameOf(nested.parent()) + "." + ((FieldDefinition) nested.node()).getName(),
            Written::parent);
        var t = GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
        out.add(FIELD_DEFINITION, fields(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nameOf(nested.parent()), t.TYPE_NAME),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(printAstCompact(nested.node().getType()), t.TYPE_SDL),
            nested -> val(namedType(nested.node().getType()), t.NAMED_TYPE),
            nested -> val(nonNull(nested.node().getType()), t.NON_NULL),
            nested -> val(itemNonNull(nested.node().getType()), t.ITEM_NON_NULL),
            nested -> val(listDepth(nested.node().getType()), t.LIST_DEPTH),
            nested -> val(text(nested.node()), t.DESCRIPTION))));
    }

    private static void fieldArguments(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, argumentsOfFields(document),
            nested -> ((NestedArgument) nested).typeName() + "."
                + ((FieldDefinition) nested.parent()).getName() + "("
                + ((NestedArgument) nested).node().getName() + ":)",
            nested -> ((NestedArgument) nested).declaration());
        var t = GRAPHQL_AST_FIELD_ARGUMENT_ENTRY;
        out.add(FIELD_ARGUMENT, argumentsOfFields(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nested.typeName(), t.TYPE_NAME),
            nested -> val(nameOf(nested.parent()), t.FIELD_NAME),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(printAstCompact(nested.node().getType()), t.TYPE_SDL),
            nested -> val(namedType(nested.node().getType()), t.NAMED_TYPE),
            nested -> val(nonNull(nested.node().getType()), t.NON_NULL),
            nested -> val(itemNonNull(nested.node().getType()), t.ITEM_NON_NULL),
            nested -> val(listDepth(nested.node().getType()), t.LIST_DEPTH),
            nested -> val(writtenSdl(nested.node().getDefaultValue()), t.DEFAULT_VALUE_SDL),
            nested -> val(text(nested.node()), t.DESCRIPTION))));
    }

    private static void inputFields(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, fieldsOfInputObjects(document),
            nested -> nameOf(nested.parent()) + "." + ((InputValueDefinition) nested.node()).getName(),
            Written::parent);
        var t = GRAPHQL_AST_INPUT_FIELD_ENTRY;
        out.add(INPUT_FIELD, fieldsOfInputObjects(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nameOf(nested.parent()), t.TYPE_NAME),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(printAstCompact(nested.node().getType()), t.TYPE_SDL),
            nested -> val(namedType(nested.node().getType()), t.NAMED_TYPE),
            nested -> val(nonNull(nested.node().getType()), t.NON_NULL),
            nested -> val(itemNonNull(nested.node().getType()), t.ITEM_NON_NULL),
            nested -> val(listDepth(nested.node().getType()), t.LIST_DEPTH),
            nested -> val(writtenSdl(nested.node().getDefaultValue()), t.DEFAULT_VALUE_SDL),
            nested -> val(text(nested.node()), t.DESCRIPTION))));
    }

    /** What a directive definition declares, where appliedArguments below is what an application passes. */
    private static void directiveArguments(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, argumentsOfDirectiveDefinitions(document),
            nested -> "@" + nameOf(nested.parent()) + "("
                + ((InputValueDefinition) nested.node()).getName() + ":)",
            Written::parent);
        var t = GRAPHQL_AST_DIRECTIVE_ARGUMENT_ENTRY;
        out.add(DIRECTIVE_ARGUMENT, argumentsOfDirectiveDefinitions(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(printAstCompact(nested.node().getType()), t.TYPE_SDL),
            nested -> val(namedType(nested.node().getType()), t.NAMED_TYPE),
            nested -> val(nonNull(nested.node().getType()), t.NON_NULL),
            nested -> val(itemNonNull(nested.node().getType()), t.ITEM_NON_NULL),
            nested -> val(listDepth(nested.node().getType()), t.LIST_DEPTH),
            nested -> val(writtenSdl(nested.node().getDefaultValue()), t.DEFAULT_VALUE_SDL),
            nested -> val(text(nested.node()), t.DESCRIPTION))));
    }

    private static void enumValueDefinitions(Transcript out, String graph, TypeDefinitionRegistry document) {
        element(out, graph, enumValues(document),
            nested -> nameOf(nested.parent()) + "." + ((EnumValueDefinition) nested.node()).getName(),
            Written::parent);
        var t = GRAPHQL_AST_ENUM_VALUE_DEFINITION_ENTRY;
        out.add(ENUM_VALUE_DEFINITION, enumValues(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nameOf(nested.parent()), t.TYPE_NAME),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(text(nested.node()), t.DESCRIPTION))));
    }

    private static void implementsClauses(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_IMPLEMENTS_ENTRY;
        out.add(IMPLEMENTS, implementedInterfaces(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nameOf(nested.parent()), t.TYPE_NAME),
            nested -> val(nested.node().getName(), t.INTERFACE_NAME))));
    }

    private static void unionMembers(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_UNION_MEMBER_ENTRY;
        out.add(UNION_MEMBER, members(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nameOf(nested.parent()), t.TYPE_NAME),
            nested -> val(nested.node().getName(), t.MEMBER_NAME))));
    }

    private static void directiveLocations(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_DIRECTIVE_LOCATION_ENTRY;
        out.add(DIRECTIVE_LOCATION, locations(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nested.node().getName(), t.LOCATION))));
    }

    private static void operationTypeDefinitions(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_OPERATION_TYPE_DEFINITION_ENTRY;
        out.add(OPERATION_TYPE_DEFINITION, operations(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nested.node().getName(), t.OPERATION),
            nested -> val(nested.node().getTypeName().getName(), t.TYPE_NAME))));
    }

    private static void appliedArguments(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY;
        out.add(APPLIED_ARGUMENT, applicationArguments(document).stream().collect(Rows.toRowList(
            nested -> val(graph, t.GRAPH_NAME),
            nested -> sourceName(nested.node()),
            nested -> sourceLine(nested.node()),
            nested -> sourceColumn(nested.node()),
            nested -> parentLine(nested.parent()),
            nested -> parentColumn(nested.parent()),
            nested -> val(nested.node().getName(), t.NAME),
            nested -> val(printAstCompact(nested.node().getValue()), t.VALUE_SDL))));
    }

    /**
     * Every value node the document wrote, one row each, whichever slot the expression was written
     * at.
     *
     * <p>One relation and one writer for four holders, where the directive sites get one relation
     * each. The difference is what a key can defend: a directive's parent is one kind of node and so
     * one relation, while a value's holder is an applied argument or one of three declarations
     * carrying a default, and no key names four tables. The row says which position holds it and
     * stops there, the way {@code graphql_ast_applied_argument_entry} already does for its own
     * parent.
     *
     * <p>Each row carries its depth into the stage, the parent reference being a key into this same
     * relation: the stage merges a depth at a time, so no value is written before the one enclosing
     * it.
     */
    private static void values(Transcript out, String graph, TypeDefinitionRegistry document) {
        var t = GRAPHQL_AST_VALUE_ENTRY;
        out.add(VALUE, writtenValues(document).stream().collect(Rows.toRowList(
            written -> val(graph, t.GRAPH_NAME),
            written -> sourceName(written.node()),
            written -> sourceLine(written.node()),
            written -> sourceColumn(written.node()),
            written -> parentLine(written.holder()),
            written -> parentColumn(written.holder()),
            written -> val(enclosingLine(written.parent()), t.PARENT_LINE),
            written -> val(enclosingColumn(written.parent()), t.PARENT_COLUMN),
            written -> val(written.position(), t.POSITION),
            written -> val(written.objectFieldName(), t.OBJECT_FIELD_NAME),
            written -> val(valueKind(written.node()), t.KIND),
            written -> val(valueText(written.node()), t.WRITTEN_TEXT),
            written -> val(written.depth(), VALUE_DEPTH))));
    }

    // ------------------------------------------------- where in a document each kind of node lives

    /** One accessor's extensions, whose map holds them per name and several per name. */
    private static <N> List<N> flat(Map<String, List<N>> byName) {
        return byName.values().stream().flatMap(List::stream).toList();
    }

    /** Every named type declaration the document wrote, base and extension alike. */
    private static Stream<TypeDefinition<?>> declarations(TypeDefinitionRegistry document) {
        List<TypeDefinition<?>> nodes = new ArrayList<>();
        objectsAndInterfaces(document).forEach(nodes::add);
        unions(document).forEach(nodes::add);
        enums(document).forEach(nodes::add);
        inputObjects(document).forEach(nodes::add);
        scalars(document).forEach(nodes::add);
        return nodes.stream();
    }

    /**
     * The two kinds that carry fields and an implements clause, their extensions among them, an
     * extension node class being a subclass of the base's.
     */
    private static Stream<ImplementingTypeDefinition<?>> objectsAndInterfaces(TypeDefinitionRegistry document) {
        List<ImplementingTypeDefinition<?>> nodes = new ArrayList<>();
        nodes.addAll(document.getTypes(ObjectTypeDefinition.class));
        nodes.addAll(document.getTypes(InterfaceTypeDefinition.class));
        nodes.addAll(flat(document.objectTypeExtensions()));
        nodes.addAll(flat(document.interfaceTypeExtensions()));
        return nodes.stream();
    }

    private static Stream<UnionTypeDefinition> unions(TypeDefinitionRegistry document) {
        List<UnionTypeDefinition> nodes = new ArrayList<>(document.getTypes(UnionTypeDefinition.class));
        nodes.addAll(flat(document.unionTypeExtensions()));
        return nodes.stream();
    }

    private static Stream<EnumTypeDefinition> enums(TypeDefinitionRegistry document) {
        List<EnumTypeDefinition> nodes = new ArrayList<>(document.getTypes(EnumTypeDefinition.class));
        nodes.addAll(flat(document.enumTypeExtensions()));
        return nodes.stream();
    }

    private static Stream<InputObjectTypeDefinition> inputObjects(TypeDefinitionRegistry document) {
        List<InputObjectTypeDefinition> nodes =
            new ArrayList<>(document.getTypes(InputObjectTypeDefinition.class));
        nodes.addAll(flat(document.inputObjectTypeExtensions()));
        return nodes.stream();
    }

    /**
     * The scalars the document declared.
     *
     * <p>{@code scalars()} is the only accessor in this file that hands back a node no document
     * wrote. It prepends the engine's own definitions of the five specification scalars to what the
     * document declared, and the declared ones live in a map graphql-java keeps to itself, so there
     * is no accessor that answers this question alone. The engine's nodes are removed here by
     * identity, being the engine's own instances: an author's {@code scalar String} replaces the
     * engine's under the same name and is kept, as is the specification document's.
     *
     * <p>Measured rather than assumed. Across a corpus and the bundled vocabulary, every other
     * declaration accessor and every value node reachable from one came back positioned; these five
     * are the whole of what the engine contributes.
     */
    private static Stream<ScalarTypeDefinition> scalars(TypeDefinitionRegistry document) {
        List<ScalarTypeDefinition> nodes = document.scalars().values().stream()
            .filter(scalar ->
                ScalarInfo.GRAPHQL_SPECIFICATION_SCALARS_DEFINITIONS.get(scalar.getName()) != scalar)
            .collect(Collectors.toCollection(ArrayList::new));
        nodes.addAll(flat(document.scalarTypeExtensions()));
        return nodes.stream();
    }

    private static Stream<DirectiveDefinition> directives(TypeDefinitionRegistry document) {
        return document.getDirectiveDefinitions().values().stream();
    }

    private static Stream<SchemaDefinition> schemas(TypeDefinitionRegistry document) {
        List<SchemaDefinition> nodes = new ArrayList<>();
        document.schemaDefinition().ifPresent(nodes::add);
        nodes.addAll(document.getSchemaExtensionDefinitions());
        return nodes.stream();
    }

    /**
     * A written node and what it was written inside, which is the whole of what a supertype row
     * holds. The two records below carry more than that and differ in what they carry; this is the
     * part they share, and naming it is what lets one writer serve every arm.
     */
    interface Written {
        Node<?> parent();

        Node<?> node();
    }


    // ------------------------------------------------------- a node and the node it was written in

    /**
     * A node and the node it was written inside, which is what a row with a parent needs and what
     * the gatherers below hand back. Parent is graphql-java's own word for it and the columns are
     * named for it too. The three top-level kinds have no parent and stream the node alone.
     *
     * <p>Visible to the package because {@link GraphitronTypeEntries} decodes the same walk this one
     * transcribes, and two walks over one document would be two answers to which nodes it holds.
     */
    record Nested<N extends Node<?>>(Node<?> parent, N node) implements Written {}

    /**
     * One value node and where it was written: the node holding the whole expression, the value
     * enclosing this one where there is one, and the index and field name it sits at inside that.
     * The three positional fields are null together at the root of an expression, which sits inside
     * no value. The depth is how many values enclose this one, held only so the insert can go a
     * level at a time and never written down.
     */
    private record WrittenValue(Node<?> holder, Node<?> parent, Integer position,
                                String objectFieldName, int depth, Value<?> node) {}

    private static <N extends Node<?>> void nest(List<Nested<N>> into, Node<?> parent, List<N> nodes) {
        nodes.forEach(node -> into.add(new Nested<>(parent, node)));
    }

    private static List<Nested<FieldDefinition>> fields(TypeDefinitionRegistry document) {
        List<Nested<FieldDefinition>> nested = new ArrayList<>();
        objectsAndInterfaces(document).forEach(parent -> nest(nested, parent, parent.getFieldDefinitions()));
        return nested;
    }

    /**
     * An argument, the field it was written inside, and the declaration that field was written
     * inside.
     *
     * <p>The one three-level shape in the family, and the coordinate is why: a field argument is
     * spelled from both ancestors, and its declaration is the grandparent. The other four element
     * kinds need one ancestor and travel as an ordinary {@link Nested}.
     */
    private record NestedArgument(Node<?> parent, InputValueDefinition node, Node<?> declaration)
        implements Written {

        String typeName() {
            return nameOf(declaration);
        }
    }

    /** The three parents an input value may have, which are the same node kind to the parser. */
    private static List<NestedArgument> argumentsOfFields(TypeDefinitionRegistry document) {
        List<NestedArgument> nested = new ArrayList<>();
        for (Nested<FieldDefinition> field : fields(document)) {
            field.node().getInputValueDefinitions()
                .forEach(argument -> nested.add(new NestedArgument(field.node(), argument, field.parent())));
        }
        return nested;
    }

    private static List<Nested<InputValueDefinition>> fieldsOfInputObjects(TypeDefinitionRegistry document) {
        List<Nested<InputValueDefinition>> nested = new ArrayList<>();
        inputObjects(document).forEach(parent -> nest(nested, parent, parent.getInputValueDefinitions()));
        return nested;
    }

    private static List<Nested<InputValueDefinition>> argumentsOfDirectiveDefinitions(TypeDefinitionRegistry document) {
        List<Nested<InputValueDefinition>> nested = new ArrayList<>();
        directives(document).forEach(parent -> nest(nested, parent, parent.getInputValueDefinitions()));
        return nested;
    }

    /**
     * The three sites' input values as one list, for the one reader that takes an input value
     * whatever encloses it.
     */
    private static List<Nested<InputValueDefinition>> inputValues(TypeDefinitionRegistry document) {
        List<Nested<InputValueDefinition>> nested = new ArrayList<>();
        argumentsOfFields(document)
            .forEach(argument -> nested.add(new Nested<>(argument.parent(), argument.node())));
        nested.addAll(fieldsOfInputObjects(document));
        nested.addAll(argumentsOfDirectiveDefinitions(document));
        return nested;
    }

    private static List<Nested<EnumValueDefinition>> enumValues(TypeDefinitionRegistry document) {
        List<Nested<EnumValueDefinition>> nested = new ArrayList<>();
        enums(document).forEach(parent -> nest(nested, parent, parent.getEnumValueDefinitions()));
        return nested;
    }

    private static List<Nested<TypeName>> implementedInterfaces(TypeDefinitionRegistry document) {
        List<Nested<TypeName>> nested = new ArrayList<>();
        objectsAndInterfaces(document).forEach(parent -> nest(nested, parent, typeNames(parent.getImplements())));
        return nested;
    }

    private static List<Nested<TypeName>> members(TypeDefinitionRegistry document) {
        List<Nested<TypeName>> nested = new ArrayList<>();
        unions(document).forEach(parent -> nest(nested, parent, typeNames(parent.getMemberTypes())));
        return nested;
    }

    private static List<Nested<DirectiveLocation>> locations(TypeDefinitionRegistry document) {
        List<Nested<DirectiveLocation>> nested = new ArrayList<>();
        directives(document).forEach(parent -> nest(nested, parent, parent.getDirectiveLocations()));
        return nested;
    }

    private static List<Nested<OperationTypeDefinition>> operations(TypeDefinitionRegistry document) {
        List<Nested<OperationTypeDefinition>> nested = new ArrayList<>();
        schemas(document).forEach(parent -> nest(nested, parent, parent.getOperationTypeDefinitions()));
        return nested;
    }

    /**
     * An application and the SDL directive location of the node it was written on, spelled as a
     * directive definition spells it.
     *
     * <p>The location is stated where the walk stands rather than recovered from the application
     * afterwards, which is the difference between naming a fact and reconstructing one. The
     * input-value site is why it has to be: {@link #inputValues} knows which of three enclosures
     * each value came from while it is collecting and then concatenates the distinction away, and
     * two of those enclosures are {@code ARGUMENT_DEFINITION} while the third is
     * {@code INPUT_FIELD_DEFINITION}. After the flattening no reader can tell them apart, and the
     * vocabulary does: {@code @orderBy} is declared on the first and {@code @asFacet} on the
     * second.
     *
     * @param application the application and the node it was written on
     * @param location    that node's SDL directive location
     */
    record Located(Nested<Directive> application, String location) {}

    private static void locate(List<Located> into, Node<?> node, List<Directive> applications,
                               String location) {
        applications.forEach(application ->
            into.add(new Located(new Nested<>(node, application), location)));
    }

    /**
     * Every type-site application with the location its declaration offers. The six kinds are every
     * kind {@link #declarations} yields, so a declaration reaching the fallback is one this walk
     * does not collect, and an unnamed location declines to judge rather than refusing.
     */
    static List<Located> locatedOnTypes(TypeDefinitionRegistry document) {
        List<Located> located = new ArrayList<>();
        declarations(document).forEach(parent ->
            locate(located, parent, parent.getDirectives(), switch (parent) {
                case ObjectTypeDefinition ignored -> "OBJECT";
                case InterfaceTypeDefinition ignored -> "INTERFACE";
                case UnionTypeDefinition ignored -> "UNION";
                case EnumTypeDefinition ignored -> "ENUM";
                case ScalarTypeDefinition ignored -> "SCALAR";
                case InputObjectTypeDefinition ignored -> "INPUT_OBJECT";
                default -> null;
            }));
        return located;
    }

    /** Every field-site application; one enclosure, so one location. */
    static List<Located> locatedOnFields(TypeDefinitionRegistry document) {
        List<Located> located = new ArrayList<>();
        fields(document).forEach(field ->
            locate(located, field.node(), field.node().getDirectives(), "FIELD_DEFINITION"));
        return located;
    }

    /**
     * Every input-value-site application with the location of the enclosure it was written in,
     * in the order {@link #inputValues} yields them. A field's argument and a directive
     * definition's argument are both {@code ARGUMENT_DEFINITION}; an input object's field is not.
     */
    static List<Located> locatedOnInputValues(TypeDefinitionRegistry document) {
        List<Located> located = new ArrayList<>();
        argumentsOfFields(document).forEach(argument ->
            locate(located, argument.node(), argument.node().getDirectives(), "ARGUMENT_DEFINITION"));
        fieldsOfInputObjects(document).forEach(value ->
            locate(located, value.node(), value.node().getDirectives(), "INPUT_FIELD_DEFINITION"));
        argumentsOfDirectiveDefinitions(document).forEach(value ->
            locate(located, value.node(), value.node().getDirectives(), "ARGUMENT_DEFINITION"));
        return located;
    }

    /** Every enum-value-site application; one enclosure, so one location. */
    static List<Located> locatedOnEnumValues(TypeDefinitionRegistry document) {
        List<Located> located = new ArrayList<>();
        enumValues(document).forEach(value ->
            locate(located, value.node(), value.node().getDirectives(), "ENUM_VALUE"));
        return located;
    }

    /** Every schema-site application; one enclosure, so one location. */
    static List<Located> locatedOnSchemas(TypeDefinitionRegistry document) {
        List<Located> located = new ArrayList<>();
        schemas(document).forEach(parent ->
            locate(located, parent, parent.getDirectives(), "SCHEMA"));
        return located;
    }

    static List<Nested<Directive>> directivesOnTypes(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        declarations(document).forEach(parent -> nest(nested, parent, parent.getDirectives()));
        return nested;
    }

    static List<Nested<Directive>> directivesOnFields(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        fields(document).forEach(field -> nest(nested, field.node(), field.node().getDirectives()));
        return nested;
    }

    static List<Nested<Directive>> directivesOnInputValues(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        inputValues(document).forEach(value -> nest(nested, value.node(), value.node().getDirectives()));
        return nested;
    }

    static List<Nested<Directive>> directivesOnEnumValues(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        enumValues(document).forEach(value -> nest(nested, value.node(), value.node().getDirectives()));
        return nested;
    }

    static List<Nested<Directive>> directivesOnSchemas(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        schemas(document).forEach(parent -> nest(nested, parent, parent.getDirectives()));
        return nested;
    }

    /**
     * Every application, whichever site it sits at, for the one reader that takes them all: an
     * argument's parent is a directive and nothing narrower.
     */
    private static List<Nested<Directive>> applications(TypeDefinitionRegistry document) {
        List<Nested<Directive>> nested = new ArrayList<>();
        nested.addAll(directivesOnTypes(document));
        nested.addAll(directivesOnFields(document));
        nested.addAll(directivesOnInputValues(document));
        nested.addAll(directivesOnEnumValues(document));
        nested.addAll(directivesOnSchemas(document));
        return nested;
    }

    private static List<Nested<Argument>> applicationArguments(TypeDefinitionRegistry document) {
        List<Nested<Argument>> nested = new ArrayList<>();
        applications(document).forEach(application ->
            nest(nested, application.node(), application.node().getArguments()));
        return nested;
    }

    /**
     * Every value node in the document, flattened, each carrying where it sits.
     *
     * <p>Four slots can hold one: an argument of a directive application holds the value passed to
     * it, and an argument, an input field and a directive definition's argument each hold a default.
     * All four are the same fact, that a slot was written with a literal, so all four are walked
     * into one list here rather than by four callers into four relations.
     */
    private static List<WrittenValue> writtenValues(TypeDefinitionRegistry document) {
        List<WrittenValue> flat = new ArrayList<>();
        applicationArguments(document).forEach(argument ->
            walk(flat, argument.node(), null, null, null, 0, argument.node().getValue()));
        inputValues(document).forEach(slot ->
            walk(flat, slot.node(), null, null, null, 0, slot.node().getDefaultValue()));
        return flat;
    }

    /**
     * Adds this value and everything written inside it, depth first, each row carrying how many
     * values enclose it so the caller can insert a level at a time.
     *
     * <p>Every value reached here was written. A value hangs off a declaration, the declarations
     * this file collects are the ones a document wrote, and the five the engine contributes are
     * scalars, which carry no arguments and no defaults and so reach no value at all. The guard
     * that used to stop the walk at an unwritten node never stopped it.
     *
     * <p>An object's field gets no row of its own. A field is a name and a value; the value is the
     * row and the name is a column on it, which is one node fewer for a reader to walk through and
     * loses nothing but the position of the name itself.
     */
    private static void walk(List<WrittenValue> flat, Node<?> holder, Node<?> parent,
                             Integer position, String objectFieldName, int depth, Value<?> node) {
        if (node == null) {
            return;
        }
        flat.add(new WrittenValue(holder, parent, position, objectFieldName, depth, node));
        switch (node) {
            case ArrayValue list -> {
                var items = list.getValues();
                for (int index = 0; index < items.size(); index++) {
                    walk(flat, holder, node, index, null, depth + 1, items.get(index));
                }
            }
            case ObjectValue object -> {
                var fields = object.getObjectFields();
                for (int index = 0; index < fields.size(); index++) {
                    var field = fields.get(index);
                    walk(flat, holder, node, index, field.getName(), depth + 1, field.getValue());
                }
            }
            default -> {
                // A leaf, which is every kind but the two that contain values.
            }
        }
    }

    /**
     * The bare type names in a grammar position that allows no wrapper: an implements clause and a
     * union's members. The accessors hand these back as the raw supertype, so the narrowing happens
     * here, and a node that is somehow not a name is left out rather than refused, this being a
     * gatherer.
     */
    @SuppressWarnings("rawtypes")
    private static List<TypeName> typeNames(List<Type> types) {
        return types.stream()
            .filter(TypeName.class::isInstance)
            .map(TypeName.class::cast)
            .toList();
    }

    // ------------------------------------------------------------------------ reading a node's parts

    /**
     * The position columns, bound to the Java type each holds rather than to any one relation's
     * column. Visible to the package for the reason {@link Nested} is: {@link GraphitronTypeEntries}
     * keys its rows at the position of a node this class also writes, and two readings of one
     * node's location are two chances to disagree about it.
     */
    static Field<String> sourceName(Node<?> node) {
        return val(node.getSourceLocation().getSourceName(), String.class);
    }

    static Field<Integer> sourceLine(Node<?> node) {
        return val(node.getSourceLocation().getLine(), Integer.class);
    }

    static Field<Integer> sourceColumn(Node<?> node) {
        return val(node.getSourceLocation().getColumn(), Integer.class);
    }

    /**
     * The file again, in the nullable twin carrying the registry reference. Always set at write time;
     * the null arrives later, when a removal withdraws the registry's vouch.
     */
    private static Field<String> sourceRef(Node<?> node) {
        return val(node.getSourceLocation().getSourceName(), String.class);
    }

    /** Where the node this one was written inside was written. */
    private static Field<Integer> parentLine(Node<?> parent) {
        return val(parent.getSourceLocation().getLine(), Integer.class);
    }

    private static Field<Integer> parentColumn(Node<?> parent) {
        return val(parent.getSourceLocation().getColumn(), Integer.class);
    }

    /**
     * Where the value this one was written inside was written, or null at the root of an expression.
     * Separate from {@link #parentLine} because that one's argument is always there and this one's
     * absence is the fact that the row is a root.
     */
    private static Integer enclosingLine(Node<?> parent) {
        return parent == null ? null : parent.getSourceLocation().getLine();
    }

    private static Integer enclosingColumn(Node<?> parent) {
        return parent == null ? null : parent.getSourceLocation().getColumn();
    }

    /**
     * A value exactly as written, or null where none was written.
     *
     * <p>Not {@code printAstCompact} directly: it renders a missing node as the empty string, and
     * the column this feeds says NULL where none was. An empty default and an absent one are
     * different things to say about a declaration, and only one of them an author can write.
     */
    private static String writtenSdl(Value<?> value) {
        return value == null ? null : printAstCompact(value);
    }

    /**
     * Which of the three declarations a node is, read off the node class the parser produced, an
     * extension's class being a subclass of its base's.
     */
    private static String declarationKind(Node<?> node) {
        return switch (node) {
            case TypeDefinition<?> type -> "TYPE_DECLARATION";
            case SchemaDefinition schema -> "SCHEMA_DEFINITION";
            case DirectiveDefinition directive -> "DIRECTIVE_DEFINITION";
            default -> throw new IllegalStateException("not a declaration: " + node.getClass());
        };
    }

    /**
     * A node's own name, held on the children whose coordinate is spelled from it. The position
     * beside it is still the key; this is the spelling, not a second one. For the parents that
     * have a name, Every parent a coordinate is spelled from
     * is a declaration or a field definition, both of which graphql-java hands back as a
     * {@link NamedNode}; anything else would be a parent no coordinate names.
     */
    private static String nameOf(Node<?> node) {
        return node instanceof NamedNode<?> named ? named.getName() : null;
    }

    /**
     * Which of the nine value forms this is, read off the node class the parser produced. Eight are
     * named and the ninth, a variable reference, is what is left: the parser makes no other kind of
     * value, and naming it as the default is the same reading the declaration kinds take below.
     */
    private static String valueKind(Value<?> node) {
        return switch (node) {
            case StringValue ignored -> "STRING";
            case IntValue ignored -> "INT";
            case FloatValue ignored -> "FLOAT";
            case BooleanValue ignored -> "BOOLEAN";
            case NullValue ignored -> "NULL";
            case EnumValue ignored -> "ENUM";
            case ArrayValue ignored -> "LIST";
            case ObjectValue ignored -> "OBJECT";
            default -> "VARIABLE";
        };
    }

    /**
     * A leaf's text as the author wrote it. A string loses its quotes, which are grammar rather than
     * value; nothing else is interpreted, so an int stays its digits and a float stays its own
     * spelling. A list, an object and the null literal have no text of their own and give null,
     * which is what the column's check requires of exactly those three.
     */
    private static String valueText(Value<?> node) {
        return switch (node) {
            case StringValue string -> string.getValue();
            case IntValue integer -> integer.getValue().toString();
            case FloatValue number -> number.getValue().toString();
            case BooleanValue bool -> String.valueOf(bool.isValue());
            case EnumValue name -> name.getName();
            case VariableReference variable -> variable.getName();
            default -> null;
        };
    }

    /** Which of the six declaration forms this is, read off the node class the parser produced. */
    private static String kind(TypeDefinition<?> node) {
        return switch (node) {
            case ObjectTypeDefinition ignored -> "OBJECT";
            case InterfaceTypeDefinition ignored -> "INTERFACE";
            case UnionTypeDefinition ignored -> "UNION";
            case EnumTypeDefinition ignored -> "ENUM";
            case InputObjectTypeDefinition ignored -> "INPUT_OBJECT";
            default -> "SCALAR";
        };
    }

    private static String text(Node<?> node) {
        Description description = node instanceof DescribedNode<?> described
            ? described.getDescription() : null;
        return description == null ? null : description.getContent();
    }

    /**
     * The type name at the bottom of a written type expression, the wrappers stripped. Reading the
     * node down its own spine, which is what makes the four columns beside {@code type_sdl} a
     * transcription and not a resolution: nothing outside this expression is consulted.
     */
    private static String namedType(Type<?> type) {
        return switch (type) {
            case NonNullType wrapper -> namedType(wrapper.getType());
            case ListType wrapper -> namedType(wrapper.getType());
            case TypeName named -> named.getName();
            default -> null;
        };
    }

    private static boolean nonNull(Type<?> type) {
        return type instanceof NonNullType;
    }

    private static Boolean itemNonNull(Type<?> type) {
        return unwrapped(type) instanceof ListType list ? list.getType() instanceof NonNullType : null;
    }

    /**
     * How many list wrappers the expression has, which is what tells {@code [Film]} from
     * {@code [[Film]]}; {@code is_list} is generated from it. The two above cannot: they read one
     * level, so they describe the outer list and are silent about the inner one. Without this a
     * reader wanting the difference has to parse {@code type_sdl}, in SQL.
     */
    private static int listDepth(Type<?> type) {
        return unwrapped(type) instanceof ListType list ? 1 + listDepth(list.getType()) : 0;
    }

    /** The expression with its outermost non-null removed, which is where a list shows itself. */
    private static Type<?> unwrapped(Type<?> type) {
        return type instanceof NonNullType wrapper ? wrapper.getType() : type;
    }
}
