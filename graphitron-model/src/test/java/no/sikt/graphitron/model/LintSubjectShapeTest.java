package no.sikt.graphitron.model;

import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLSourceCapture;
import no.sikt.graphitron.model.capture.document.GraphitronAstCapture;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.LINT_FINDING;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_ENTRY;
import static no.sikt.graphitron.model.Tables.LINT_FINDING_FIX;
import static no.sikt.graphitron.model.test.SeededStore.withSeededStore;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a finding is about, and whether its wording and its fix follow from it.
 *
 * <p>A rule does not determine the kind of thing it speaks about. {@code types-and-fields-have-descriptions}
 * speaks about a type and about a root operation's field; {@code no-deprecated-directive-usage} about
 * a directive, an argument of one and a field of an input object. Each rule file states its own
 * positions and words them itself, so the failure worth catching is a rule drawing a finding at a
 * kind of position it has no wording for: the row is under the right rule, saying something about a
 * thing it was never meant to name.
 *
 * <p>This pins that every finding sits at a written position of a kind its rule speaks about, that a
 * wording naming the enclosing thing names it, and that a fix rewriting a name is offered only where
 * the position is the name. The domain is written out rather than counted, because the failure worth
 * catching is a rule starting to draw at a kind nobody wrote a wording for.
 */
class LintSubjectShapeTest {

    private static final String GRAPH = "lint-subject-shape";

    /** Something for each kind of position a single document can reach without the bundled vocabulary. */
    private static final String SDL = """
        type Widget {
          widgetName: String
          Colour: String
          "Its hue."
          Hue: String
          arg(Locale: String): String
          old: String @deprecated
        }

        enum Kind { first }

        input WidgetFilter { Prefix: String }

        type Query { widgets: String }
        """;

    /** Every pair of rule and kind of written position a rule file words a finding at. */
    private static final Set<String> DOMAIN = Set.of(
        "input-object-name-suffix/TYPE_DECLARATION",
        "type-names-pascal-case/TYPE_DECLARATION",
        "enum-values-screaming-snake-case/ENUM_VALUE_DEFINITION",
        "input-and-argument-names-camel-case/INPUT_FIELD",
        "input-and-argument-names-camel-case/FIELD_ARGUMENT",
        "field-names-camel-case/FIELD_DEFINITION",
        "no-typename-prefix/FIELD_DEFINITION",
        "types-and-fields-have-descriptions/TYPE_DECLARATION",
        "types-and-fields-have-descriptions/FIELD_DEFINITION",
        "deprecations-have-a-reason/FIELD_DIRECTIVE",
        "deprecations-have-a-reason/INPUT_VALUE_DIRECTIVE",
        "deprecations-have-a-reason/ENUM_VALUE_DIRECTIVE",
        "no-deprecated-directive-usage/TYPE_DIRECTIVE",
        "no-deprecated-directive-usage/FIELD_DIRECTIVE",
        "no-deprecated-directive-usage/INPUT_VALUE_DIRECTIVE",
        "no-deprecated-directive-usage/ENUM_VALUE_DIRECTIVE",
        "no-deprecated-directive-usage/SCHEMA_DIRECTIVE",
        "no-deprecated-directive-usage/APPLIED_ARGUMENT",
        "no-deprecated-directive-usage/VALUE",
        "splitquery-redundant-on-service-child/FIELD_DIRECTIVE");

    /** One finding as the store holds it: the rule, the kind of position, the wording and whether it carries a fix. */
    private record Finding(String rule, String kind, String message, boolean fixed) {}

    /** The graph's findings, captured once and read before any case asserts. */
    private static List<Finding> findings;

