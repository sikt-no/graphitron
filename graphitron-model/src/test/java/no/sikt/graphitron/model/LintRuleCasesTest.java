package no.sikt.graphitron.model;

import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLSourceCapture;
import no.sikt.graphitron.model.capture.document.GraphitronAstCapture;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ELEMENT_ENTRY;
import static no.sikt.graphitron.model.Tables.LINT_FINDING;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_ENTRY;
import static no.sikt.graphitron.model.test.SeededStore.seedGraph;
import static no.sikt.graphitron.model.test.SeededStore.withSeededStore;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each rule against a corpus that breaks it and one that does not.
 *
 * <p>These are what the rules are pinned by: each rule is a rule file of the {@code lint-findings}
 * stage, and a corpus written to offend every one of them is the only thing that says each file
 * works. The claim is the message each finding stores, which names what the finding is about and
 * is worded by the rule that drew it, so a rule drawing the wrong subject and a rule wording its
 * subject wrongly fail alike.
 *
 * <p>Asserted as messages rather than as line numbers, because a corpus gains a line whenever
 * somebody adds a case and renumbering every expectation is how a suite stops being edited. The
 * position is asserted separately and structurally, which is the stronger claim anyway: the line a
 * finding names has to be a line the offending name is written on, or the description written above
 * it, so a rule pointing an author at the wrong line fails without anybody having counted lines.
 *
 * <p>Both corpora are captured into one store as two graphs. A store per case is a second of boot
 * each and the budget is shared with every other case in this module.
 */
class LintRuleCasesTest {

    private static final String BREAKS = "lint-cases-breaks";
    private static final String CLEAN = "lint-cases-clean";

    /** Something for every rule, which the shadow beside the statements holds to reaching all nine. */
    private static final String BREAKING = """
        "A widget."
        type Widget {
          "Its name."
          widgetName: String
          widgetland: String
          bare: String
          Colour: String
          kind: Kind
          arg(Locale: String, fine: String): String
          old: String @deprecated
          older: String @deprecated(reason: "use name")
          rated: String @splitQuery @service(service: {className: "Ratings", method: "rated"})
        }

        interface named { name: String }

        union anything = Widget

        enum Kind { first SECOND @index(name: "i") }

        input WidgetFilter { Prefix: String, suffix: String }

        input WidgetSearchInput { term: String }

        scalar dateTime

        type Query {
          widgets: String
          documented: String
        }
        """;

    /**
     * The same shapes written correctly. Every declaration is described, every name is in the shape
     * its grain asks for, the input object's name ends in Input, no field repeats its type's name,
     * and the one deprecation carries a reason.
     */
    private static final String CLEAN_SDL = """
        "A widget."
        type Widget {
          "Its name."
          name: String
          "Its colour."
          colour: String
          "An argument."
          arg("A locale." locale: String): String
          "Retired."
          old: String @deprecated(reason: "use name")
        }

        "Something named."
        interface Named {
          "Its name."
          name: String
        }

        "Anything at all."
        union Anything = Widget

        "A kind of widget."
        enum Kind { FIRST SECOND }

        "A filter."
        input WidgetFilterInput {
          "The prefix."
          prefix: String
        }

        "A date and time."
        scalar DateTime

        "The query root."
        type Query {
          "Every widget."
          widgets: String
        }
        """;

    /**
     * The catalogue against the cases, which is what the walk's registry coverage used to say and
     * says better here. That case asserted every ENGINE rule was registered to exactly one visitor,
     * which is a claim about wiring; this asserts every ENGINE rule is reached by a corpus written
     * to offend it, which is a claim about the rule working. A tenth rule declared and never
     * implemented fails, and so does one implemented and never exercised.
     */
    @Test
    @DisplayName("every rule the catalogue declares is one this corpus reaches")
    void theCasesCoverTheCatalogue() {
        var declared = java.util.Arrays.stream(no.sikt.graphitron.model.lint.LintRule.values())
            .filter(rule -> rule.source() == no.sikt.graphitron.model.lint.LintRule.Source.ENGINE)
            .map(no.sikt.graphitron.model.lint.LintRule::id)
            .toList();
        var reached = new TreeSet<>(EXPECTED.keySet());
        reached.addAll(PINNED_BY_FACTS.keySet());
        assertThat(reached)
            .as("engine rules with no case here, or cases for a rule the catalogue does not declare")
            .containsExactlyInAnyOrderElementsOf(declared);
    }

