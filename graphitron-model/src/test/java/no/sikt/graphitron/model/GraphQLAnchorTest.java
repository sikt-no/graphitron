package no.sikt.graphitron.model;

import graphql.language.Directive;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.InterfaceTypeDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.language.TypeDefinition;
import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAstEntries;
import no.sikt.graphitron.model.catalog.SchemaCoordinateSyntax;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.AgreementCorpus;
import no.sikt.graphitron.model.test.CapturedStore;
import org.assertj.core.api.ListAssert;
import org.assertj.core.groups.Tuple;
import org.jooq.DSLContext;
import org.jooq.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_LOCATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_IMPLEMENTS_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_POLY_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHQL_UNION_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_DECLARATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION_ARG;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ENUM_VALUE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_ELEMENT;
import static no.sikt.graphitron.model.test.SeededStore.seedGraph;
import static no.sikt.graphitron.model.test.SeededStore.seedSource;
import static no.sikt.graphitron.model.test.SeededStore.withSeededStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The anchor derivation, on what the entries of a corpus add up to.
 *
 * <p>Reads whole documents rather than planting entry rows: the coordinates are generated columns
 * on the entry relations, so a planted row would be asserting the fixture's arithmetic rather than
 * the schema's.
 */
class GraphQLAnchorTest {

    /**
     * The case's own graph, named for its method, so a store several cases capture into holds each
     * case's rows apart; every read below filters to it.
     */
    private final String graph;

    GraphQLAnchorTest(TestInfo info) {
        graph = "anchors." + info.getTestMethod().orElseThrow().getName();
    }

