package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLDirectiveContainer;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchemaElement;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.lint.LintRule;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The federation schema a build publishes, as the schema classes it writes carry it, and the
 * narrowing it reports.
 *
 * <p>What each type is minted and inherits is the store's, claimed by the documents
 * ({@code scenarios/minted-tag-*}, {@code scenarios/configured-tag}, {@code scenarios/configured-note},
 * {@code scenarios/federation-key-configured}) and derived into a registry by
 * {@code EmittedRegistry}, which the model module tests. What stands here is the build's half: the
 * schema classes the documents were generated into carry those rows, and the narrowing reaches the
 * report, located at a carrier, unless its rule is disabled.
 */
@PipelineTier
class StoreEmittedFederationSchemaPipelineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("carriers tagged apart publish each connection under its carrier's tag, and the PageInfo they share under neither")
    void theSchemaClassesCarryTheMintedTags() {
        assertThat(tagNames(no.sikt.graphitron.generated.facts.minted_tag_narrowed.schema
                .QueryStableFilmsConnectionType.type())).containsExactly("stable");
        assertThat(tagNames(no.sikt.graphitron.generated.facts.minted_tag_narrowed.schema
                .QueryExperimentalFilmsConnectionEdgeType.type())).containsExactly("experimental");
        assertThat(tagNames(no.sikt.graphitron.generated.facts.minted_tag_narrowed.schema
                .PageInfoType.type())).isEmpty();
        assertThat(no.sikt.graphitron.generated.facts.minted_tag_narrowed.schema.FilmType.type()
                .getAppliedDirectives("key"))
            .as("the synthesised key, once")
            .hasSize(1);
    }

    @Test
    @DisplayName("the schema classes carry the configured tags the published schema does, and never on a type declaration")
    void theSchemaClassesCarryTheConfiguredTags() {
        var query = no.sikt.graphitron.generated.facts.configured_tag.schema.QueryType.type();
        assertThat(tagNames(query.getFieldDefinition("filmsByFilter").getArgument("filter")))
            .containsExactly("catalog");
        var film = no.sikt.graphitron.generated.facts.configured_tag.schema.FilmType.type();
        assertThat(tagNames(film.getFieldDefinition("title"))).containsExactly("catalog");
        assertThat(tagNames(film.getFieldDefinition("releaseYear")))
            .as("an element tagging itself keeps its own tag alone")
            .containsExactly("own");
        assertThat(tagNames(film)).as("a type declaration is never tagged").isEmpty();
        assertThat(tagNames(no.sikt.graphitron.generated.facts.configured_tag.schema
                .QueryFilmsConnectionConnectionType.type()))
            .as("inherited from the carrier")
            .containsExactly("public");
        GraphQLEnumType rating = no.sikt.graphitron.generated.facts.configured_tag.schema.MpaaRatingType.type();
        assertThat(tagNames(rating.getValue("G"))).containsExactly("catalog");
        GraphQLInputObjectType filter = no.sikt.graphitron.generated.facts.configured_tag.schema.FilmFilterType.type();
        assertThat(tagNames(filter.getFieldDefinition("title"))).containsExactly("catalog");
    }

    @Test
    @DisplayName("the schema classes carry the configured note the published schema does")
    void theSchemaClassesCarryTheConfiguredNote() {
        var note = "Part of cinema.";
        GraphQLObjectType film = no.sikt.graphitron.generated.facts.configured_note.schema.FilmType.type();
        assertThat(film.getDescription()).isEqualTo("A film.\n\n" + note);
        assertThat(film.getFieldDefinition("releaseYear").getDescription()).isEqualTo(note);
        GraphQLEnumType rating = no.sikt.graphitron.generated.facts.configured_note.schema.MpaaRatingType.type();
        assertThat(rating.getValue("G").getDescription()).isEqualTo(note);
        GraphQLInputObjectType filter = no.sikt.graphitron.generated.facts.configured_note.schema.FilmFilterType.type();
        assertThat(filter.getFieldDefinition("title").getDescription()).isEqualTo(note);
    }

    @Test
    @DisplayName("carriers disagreeing on a tag raise one shared-type-tags-narrowed finding, at a carrier, unless the rule is disabled")
    void disagreeingCarriersAreReportedUnlessTheRuleIsDisabled(@TempDir Path tmp) {
        assertThat(narrowedFindings(tmp, "scenarios/minted-tag-narrowed")).singleElement()
            .satisfies(finding -> assertThat(finding.location().getSourceName())
                .as("located at a carrier")
                .endsWith("-carrier.graphqls"));
        assertThat(narrowedFindings(tmp, "scenarios/minted-tag-narrowed-disabled")).isEmpty();
    }

    /** The {@code shared-type-tags-narrowed} findings in the report the build assembles over {@code path}. */
    private static List<BuildWarning.LintFinding> narrowedFindings(Path tmp, String path) {
        var ctx = new RunContext(List.of(), tmp, "StoreEmittedFederationSchemaPipelineTest", tmp,
            DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE);
        ValidationReport report = FACTS.read(path,
            graph -> new GraphQLRewriteGenerator(ctx, graph.handle(), graph.schema()).buildOutput().report());
        return report.warnings().stream()
            .filter(BuildWarning.LintFinding.class::isInstance)
            .map(BuildWarning.LintFinding.class::cast)
            .filter(f -> f.rule() == LintRule.SHARED_TYPE_TAGS_NARROWED)
            .toList();
    }

    private static List<String> tagNames(GraphQLSchemaElement element) {
        return ((GraphQLDirectiveContainer) element).getAppliedDirectives("tag").stream()
            .map(d -> (String) d.getArgument("name").getValue())
            .toList();
    }
}