    /**
     * The rules this corpus cannot offend, each claimed by the fact document named beside it instead:
     * they read the occurrences a schema over a catalog makes, and this corpus has no catalog. The
     * document has to claim the rule's findings, or the rule is pinned by nothing.
     */
    @Test
    @DisplayName("every rule pinned by a fact document is claimed there")
    void theFactDocumentsClaimTheirRules() {
        PINNED_BY_FACTS.forEach((rule, path) -> assertThat(
                no.sikt.graphitron.model.test.FactDocuments.at(path))
            .as("the fact document pinning %s", rule)
            .hasValueSatisfying(document -> assertThat(document.sdl())
                .contains("'" + rule + "'")
                .contains("relation: \"lint_finding\"")));
    }

    /** The engine rules over a catalog's tables, and the fact document claiming each one's findings. */
    private static final Map<String, String> PINNED_BY_FACTS = Map.of(
        "connection-order-not-unique", "scenarios/order-not-unique",
        "list-order-not-unique", "scenarios/order-not-unique",
        "dml-write-length-unrouted", "scenarios/write-length-unrouted",
        "lookupkey-redundant-on-single-key", "scenarios/lookupkey-redundant-on-single-key",
        "splitquery-redundant-on-discriminated-interface-child", "scenarios/lint-ignored-directives",
        "redundant-record-directive", "scenarios/lint-ignored-directives",
        "asconnection-same-table-pk-in", "scenarios/lint-ignored-directives",
        "errors-sigil-redundant", "scenarios/lint-ignored-directives",
        "table-on-input-ignored", "scenarios/lint-ignored-directives");

    @Test
    @DisplayName("each rule draws exactly the findings its corpus offends it with")
    void eachRuleDrawsItsOwnSubjects() {
        withBothCorpora(dsl -> {
            var drawn = messagesByRule(dsl, BREAKS);
            assertThat(drawn).as("the rules this corpus reaches").containsOnlyKeys(EXPECTED.keySet());
            EXPECTED.forEach((rule, messages) -> assertThat(drawn.get(rule))
                .as("messages of %s", rule)
                .containsExactlyInAnyOrderElementsOf(messages));
        });
    }

    @Test
    @DisplayName("a corpus that offends nothing draws nothing")
    void theCleanCorpusIsSilent() {
        withBothCorpora(dsl -> assertThat(messagesByRule(dsl, CLEAN))
            .as("findings against a corpus written the way every rule asks")
            .isEmpty());
    }