    @BeforeAll
    static void capture() {
        var e = LINT_FINDING_ENTRY;
        var a = GRAPHQL_AST_ENTRY;
        var l = LINT_FINDING;
        var f = LINT_FINDING_FIX;
        withCapture(dsl -> findings = dsl.select(e.LINT_RULE, a.ENTRY_KIND, l.MESSAGE, f.DESCRIPTION)
            .from(e)
            .join(l).on(l.GRAPH_NAME.eq(e.GRAPH_NAME), l.PLACE.eq(e.PLACE), l.LINT_RULE.eq(e.LINT_RULE))
            .leftJoin(a).on(a.GRAPH_NAME.eq(e.GRAPH_NAME), a.SOURCE_NAME.eq(e.SOURCE_NAME),
                a.SOURCE_LINE.eq(e.SOURCE_LINE), a.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
            .leftJoin(f).on(f.GRAPH_NAME.eq(e.GRAPH_NAME), f.PLACE.eq(e.PLACE), f.LINT_RULE.eq(e.LINT_RULE))
            .where(e.GRAPH_NAME.eq(GRAPH))
            .fetch(row -> new Finding(row.value1(), row.value2() == null ? null : row.value2().name(),
                row.value3(), row.value4() != null)));
    }

    @Test
    @DisplayName("every finding sits at a written position of a kind its rule speaks about")
    void theSubjectIsTotalAndInsideTheDomain() {
        assertThat(findings.stream().filter(f -> f.kind() == null))
            .as("findings at a position nothing was written at")
            .isEmpty();
        assertThat(pairs())
            .as("pairs of rule and position no wording covers, which is a rule drawing by accident")
            .isSubsetOf(DOMAIN);
        assertThat(pairs())
            .as("the corpus has to reach several pairs, or being inside the domain is vacuous")
            .hasSizeGreaterThanOrEqualTo(7);
    }

    /**
     * A wording that names the enclosing thing as well as the subject names both, and no wording
     * renders a missing name as the word null into a build warning.
     */
    @Test
    @DisplayName("a wording naming the enclosing thing names it")
    void theParentFollowsTheTemplate() {
        assertThat(findings.stream().map(Finding::message))
            .as("wordings rendering a missing name")
            .noneMatch(message -> message.contains("null"));
        assertThat(findings.stream().filter(f -> f.rule().equals("no-typename-prefix")).map(Finding::message))
            .as("the prefix rule names the type the field repeats")
            .containsExactly("Field 'Widget.widgetName' is prefixed with its type name; drop the prefix.");
    }

    /**
     * A described declaration is reported at its description, so the characters at the position are
     * the author's prose. Both halves are asserted over one corpus and one rule, the two fields
     * differing in nothing but whether somebody documented them: a rename offered at both would
     * replace the prose, and one offered at neither has silently retired the rename altogether.
     */
    @Test
    @DisplayName("the rename is offered only where no description displaced the position")
    void theFlagFollowsTheDescription() {
        assertThat(fixed("Colour"))
            .as("an undescribed field is reported at its own name token and offered the rename")
            .containsExactly(true);
        assertThat(fixed("Hue"))
            .as("a described field is reported at the description and offered nothing")
            .containsExactly(false);
    }

    /** Whether the camel-case findings about one offending name carry a fix. */
    private static List<Boolean> fixed(String subject) {
        return findings.stream()
            .filter(f -> f.rule().equals("field-names-camel-case")
                && f.message().equals("Field name '" + subject + "' should be camelCase."))
            .map(Finding::fixed)
            .toList();
    }

    private static Set<String> pairs() {
        var found = new TreeSet<String>();
        findings.forEach(f -> found.add(f.rule() + "/" + f.kind()));
        return found;
    }

    private static void withCapture(java.util.function.Consumer<DSLContext> body) {
        withSeededStore(GRAPH, dsl -> {
            Path directory = temporaryDirectory();
            try {
                Files.writeString(directory.resolve("schema.graphqls"), SDL, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            var graph = new GraphIdentity(GRAPH, directory);
            var config = SubjectConfig.of(new SchemaRecipe(directory.resolve("pom.xml"),
                List.of(SchemaRecipe.Binding.pattern("*.graphqls")), List.of("graphqls")));
            var readAt = LocalDateTime.now();
            var reading = GraphQLSourceCapture.capture(dsl, graph, config, readAt);
            var documents = reading.documents();
            GraphQLAstCapture.capture(dsl, graph, documents);
            GraphitronAstCapture.capture(dsl, graph, documents, readAt);
            GraphQLAssemblyCapture.capture(dsl, graph, reading, readAt);
            body.accept(dsl);
        });
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("lint-subject-shape");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
