package no.sikt.graphitron.mcp;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.lint.LintRule;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;

import java.util.List;
import java.util.function.Consumer;

import static no.sikt.graphitron.model.test.FactWriters.buildWarningFacts;
import static no.sikt.graphitron.model.test.FactWriters.rejectionFacts;

/**
 * A graph of the diagnostics tools' own: rows written through the production residue and warning
 * loaders into a graph lent from the pool the documents are captured into, so a case boots no store
 * and runs no build. What the tools are tested for is what they make of the {@code diagnostic} view,
 * not how a build fills it; which findings a build hands the loaders is the generator's to pin.
 *
 * <p>The standard population holds each arm the facets have to read: three unresolved columns, two
 * sharing the attempt {@code badOne} across two types and two in one file; a lint finding at a
 * position; two lint findings with no position, which is what a whole-build finding carries; and a
 * rule-less advisory. The lint findings are of rules the store does not decide, the loader writing
 * only those; an engine rule's findings are the capture's. A lint or advisory row has no coordinate, so the coordinate axis has an
 * absent bucket of four, and the file axis one of two.
 */
final class DiagnosticsVolume {

    static final String FILM_FILE = "/work/a/film.graphqls";
    static final String ACTOR_FILE = "/work/b/actor.graphqls";

    private DiagnosticsVolume() {}

    /** Runs {@code body} over a lent graph holding {@link #standardErrors()} and {@link #standardWarnings()}'s rows. */
    static void standard(FactGraphs.Reader facts, Consumer<StoreHandle> body) {
        of(facts, standardErrors(), standardWarnings(), body);
    }

    /** Runs {@code body} over a lent graph holding exactly {@code errors} and {@code warnings}. */
    static void of(FactGraphs.Reader facts, List<ValidationError> errors, List<BuildWarning> warnings,
                   Consumer<StoreHandle> body) {
        facts.lend(CatalogInput.of(TestRunContext.of()), ClasspathCorpus.entries(), lent -> {
            rejectionFacts(lent.dsl(), lent.graphName(), lent.directory()).write(errors);
            buildWarningFacts(lent.dsl(), lent.graphName(), lent.directory()).write(warnings);
            body.accept(new StoreHandle(lent.dsl(), lent.graphName()));
            return null;
        });
    }

    static List<ValidationError> standardErrors() {
        return List.of(
            unknownColumn("Film.badOne", "badOne", new SourceLocation(3, 3, FILM_FILE)),
            unknownColumn("Film.badTwo", "badTwo", new SourceLocation(4, 3, FILM_FILE)),
            unknownColumn("Actor.badOne", "badOne", new SourceLocation(2, 3, ACTOR_FILE)));
    }

    static List<BuildWarning> standardWarnings() {
        return List.of(
            BuildWarning.LintFinding.of("Film.language: @record is redundant",
                new SourceLocation(2, 3, FILM_FILE), LintRule.REDUNDANT_RECORD_DIRECTIVE),
            BuildWarning.LintFinding.of("graphql-java is behind the version graphitron is built against", null,
                LintRule.GRAPHQL_JAVA_VERSION_LAG),
            BuildWarning.LintFinding.of("jOOQ is behind the version graphitron is built against", null,
                LintRule.JOOQ_VERSION_LAG),
            new BuildWarning.NoRule("@table on input type 'FilmInput' is deprecated",
                new SourceLocation(8, 1, FILM_FILE)));
    }

    static ValidationError unknownColumn(String coordinate, String attempt, SourceLocation location) {
        return ValidationError.forField(coordinate,
            Rejection.unknownColumn("column could not be resolved", attempt, List.of()), location);
    }
}