    /**
     * The position is the whole point of keying on the entry rather than the coordinate, so it is
     * asserted rather than assumed: the name written at a finding's position, the element it declares
     * or the directive it applies, has to be on that line, or on the next one where the position is a
     * description the declaration was reported at. A rule pointing an author at a line the name is
     * not on fails here without any expectation having counted lines.
     */
    @Test
    @DisplayName("a finding names a line the offending name is written on")
    void everyPositionPointsAtItsSubject() {
        withBothCorpora(dsl -> {
            var lines = BREAKING.lines().toList();
            var wrong = new TreeSet<String>();
            var e = LINT_FINDING_ENTRY;
            var d = GRAPHQL_AST_ELEMENT_ENTRY;
            var a = GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
            dsl.select(e.LINT_RULE, e.SOURCE_LINE, d.COORDINATE, a.NAME)
                .from(e)
                .leftJoin(d).on(d.GRAPH_NAME.eq(e.GRAPH_NAME), d.SOURCE_NAME.eq(e.SOURCE_NAME),
                    d.SOURCE_LINE.eq(e.SOURCE_LINE), d.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
                .leftJoin(a).on(a.GRAPH_NAME.eq(e.GRAPH_NAME), a.SOURCE_NAME.eq(e.SOURCE_NAME),
                    a.SOURCE_LINE.eq(e.SOURCE_LINE), a.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
                .where(e.GRAPH_NAME.eq(BREAKS))
                .fetch()
                .forEach(row -> {
                    String name = row.value4() != null ? row.value4() : nameOf(row.value3());
                    int at = row.value2() - 1;
                    String line = lines.get(at);
                    boolean described = line.trim().startsWith("\"") && at + 1 < lines.size()
                        && lines.get(at + 1).contains(name);
                    if (name == null || !(line.contains(name) || described)) {
                        wrong.add(row.value1() + " sent an author to line " + row.value2()
                            + " for '" + name + "', which reads: " + line.trim());
                    }
                });
            assertThat(wrong).as("findings whose line does not carry the name they are about")
                .isEmpty();
        });
    }

    /**
     * The last name a coordinate spells: the argument of {@code Type.field(arg:)}, the member of
     * {@code Type.member}, the type itself, or null where the position declares nothing.
     */
    private static String nameOf(String coordinate) {
        if (coordinate == null) {
            return null;
        }
        int open = coordinate.indexOf('(');
        if (open >= 0) {
            return coordinate.substring(open + 1, coordinate.indexOf(':', open));
        }
        return coordinate.substring(coordinate.lastIndexOf('.') + 1).replace("@", "");
    }

    /** Every rule, and the findings it draws in the breaking corpus, as their messages word them. */
    private static final Map<String, List<String>> EXPECTED = new TreeMap<>(Map.of(
        "type-names-pascal-case", List.of(
            "Type name 'named' should be PascalCase.",
            "Type name 'anything' should be PascalCase.",
            "Type name 'dateTime' should be PascalCase."),
        "field-names-camel-case", List.of("Field name 'Colour' should be camelCase."),
        "input-and-argument-names-camel-case", List.of(
            "Name 'Locale' should be camelCase.",
            "Name 'Prefix' should be camelCase."),
        "enum-values-screaming-snake-case", List.of("Enum value 'first' should be SCREAMING_SNAKE_CASE."),
        "input-object-name-suffix", List.of(
            "Input object type 'WidgetFilter' should have an 'Input' suffix."),
        "no-typename-prefix", List.of(
            "Field 'Widget.widgetName' is prefixed with its type name; drop the prefix."),
        "types-and-fields-have-descriptions", List.of(
            "Type 'named' should have a description.",
            "Type 'anything' should have a description.",
            "Type 'Kind' should have a description.",
            "Type 'WidgetFilter' should have a description.",
            "Type 'WidgetSearchInput' should have a description.",
            "Type 'dateTime' should have a description.",
            "Type 'Query' should have a description.",
            "Root-operation field 'widgets' should have a description.",
            "Root-operation field 'documented' should have a description."),
        "deprecations-have-a-reason", List.of("@deprecated should carry a non-empty 'reason'."),
        "no-deprecated-directive-usage", List.of(
            "Directive @index is deprecated; see its description for the replacement."),
        "splitquery-redundant-on-service-child", List.of(
            "Widget.rated: @splitQuery is redundant on a child @service field; the service call is"
                + " already batched through a DataLoader. The directive will be ignored.")));

    /** The findings the store decided for {@code graph}, each rule's messages under it. */
    private static Map<String, List<String>> messagesByRule(DSLContext dsl, String graph) {
        var byRule = new TreeMap<String, List<String>>();
        dsl.select(LINT_FINDING.LINT_RULE, LINT_FINDING.MESSAGE)
            .from(LINT_FINDING)
            .where(LINT_FINDING.GRAPH_NAME.eq(graph), LINT_FINDING.KIND.eq("ENTRY"))
            .fetch()
            .forEach(row -> byRule.computeIfAbsent(row.value1(), r -> new java.util.ArrayList<>())
                .add(row.value2()));
        return byRule;
    }

    private static void withBothCorpora(java.util.function.Consumer<DSLContext> body) {
        withSeededStore(BREAKS, dsl -> {
            seedGraph(dsl, CLEAN);
            capture(dsl, BREAKS, BREAKING);
            capture(dsl, CLEAN, CLEAN_SDL);
            body.accept(dsl);
        });
    }

    private static void capture(DSLContext dsl, String graph, String sdl) {
        Path directory = temporaryDirectory();
        try {
            Files.writeString(directory.resolve("schema.graphqls"), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var identity = new GraphIdentity(graph, directory);
        var config = SubjectConfig.of(new SchemaRecipe(directory.resolve("pom.xml"),
            List.of(SchemaRecipe.Binding.pattern("*.graphqls")), List.of("graphqls")));
        var readAt = LocalDateTime.now();
        var reading = GraphQLSourceCapture.capture(dsl, identity, config, readAt);
        var documents = reading.documents();
        GraphQLAstCapture.capture(dsl, identity, documents);
        GraphitronAstCapture.capture(dsl, identity, documents, readAt);
        GraphQLAssemblyCapture.capture(dsl, identity, reading, readAt);
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("lint-rule-cases");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
