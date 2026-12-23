package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the dispatch tables are emitted from, read off the {@code scenarios/error-handler-dispatch-order}
 * document: each {@code @error} type's handlers in array order with their content, a blank
 * {@code description:} read as none, the type no errors field lists, each outcome's container and
 * members in match order, and the {@code @error}-only containers.
 */
@PipelineTier
class ErrorMappingsQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static ErrorMappingsQuery.Rows rows() {
        return FACTS.read("scenarios/error-handler-dispatch-order", graph -> ErrorMappingsQuery.read(graph.handle()));
    }

    @Test
    void aTypesHandlersStandInArrayOrderWithTheirKindAndContent() {
        assertThat(rows().errorTypes().get("Mixed").handlers()).containsExactly(
            new ErrorMappingsQuery.GenericHandler("Mixed", 0, "java.lang.RuntimeException", null, "Mixed catch-all."),
            new ErrorMappingsQuery.ValidationHandler("Mixed", 1),
            new ErrorMappingsQuery.DatabaseHandler("Mixed", 2, "22003", null, null, "Mixed overflow."));
    }

    @Test
    void aDatabaseHandlersMatchesTextIsRead() {
        assertThat(rows().errorTypes().get("RateMatch").handlers()).containsExactly(
            new ErrorMappingsQuery.DatabaseHandler("RateMatch", 0, "22003", null, "rental_rate", null));
    }

    @Test
    void aBlankDescriptionReadsAsNone() {
        assertThat(rows().errorTypes().get("Blank").handlers()).containsExactly(
            new ErrorMappingsQuery.GenericHandler("Blank", 0, "java.lang.UnsupportedOperationException", null, null));
    }

    @Test
    void anErrorTypeNoErrorsFieldListsIsStillRead() {
        var rows = rows();
        assertThat(rows.errorTypes()).containsKey("Unlisted");
        assertThat(rows.channels()).noneMatch(c -> c.members().contains("Unlisted"));
    }

    @Test
    void eachOutcomeNamesItsContainerAndItsMembersInMatchOrder() {
        assertThat(rows().channels()).contains(
            new ErrorMappingsQuery.Channel("CrossTypePayload", "CrossTypeError", java.util.List.of("Catchall", "Overflow")),
            new ErrorMappingsQuery.Channel("PreferOwnPayload", "PreferOwnError", java.util.List.of("Own", "Catchall")),
            new ErrorMappingsQuery.Channel("AlonePayload", "AloneError", java.util.List.of("Catchall")));
    }

    @Test
    void theErrorOnlyContainersAreEveryUnionOfErrorTypes() {
        assertThat(rows().containerNames()).containsExactlyInAnyOrder(
            "AloneError", "BareOnlyError", "BareSqlError", "BlankError", "CrossTypeError", "DeepOrSqlError",
            "FallbackError", "MatchError", "OwnError", "PreferOwnError", "SqlGenericError", "TwoSqlError",
            "WithinTypeError");
    }
}
