package no.sikt.graphitron.rewrite;

import graphql.schema.FieldCoordinates;
import no.sikt.graphitron.emit.ChildLoadQuery;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A field the store routes by its entity's voucher, which the walk does not classify to the leaf the
 * voucher step is emitted for, fails generation rather than reading on the caller's own connection.
 */
@UnitTier
class VouchedRouteInvariantTest {

    @Test
    void aRouteTheWalkDoesNotHonourFailsGeneration() {
        var model = new GraphitronSchema(Map.of(), Map.of());
        assertThatThrownBy(() -> GraphitronSchemaBuilder.requireVouchedRoutesBatched(model, Set.of("Result.items"), ChildLoadQuery.Loads.none()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'Result.items' is routed by its entity's voucher")
            .hasMessageContaining("no voucher step is emitted");
    }

    @Test
    void aFieldTheWalkCouldNotClassifyIsLeftToItsRefusal() {
        var unclassified = new UnclassifiedField("Result", "items", null, Rejection.structural("refused"));
        var model = new GraphitronSchema(Map.of(), Map.of(FieldCoordinates.coordinates("Result", "items"), unclassified));
        assertThatCode(() -> GraphitronSchemaBuilder.requireVouchedRoutesBatched(model, Set.of("Result.items"), ChildLoadQuery.Loads.none()))
            .doesNotThrowAnyException();
    }
}
