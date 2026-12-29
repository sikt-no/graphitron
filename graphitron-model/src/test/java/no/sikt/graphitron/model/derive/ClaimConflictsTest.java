package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.TestRunContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * The build's report of the directive mutual-exclusivity rule, as {@link ClaimConflicts} composes it
 * from the claim defects and the claims under them. What the defects and claims are is claimed in
 * the documents that write them, {@code defects/claims-conflict} and
 * {@code defects/claims-conflict-undecoded}; what stands here is the reader: one typed rejection per
 * defect, a conflict naming the directives that wrote its claims in {@link AuthoredClaim}'s order,
 * a routine beside a lookup key deferred rather than refused, and the report scoped to the graph it
 * is asked for.
 */
class ClaimConflictsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The document holding a claim defect of each shape the reader composes. */
    private static final String CONFLICTS = "defects/claims-conflict";

    /** A rejection reduced to what a consumer reads off it: its arm, and the directives it names. */
    private record Reported(Class<? extends Rejection> arm, List<String> directives) {

        static Reported of(Rejection rejection) {
            return new Reported(rejection.getClass(),
                rejection instanceof Rejection.InvalidSchema.DirectiveConflict conflict
                    ? conflict.directives() : List.of());
        }
    }

    private static Reported conflict(String... directives) {
        return new Reported(Rejection.InvalidSchema.DirectiveConflict.class, List.of(directives));
    }

    private static Reported deferred() {
        return new Reported(Rejection.Deferred.class, List.of());
    }

    @Test
    @DisplayName("every claim defect is one typed violation naming its directives in claim order")
    void everyClaimDefectIsOneTypedViolation() {
        var violations = FACTS.read(CONFLICTS, graph ->
            ClaimConflicts.detect(graph.handle().dsl(), graph.handle().graphName()).violations());

        Map<String, Reported> reported = new LinkedHashMap<>();
        violations.forEach(v -> assertThat(reported.put(v.coordinate(), Reported.of(v.rejection())))
            .as("one violation at %s", v.coordinate()).isNull());

        assertThat(reported).containsExactly(
            entry("Failure", conflict("table", "error")),
            entry("Misspelt", conflict("table", "error")),
            entry("Film.constructAndNamed", conflict("construct", "field")),
            entry("Film.constructAndReference", conflict("construct", "reference")),
            entry("Film.constructAndService", conflict("service", "construct")),
            entry("Film.constructAndSplitQuery", conflict("construct", "splitQuery")),
            entry("Film.namedAndComputed", conflict("externalField", "field")),
            entry("Film.pivotAndComputed", conflict("externalField", "pivot")),
            entry("Film.pivotAndConstruct", conflict("construct", "pivot")),
            entry("Film.pivotAndNamed", conflict("field", "pivot")),
            entry("Film.pivotAndNodeId", conflict("nodeId", "pivot")),
            entry("Film.pivotAndService", conflict("service", "pivot")),
            entry("Film.pivotAndServiceAlone", conflict("service", "pivot")),
            entry("Film.pivotOverRoutine", conflict("routine", "pivot")),
            entry("Film.pivotSplitAndKey", conflict("lookupKey", "pivot")),
            entry("Film.readNamedId", conflict("externalField", "nodeId")),
            entry("Film.readTwice", conflict("externalField", "nodeId")),
            entry("Film.serviceAndLateral", conflict("service", "routine")),
            entry("Film.serviceAndNodeId", conflict("service", "nodeId")),
            entry("Film.serviceAndReader", conflict("service", "externalField")),
            entry("Film.serviceAndSplitRoutine", conflict("service", "routine")),
            entry("Film.splitRoutineAndKey", deferred()),
            entry("Mutation.upsertAndService", conflict("service", "mutation")),
            entry("Mutation.writeAndNodeId", conflict("nodeId", "mutation")),
            entry("Mutation.writeAndPivot", conflict("mutation", "pivot")),
            entry("Mutation.writeAndService", conflict("service", "mutation")),
            entry("Query.pivotAtRootAndNamed", conflict("field", "pivot")),
            entry("Query.routineAndKey", deferred()),
            entry("Query.routineAndPivot", conflict("routine", "pivot")),
            entry("Query.routineChainAndKey", deferred()),
            entry("Query.serviceAndKey", conflict("service", "lookupKey")),
            entry("Query.serviceAndPivot", conflict("service", "pivot")),
            entry("Query.serviceAndRoutine", conflict("service", "routine")),
            entry("Query.serviceAndRoutineChain", conflict("service", "routine")),
            entry("Query.serviceRoutineAndKey", conflict("service", "lookupKey", "routine")),
            entry("Unreached.serviceAndNodeId", conflict("service", "nodeId")));

        var failure = violations.getFirst();
        assertThat(failure.coordinate()).isEqualTo("Failure");
        assertThat(failure.location())
            .as("a type's conflict is located at the declaration it was written on")
            .isNotNull();
        assertThat(failure.location().getSourceName()).endsWith("claims-conflict.graphqls");

        var field = violations.stream()
            .filter(v -> v.coordinate().equals("Film.serviceAndReader")).findFirst().orElseThrow();
        assertThat(field.location())
            .as("a field's conflict is located at the field it was written on")
            .isNotNull();
        assertThat(field.location().getSourceName()).endsWith("claims-conflict.graphqls");
    }

    @Test
    @DisplayName("a schema whose claiming applications do not decode still reports their conflicts")
    void undecodedApplicationsStillConflict() {
        var reported = FACTS.read("defects/claims-conflict-undecoded", graph ->
            ClaimConflicts.detect(graph.handle().dsl(), graph.handle().graphName()).violations()
                .stream().collect(LinkedHashMap<String, Reported>::new,
                    (m, v) -> m.put(v.coordinate(), Reported.of(v.rejection())), Map::putAll));

        assertThat(reported).containsExactly(
            entry("Mutation.createFilm", conflict("service", "mutation")),
            entry("Query.broken", conflict("service", "routine")));
    }

    @Test
    @DisplayName("a graph's report holds its own conflicts and none of a sibling graph's")
    void siblingGraphConflictsDoNotLeak() {
        var jooq = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lend(jooq, classpath, lent -> {
            String own = lent.document("scenarios/type-claim", "own", jooq, classpath);
            String sibling = lent.document(CONFLICTS, "sibling", jooq, classpath);

            assertThat(ClaimConflicts.detect(lent.dsl(), own).violations())
                .as("the sibling graph's conflicts must not surface in this graph's report, the two "
                    + "graphs holding the same type names")
                .isEmpty();
            assertThat(ClaimConflicts.detect(lent.dsl(), sibling).violations())
                .extracting(ValidationError::coordinate)
                .contains("Film.serviceAndNodeId");
            return null;
        });
    }
}