    @Test
    @DisplayName("every coordinate the corpus declares gets a row, and the kind is the arm it came from")
    void everyCoordinate(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                type Film {
                  title: String
                  rated(prefix: String): String
                }
                input FilmFilter {
                  title: String
                }
                enum Rating {
                  G
                  PG
                }
                """);
            read(dsl, LocalDateTime.now(), file);

            declared(dsl)
                .contains(
                    tuple("Film", "NAMED_TYPE"),
                    tuple("FilmFilter", "NAMED_TYPE"),
                    tuple("Rating", "NAMED_TYPE"),
                    tuple("Film.title", "FIELD"),
                    tuple("Film.rated", "FIELD"),
                    tuple("Film.rated(prefix:)", "FIELD_ARGUMENT"),
                    tuple("FilmFilter.title", "INPUT_FIELD"),
                    tuple("Rating.G", "ENUM_VALUE"),
                    tuple("Rating.PG", "ENUM_VALUE"));
        });
    }

    /**
     * An application at each of the five coordinates that carry one, and none for the sixth site
     * the grammar allows: a directive on a directive definition's own argument, which is not a
     * schema element and so has no coordinate to hang off.
     */
    @Test
    @DisplayName("an application lands at the coordinate it was written on, at each of the five sites")
    void applicationsLandAtTheirCoordinate(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                directive @mark(note: String) repeatable on OBJECT | FIELD_DEFINITION
                  | ARGUMENT_DEFINITION | INPUT_FIELD_DEFINITION | ENUM_VALUE | SCHEMA
                type Film @mark(note: "t") {
                  title(prefix: String @mark(note: "a")): String @mark(note: "f")
                }
                input FilmFilter { title: String @mark(note: "i") }
                enum Rating { G @mark(note: "e") }
                schema @mark(note: "s") { query: Film }
                """);
            read(dsl, LocalDateTime.now(), file);

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE,
                        GRAPHQL_DIRECTIVE_APPLICATION.DIRECTIVE_NAME,
                        GRAPHQL_DIRECTIVE_APPLICATION.ORDINAL)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME.eq(graph)).fetch())
                .as("every site in one relation, told apart by the coordinate rather than by "
                    + "which relation holds the row, and the schema block among them")
                .extracting(r -> r.value1(), r -> r.value2(), r -> r.value3())
                .containsExactlyInAnyOrder(
                    // graphitron's own directive schema is read with every corpus, and the
                    // @deprecated on this argument is the sixth site: a formal argument of a
                    // directive definition, which the specification spells and which reached no
                    // relation while the applications were kept one per site.
                    tuple("@asConnection(connectionName:)", "deprecated", 0),
                    // the refused method: of a sort field, an input field of a directive's own
                    // input type, deprecated so a schema writing it reaches its refusal.
                    tuple("FieldSort.method", "deprecated", 0),
                    // and the @oneOf on its TypeCondition input, a type-level application like
                    // any the author writes.
                    tuple("TypeCondition", "oneOf", 0),
                    tuple("Film", "mark", 0),
                    tuple("Film.title", "mark", 0),
                    tuple("FilmFilter.title", "mark", 0),
                    tuple("Film.title(prefix:)", "mark", 0),
                    tuple("Rating.G", "mark", 0),
                    tuple("$schema", "mark", 0));

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE,
                        GRAPHQL_DIRECTIVE_APPLICATION_ARG.VALUE_SDL)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION_ARG)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME.eq(graph),
                        GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_NAME.eq("mark")).fetch())
                .as("each application's argument lands beside it, keyed by the ordinal the "
                    + "application took rather than by one counted again")
                .extracting(r -> r.value1(), r -> r.value2())
                .containsExactlyInAnyOrder(
                    tuple("Film", "\"t\""),
                    tuple("Film.title", "\"f\""),
                    tuple("FilmFilter.title", "\"i\""),
                    tuple("Film.title(prefix:)", "\"a\""),
                    tuple("Rating.G", "\"e\""),
                    tuple("$schema", "\"s\""));

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION_ARG.DIRECTIVE_ARGUMENT_NAME)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION_ARG)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME.eq(graph),
                        GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE
                        .eq("@asConnection(connectionName:)"))
                    .fetch(0, String.class))
                .as("and the sixth site carries its argument like the rest; the value is a long "
                    + "deprecation reason this case has no business restating")
                .containsExactly("reason");
        });
    }

    /**
     * The same, over a corpus rather than one file, and counted against graphql-java's own reading
     * of it: per coordinate and directive, as many rows as the registry holds applications. A
     * repeated directive is several rows at one coordinate, so the count rather than the set is
     * what the comparison has to be.
     */
    @Test
    @DisplayName("per-coordinate applied-directive counts match the SDL")
    void appliedDirectiveCountsMatchTheSdl(@TempDir Path directory) {
        try (var store = CapturedStore.of(directory, graph, AgreementCorpus.SDL)) {
            var captured = new LinkedHashMap<String, Integer>();
            store.dsl()
                .select(GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE,
                    GRAPHQL_DIRECTIVE_APPLICATION.DIRECTIVE_NAME)
                .from(GRAPHQL_DIRECTIVE_APPLICATION)
                .where(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME.eq(graph))
                .fetch()
                .forEach(row -> captured.merge(
                    String.join("|", row.value1(), row.value2()), 1, Integer::sum));
            assertThat(captured).as("the fixture applies foreign directives, so this pins something")
                .isNotEmpty();
            assertThat(captured).containsExactlyInAnyOrderEntriesOf(sdlApplicationCounts(store));
        }
    }

    /** Every directive application the registry holds, keyed as the relation keys them. */
    private static Map<String, Integer> sdlApplicationCounts(CapturedStore store) {
        var counts = new LinkedHashMap<String, Integer>();
        var registry = store.registry();

        registry.schemaDefinition().ifPresent(schema ->
            count(counts, schema.getDirectives(), SchemaCoordinateSyntax.ofSchema()));
        registry.getSchemaExtensionDefinitions().forEach(extension ->
            count(counts, extension.getDirectives(), SchemaCoordinateSyntax.ofSchema()));

        // A formal argument of a directive definition is a coordinate too, and an application on
        // one is a row like any other.
        registry.getDirectiveDefinitions().values().forEach(definition ->
            definition.getInputValueDefinitions().forEach(argument ->
                count(counts, argument.getDirectives(), SchemaCoordinateSyntax
                    .ofDirectiveArgument(definition.getName(), argument.getName()))));

        // graphql-java declares types() over the raw TypeDefinition; widen once here rather than
        // naming the raw type at every use site.
        var definitions = new ArrayList<TypeDefinition<?>>();
        registry.types().values().forEach(definitions::add);
        definitions.addAll(registry.scalars().values());
        registry.objectTypeExtensions().values().forEach(definitions::addAll);
        registry.interfaceTypeExtensions().values().forEach(definitions::addAll);
        registry.unionTypeExtensions().values().forEach(definitions::addAll);
        registry.enumTypeExtensions().values().forEach(definitions::addAll);
        registry.inputObjectTypeExtensions().values().forEach(definitions::addAll);
        registry.scalarTypeExtensions().values().forEach(definitions::addAll);

        for (TypeDefinition<?> definition : definitions) {
            String type = definition.getName();
            count(counts, definition.getDirectives(), SchemaCoordinateSyntax.ofType(type));
            switch (definition) {
                case ObjectTypeDefinition object -> countFields(counts, type, object.getFieldDefinitions());
                case InterfaceTypeDefinition iface -> countFields(counts, type, iface.getFieldDefinitions());
                case InputObjectTypeDefinition input -> input.getInputValueDefinitions().forEach(field ->
                    count(counts, field.getDirectives(),
                        SchemaCoordinateSyntax.ofField(type, field.getName())));
                case EnumTypeDefinition enumType -> {
                    for (EnumValueDefinition value : enumType.getEnumValueDefinitions()) {
                        count(counts, value.getDirectives(),
                            SchemaCoordinateSyntax.ofEnumValue(type, value.getName()));
                    }
                }
                default -> { /* unions and scalars carry no member-level applications */ }
            }
        }
        return counts;
    }

    private static void countFields(Map<String, Integer> counts, String type, List<FieldDefinition> fields) {
        for (FieldDefinition field : fields) {
            count(counts, field.getDirectives(),
                SchemaCoordinateSyntax.ofField(type, field.getName()));
            for (InputValueDefinition argument : field.getInputValueDefinitions()) {
                count(counts, argument.getDirectives(),
                    SchemaCoordinateSyntax.ofArgument(type, field.getName(), argument.getName()));
            }
        }
    }

    private static void count(Map<String, Integer> counts, List<Directive> directives,
                              String coordinate) {
        for (Directive directive : directives) {
            counts.merge(String.join("|", coordinate, directive.getName()), 1, Integer::sum);
        }
    }

    /**
     * A directive replaced by another at the same at sign. Until the sweep runs, the displaced
     * application is still a row at that position, so an argument derivation that matched on
     * position alone would hand it a fresh stamp and leave it outliving its own directive.
     */
    @Test
    @DisplayName("an application displaced in place takes its arguments with it")
    void aDisplacedApplicationTakesItsArgumentsWithIt(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                directive @mark(note: String) on OBJECT
                directive @other(note: String) on OBJECT
                type Film @mark(note: "first") { title: String }
                """);
            read(dsl, LocalDateTime.now(), file);
            assertThat(dsl.fetchCount(GRAPHQL_DIRECTIVE_APPLICATION_ARG,
                    GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME.eq(graph),
                    GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE.eq("Film")))
                .as("written").isEqualTo(1);

            write(directory, "schema.graphqls", """
                directive @mark(note: String) on OBJECT
                directive @other(note: String) on OBJECT
                type Film @other(note: "second") { title: String }
                """);
            read(dsl, LocalDateTime.now(), file);

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION.DIRECTIVE_NAME)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME.eq(graph),
                        GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE.eq("Film"))
                    .fetch(0, String.class))
                .as("one application at that position, the one the author now writes")
                .containsExactly("other");
            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION_ARG.VALUE_SDL)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION_ARG)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION_ARG.GRAPH_NAME.eq(graph),
                        GRAPHQL_DIRECTIVE_APPLICATION_ARG.COORDINATE.eq("Film"))
                    .fetch(0, String.class))
                .as("and one argument, belonging to it")
                .containsExactly("\"second\"");
        });
    }

    /**
     * A repeatable directive twice at one coordinate, and the numbering is the corpus's order
     * rather than either file's: the extension is read second whatever order the files arrive in,
     * so its application is the later repeat.
     */
    @Test
    @DisplayName("repeats number from zero in merge order, across a base and its extension")
    void repeatsNumberInMergeOrder(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var base = write(directory, "base.graphqls", """
                directive @mark(note: String) repeatable on OBJECT
                type Film @mark(note: "first") { title: String }
                """);
            var extension = write(directory, "extension.graphqls",
                "extend type Film @mark(note: \"second\")");
            read(dsl, LocalDateTime.now(), base, extension);

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_APPLICATION.ORDINAL,
                        GRAPHQL_DIRECTIVE_APPLICATION.SOURCE_NAME)
                    .from(GRAPHQL_DIRECTIVE_APPLICATION)
                    .where(GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME.eq(graph),
                        GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE.eq("Film"))
                    .orderBy(GRAPHQL_DIRECTIVE_APPLICATION.ORDINAL).fetch())
                .as("zero on the base declaration, one on the extension")
                .extracting(r -> r.value1(), r -> r.value2().endsWith("extension.graphqls"))
                .containsExactly(tuple(0, false), tuple(1, true));
        });
    }

    @Test
    @DisplayName("two documents declaring one type are two entries and one element")
    void oneElementPerCoordinate(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var first = write(directory, "first.graphqls", "type Film { title: String }");
            var second = write(directory, "second.graphqls", "type Film { rated: String }");
            read(dsl, LocalDateTime.now(), first, second);

            assertThat(coordinates(dsl)).filteredOn("Film"::equals).hasSize(1);
            declared(dsl).contains(tuple("Film.title", "FIELD"), tuple("Film.rated", "FIELD"));
        });
    }

    @Test
    @DisplayName("a coordinate the corpus stopped declaring is swept, and the rest stand")
    void sweepsWhatWentAway(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", "type Film { title: String rated: String }");
            read(dsl, LocalDateTime.now(), file);
            declared(dsl).contains(tuple("Film.rated", "FIELD"));

            write(directory, "schema.graphqls", "type Film { title: String }");
            read(dsl, LocalDateTime.now().plusSeconds(1), file);

            declared(dsl)
                .contains(tuple("Film", "NAMED_TYPE"), tuple("Film.title", "FIELD"))
                .doesNotContain(tuple("Film.rated", "FIELD"));
        });
    }

    @Test
    @DisplayName("each key-to-coordinate map holds its own population under its own key")
    void keyToCoordinateMaps(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                type Film {
                  rated(prefix: String): String
                }
                input FilmFilter {
                  title: String
                }
                enum Rating {
                  G
                }
                """);
            read(dsl, LocalDateTime.now(), file);

            assertThat(dsl.select(GRAPHQL_TYPE_ELEMENT.TYPE_NAME, GRAPHQL_TYPE_ELEMENT.COORDINATE)
                    .from(GRAPHQL_TYPE_ELEMENT)
                    .where(GRAPHQL_TYPE_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .contains(tuple("Film", "Film"), tuple("FilmFilter", "FilmFilter"),
                    tuple("Rating", "Rating"));

            // An object's field and an input object's are one relation, one key shape apiece.
            assertThat(dsl.select(GRAPHQL_FIELD_ELEMENT.TYPE_NAME, GRAPHQL_FIELD_ELEMENT.FIELD_NAME,
                        GRAPHQL_FIELD_ELEMENT.COORDINATE)
                    .from(GRAPHQL_FIELD_ELEMENT)
                    .where(GRAPHQL_FIELD_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3())))
                .contains(tuple("Film", "rated", "Film.rated"),
                    tuple("FilmFilter", "title", "FilmFilter.title"));

            assertThat(dsl.select(GRAPHQL_ARGUMENT_ELEMENT.TYPE_NAME,
                        GRAPHQL_ARGUMENT_ELEMENT.FIELD_NAME, GRAPHQL_ARGUMENT_ELEMENT.ARGUMENT_NAME,
                        GRAPHQL_ARGUMENT_ELEMENT.COORDINATE)
                    .from(GRAPHQL_ARGUMENT_ELEMENT)
                    .where(GRAPHQL_ARGUMENT_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3(), row.value4())))
                .contains(tuple("Film", "rated", "prefix", "Film.rated(prefix:)"));

            assertThat(dsl.select(GRAPHQL_ENUM_VALUE_ELEMENT.TYPE_NAME,
                        GRAPHQL_ENUM_VALUE_ELEMENT.VALUE_NAME, GRAPHQL_ENUM_VALUE_ELEMENT.COORDINATE)
                    .from(GRAPHQL_ENUM_VALUE_ELEMENT)
                    .where(GRAPHQL_ENUM_VALUE_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3())))
                .contains(tuple("Rating", "G", "Rating.G"));
        });
    }

    @Test
    @DisplayName("a type that went away takes its fields and arguments with it, parents last")
    void sweepsTheWholeChain(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                type Film {
                  rated(prefix: String): String
                }
                type Actor {
                  name: String
                }
                """);
            read(dsl, LocalDateTime.now(), file);
            assertThat(coordinates(dsl)).contains("Film", "Film.rated", "Film.rated(prefix:)");

            write(directory, "schema.graphqls", "type Actor { name: String }");
            read(dsl, LocalDateTime.now().plusSeconds(1), file);

            // The whole chain goes, and the sweep order is what lets it: an argument row referencing
            // a field row referencing a type row, deleted innermost first rather than refused.
            assertThat(coordinates(dsl))
                .doesNotContain("Film", "Film.rated", "Film.rated(prefix:)")
                .contains("Actor", "Actor.name");
            // Named rather than counted: the bundled directive vocabulary is read alongside and
            // declares types of its own, so a count would be asserting something about that document.
            assertThat(dsl.select(GRAPHQL_TYPE_ELEMENT.TYPE_NAME).from(GRAPHQL_TYPE_ELEMENT)
                    .where(GRAPHQL_TYPE_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(GRAPHQL_TYPE_ELEMENT.TYPE_NAME))
                .contains("Actor").doesNotContain("Film");
            assertThat(dsl.select(GRAPHQL_ARGUMENT_ELEMENT.COORDINATE).from(GRAPHQL_ARGUMENT_ELEMENT)
                    .where(GRAPHQL_ARGUMENT_ELEMENT.GRAPH_NAME.eq(graph))
                    .fetch(GRAPHQL_ARGUMENT_ELEMENT.COORDINATE))
                .doesNotContain("Film.rated(prefix:)");
        });
    }

    @Test
    @DisplayName("the content anchors carry the payload, and ordinals count from the base declaration")
    void contentAnchors(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                "the film"
                type Film {
                  title: String!
                  rated(prefix: String = "x"): [String]
                }
                input FilmFilter {
                  title: String = "any"
                }
                enum Rating {
                  G
                  PG
                }
                """);
            read(dsl, LocalDateTime.now(), file);

            assertThat(dsl.select(GRAPHQL_TYPE.TYPE_NAME, GRAPHQL_TYPE.KIND, GRAPHQL_TYPE.DESCRIPTION)
                    .from(GRAPHQL_TYPE)
                    .where(GRAPHQL_TYPE.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3())))
                .contains(tuple("Film", "OBJECT", "the film"),
                    tuple("FilmFilter", "INPUT_OBJECT", null),
                    tuple("Rating", "ENUM", null));

            // The type expression is decomposed as the entry decomposed it, and the ordinal counts
            // within the type rather than within the file, from zero. These three cases read 1 and 2
            // until the walk and this derivation were compared: the derivation numbered from one,
            // where the column's own comment, the density gate over merge order and the walk all
            // number from zero, and nothing caught it because the walk writes last and its rows are
            // the ones a reader sees.
            assertThat(dsl.select(GRAPHQL_FIELD.FIELD_NAME, GRAPHQL_FIELD.ORDINAL,
                        GRAPHQL_FIELD.TYPE_SDL, GRAPHQL_FIELD.NON_NULL, GRAPHQL_FIELD.IS_LIST)
                    .from(GRAPHQL_FIELD)
                    .where(GRAPHQL_FIELD.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_FIELD.TYPE_NAME.eq("Film"))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3(), row.value4(),
                        row.value5())))
                .containsExactlyInAnyOrder(
                    tuple("title", 0, "String!", true, false),
                    tuple("rated", 1, "[String]", false, true));

            // An input field lands in the same relation and is the one kind that carries a default.
            assertThat(dsl.select(GRAPHQL_FIELD.DEFAULT_VALUE_SDL).from(GRAPHQL_FIELD)
                    .where(GRAPHQL_FIELD.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_FIELD.TYPE_NAME.eq("FilmFilter"))
                    .fetch(GRAPHQL_FIELD.DEFAULT_VALUE_SDL))
                .containsExactly("\"any\"");

            assertThat(dsl.select(GRAPHQL_ARGUMENT.ARGUMENT_NAME, GRAPHQL_ARGUMENT.ORDINAL,
                        GRAPHQL_ARGUMENT.DEFAULT_VALUE_SDL)
                    .from(GRAPHQL_ARGUMENT)
                    .where(GRAPHQL_ARGUMENT.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_ARGUMENT.TYPE_NAME.eq("Film"))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3())))
                .containsExactly(tuple("prefix", 0, "\"x\""));

            assertThat(dsl.select(GRAPHQL_ENUM_VALUE.VALUE_NAME, GRAPHQL_ENUM_VALUE.ORDINAL)
                    .from(GRAPHQL_ENUM_VALUE)
                    .where(GRAPHQL_ENUM_VALUE.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_ENUM_VALUE.TYPE_NAME.eq("Rating"))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .containsExactlyInAnyOrder(tuple("G", 0), tuple("PG", 1));
        });
    }

    @Test
    @DisplayName("an extension merges after the base declaration whatever order the files are read in")
    void extensionsMergeAfterTheBase(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            // The extension is the older file, so a rule that ordered by mtime alone would put its
            // fields first. Base before extension is what decides it.
            var extension = write(directory, "a-extension.graphqls", "extend type Film { rated: String }");
            var base = write(directory, "b-base.graphqls", """
                "the film"
                type Film { title: String }
                """);
            touch(extension, "2020-01-01T00:00:00");
            touch(base, "2030-01-01T00:00:00");
            read(dsl, LocalDateTime.now(), extension, base);

            assertThat(dsl.select(GRAPHQL_FIELD.FIELD_NAME, GRAPHQL_FIELD.ORDINAL)
                    .from(GRAPHQL_FIELD)
                    .where(GRAPHQL_FIELD.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_FIELD.TYPE_NAME.eq("Film"))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .containsExactlyInAnyOrder(tuple("title", 0), tuple("rated", 1));

            // The kind and the description are the base declaration's, an extension carrying neither.
            assertThat(dsl.select(GRAPHQL_TYPE.KIND, GRAPHQL_TYPE.DESCRIPTION).from(GRAPHQL_TYPE)
                    .where(GRAPHQL_TYPE.GRAPH_NAME.eq(graph)).and(GRAPHQL_TYPE.TYPE_NAME.eq("Film"))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .containsExactly(tuple("OBJECT", "the film"));

            // Both sites are kept, ranked, which is what the ordinals above were computed from.
            assertThat(dsl.select(GRAPHQL_TYPE_DECLARATION.MERGE_ORDINAL,
                        GRAPHQL_TYPE_DECLARATION.IS_EXTENSION)
                    .from(GRAPHQL_TYPE_DECLARATION)
                    .where(GRAPHQL_TYPE_DECLARATION.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_TYPE_DECLARATION.TYPE_NAME.eq("Film"))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .containsExactlyInAnyOrder(tuple(0, false), tuple(1, true));
        });
    }

    @Test
    @DisplayName("a union names its members and a type names its interfaces, from opposite ends")
    void polyMembers(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                interface Node { id: ID! }
                interface Named { name: String }
                type Film implements Node & Named { id: ID! name: String }
                union Searchable = Film | Actor
                type Actor { id: ID! }
                """);
            read(dsl, LocalDateTime.now(), file);

            // The union's container is the declaring type; the interface's container is the
            // interface and the member is whoever implements it.
            assertThat(dsl.select(GRAPHQL_POLY_MEMBER.CONTAINER_KIND,
                        GRAPHQL_POLY_MEMBER.CONTAINER_NAME, GRAPHQL_POLY_MEMBER.MEMBER_TYPE_NAME,
                        GRAPHQL_POLY_MEMBER.DECLARED_ON, GRAPHQL_POLY_MEMBER.POSITION)
                    .from(GRAPHQL_POLY_MEMBER)
                    .where(GRAPHQL_POLY_MEMBER.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3(), row.value4(),
                        row.value5())))
                .contains(
                    // A union numbers from zero and an interface from one, which is inherited and
                    // reproduced rather than corrected.
                    tuple("UNION", "Searchable", "Film", "Searchable", 0),
                    tuple("UNION", "Searchable", "Actor", "Searchable", 1),
                    tuple("INTERFACE", "Node", "Film", "Film", 1),
                    tuple("INTERFACE", "Named", "Film", "Film", 1));
        });
    }

    @Test
    @DisplayName("the directive vocabulary carries its locations and its arguments")
    void directives(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                "binds a table"
                directive @table(name: String, schema: String = "public") repeatable
                    on OBJECT | INTERFACE
                type Film { title: String }
                """);
            read(dsl, LocalDateTime.now(), file);

            assertThat(dsl.select(GRAPHQL_DIRECTIVE.REPEATABLE, GRAPHQL_DIRECTIVE.DESCRIPTION)
                    .from(GRAPHQL_DIRECTIVE)
                    .where(GRAPHQL_DIRECTIVE.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_DIRECTIVE.DIRECTIVE_NAME.eq("table"))
                    .fetch(row -> tuple(row.value1(), row.value2())))
                .containsExactly(tuple(true, "binds a table"));

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_LOCATION.LOCATION)
                    .from(GRAPHQL_DIRECTIVE_LOCATION)
                    .where(GRAPHQL_DIRECTIVE_LOCATION.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_DIRECTIVE_LOCATION.DIRECTIVE_NAME.eq("table"))
                    .fetch(GRAPHQL_DIRECTIVE_LOCATION.LOCATION))
                .containsExactlyInAnyOrder("OBJECT", "INTERFACE");

            assertThat(dsl.select(GRAPHQL_DIRECTIVE_ARGUMENT.ARGUMENT_NAME,
                        GRAPHQL_DIRECTIVE_ARGUMENT.ORDINAL,
                        GRAPHQL_DIRECTIVE_ARGUMENT.DEFAULT_VALUE_SDL)
                    .from(GRAPHQL_DIRECTIVE_ARGUMENT)
                    .where(GRAPHQL_DIRECTIVE_ARGUMENT.GRAPH_NAME.eq(graph))
                    .and(GRAPHQL_DIRECTIVE_ARGUMENT.DIRECTIVE_NAME.eq("table"))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3())))
                .containsExactlyInAnyOrder(tuple("name", 0, null), tuple("schema", 1, "\"public\""));
        });
    }

    @Test
    @DisplayName("a written schema definition states every root, a type named for an operation it leaves out none")
    void rootOperations(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                schema { query: Root }
                type Root { title: String }
                type Query { ignored: String }
                type Mutation { save: String }
                """);
            read(dsl, LocalDateTime.now(), file);

            // QUERY is spelled and points at Root, not at the type named Query. MUTATION is not
            // spelled, and the schema definition is written, so the schema has no mutation root:
            // the name convention answers only where no definition is.
            assertThat(dsl.select(GRAPHQL_ROOT_OPERATION.OPERATION, GRAPHQL_ROOT_OPERATION.TYPE_NAME,
                        GRAPHQL_ROOT_OPERATION.SOURCE_NAME)
                    .from(GRAPHQL_ROOT_OPERATION)
                    .where(GRAPHQL_ROOT_OPERATION.GRAPH_NAME.eq(graph))
                    .fetch(row -> tuple(row.value1(), row.value2(), row.value3() == null)))
                .containsExactly(tuple("QUERY", "Root", false));
        });
    }

    @Test
    @DisplayName("reading the same corpus twice leaves the same rows, restamped")
    void capturingTwiceRestampsRatherThanDuplicating(@TempDir Path directory) {
        withSeededStore(dsl -> {
            seedGraph(dsl, graph);
            var file = write(directory, "schema.graphqls", """
                schema { query: Root }
                directive @table(name: String) on OBJECT
                directive @oneOf on INPUT_OBJECT
                type Root { film: Film }
                type Film implements Node @table(name: "film") { id: ID! title(p: String): String }
                interface Node { id: ID! }
                union Searchable = Film
                input FilmFilter { title: String }
                enum Rating { G }
                """);
            var first = LocalDateTime.now();
            read(dsl, first, file);
            var afterFirst = census(dsl);

            // A second reading of an unchanged corpus, which is where a sweep predicate that is
            // wrong on the second pass shows it: rows deleted, duplicated, or left carrying the
            // older instant. The first pass cannot fail that way, having nothing to sweep.
            var second = first.plusSeconds(1);
            read(dsl, second, file);

            assertThat(census(dsl))
                .as("the same corpus derives the same rows however often it is read")
                .isEqualTo(afterFirst);
            assertThat(stamps(dsl, second))
                .as("and every one of them belongs to the reading that just ran")
                .isEqualTo(afterFirst.values().stream().mapToInt(Integer::intValue).sum());
        });
    }

    /** How many rows each derived anchor holds, which is what a second reading must not change. */
    private Map<String, Integer> census(DSLContext dsl) {
        var counts = new LinkedHashMap<String, Integer>();
        for (Table<?> table : DERIVED) {
            counts.put(table.getName(), dsl.fetchCount(table,
                table.field("GRAPH_NAME", String.class).eq(graph)));
        }
        return counts;
    }

    /** Rows across the anchors carrying one reading's instant. */
    private int stamps(DSLContext dsl, LocalDateTime touchedAt) {
        int total = 0;
        for (Table<?> table : DERIVED) {
            total += dsl.fetchCount(table, table.field("GRAPH_NAME", String.class).eq(graph)
                .and(table.field("TOUCHED_AT", LocalDateTime.class).eq(touchedAt)));
        }
        return total;
    }

    /**
     * The anchors the derivation writes, listed rather than found by prefix: this case is about
     * whether a second reading disturbs them, and a relation missing from the list is one the case
     * would pass without having looked at.
     */
    private static final List<Table<?>> DERIVED = List.of(
        GRAPHQL_ELEMENT, GRAPHQL_TYPE_ELEMENT, GRAPHQL_FIELD_ELEMENT, GRAPHQL_ENUM_VALUE_ELEMENT,
        GRAPHQL_ARGUMENT_ELEMENT, GRAPHQL_TYPE_DECLARATION, GRAPHQL_TYPE, GRAPHQL_FIELD,
        GRAPHQL_ENUM_VALUE, GRAPHQL_ARGUMENT, GRAPHQL_UNION_MEMBER, GRAPHQL_IMPLEMENTS_INTERFACE,
        GRAPHQL_DIRECTIVE, GRAPHQL_DIRECTIVE_LOCATION, GRAPHQL_DIRECTIVE_ARGUMENT,
        GRAPHQL_ROOT_OPERATION);

    /** The graph's elements as coordinate and kind, which is the whole of what this anchor holds. */
    private ListAssert<Tuple> declared(DSLContext dsl) {
        return assertThat(dsl
            .select(GRAPHQL_ELEMENT.COORDINATE, GRAPHQL_ELEMENT.ELEMENT_KIND)
            .from(GRAPHQL_ELEMENT)
            .where(GRAPHQL_ELEMENT.GRAPH_NAME.eq(graph))
            .fetch(row -> tuple(row.value1(), row.value2())));
    }

    /** The coordinates alone, for a count that does not care what kind sits at one. */
    private List<String> coordinates(DSLContext dsl) {
        return dsl.select(GRAPHQL_ELEMENT.COORDINATE)
            .from(GRAPHQL_ELEMENT)
            .where(GRAPHQL_ELEMENT.GRAPH_NAME.eq(graph))
            .fetch(GRAPHQL_ELEMENT.COORDINATE);
    }

    /**
     * Reads every file as its own document, then derives the anchors once, which is the cadence
     * {@link GraphQLAstCapture} runs them at.
     */
    private void read(DSLContext dsl, LocalDateTime touchedAt, Path... files) {
        seedSource(dsl, SchemaLoader.DIRECTIVES_SOURCE_NAME, "SCHEMA_FILE");
        Arrays.stream(files).forEach(file -> seedSource(dsl, file.toString(), "SCHEMA_FILE"));
        SchemaLoader.parsePerSource(Arrays.stream(files).map(SchemaSource::file).toList())
            .perSource()
            .forEach(document ->
                GraphQLAstEntries.write(dsl, graph, document.sourceName(), document.registry(), touchedAt));
        GraphQLAstCapture.anchor(dsl, graph, touchedAt);
    }

    /** Sets a file's modification time, which is what the merge order sorts sources by. */
    private static void touch(Path file, String isoInstant) {
        try {
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.from(
                java.time.LocalDateTime.parse(isoInstant).atZone(java.time.ZoneId.systemDefault())
                    .toInstant()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path write(Path directory, String name, String sdl) {
        try {
            return Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
