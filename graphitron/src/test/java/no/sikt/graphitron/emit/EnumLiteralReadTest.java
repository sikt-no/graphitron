package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The store-fed emitters' reading of which values a {@code String} or {@code ID} answers as their
 * database literal, off {@code graphitron_scalar_enum_literal}: a constructed record's slot filled
 * from a database enum column and a vouched-for field over one are read as the literal, a slot or
 * field over a text column as it is. The walk's own reading, {@link EnumLiteralQuery}, holds the same
 * rows. What the emitted code then answers is run against PostgreSQL in the sakila example.
 */
@PipelineTier
class EnumLiteralReadTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String MPAA = "no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating";

    @Test
    void aConstructedSlotFilledFromAnEnumColumnIsReadAsItsLiteral() {
        var reads = FACTS.read("scenarios/scalar-enum-literal", graph -> ConstructEmission.read(graph.handle()))
            .types().get("RatingStub").fields().stream()
            .map(ConstructEmission.ComponentRead.class::cast)
            .collect(Collectors.toMap(ConstructEmission.ComponentRead::field, ConstructEmission.ComponentRead::literal));
        assertThat(reads).isEqualTo(Map.of("rating", true, "label", false));
    }

    @Test
    void aVouchedForFieldOverAnEnumColumnIsReadAsItsLiteral() {
        var components = FACTS.read("scenarios/voucher-issue-enum-literal", graph -> VoucherIssueQuery.read(graph.handle()))
            .issue("FilmRating.internalGraphitronVoucher").orElseThrow().components().stream()
            .collect(Collectors.toMap(VoucherIssueQuery.Component::fieldName, VoucherIssueQuery.Component::literal));
        assertThat(components).isEqualTo(Map.of("rating", true, "title", false));
    }

    @Test
    void theWalkReadsTheTextScalarsAndTheFieldsOverAnEnumColumn() {
        var literals = FACTS.read("scenarios/scalar-enum-literal", graph -> EnumLiteralQuery.read(graph.handle()));
        assertThat(literals.reads("String", MPAA)).isTrue();
        assertThat(literals.reads("ID", MPAA)).isTrue();
        assertThat(literals.readsAny("Int")).isFalse();
        assertThat(literals.readsAny("Path")).isFalse();
        assertThat(literals.literalFields()).contains("Film.rating", "Film.ratingId")
            .doesNotContain("Film.title", "Film.id", "RatingStub.label");
    }

    @Test
    void aFieldReadsALiteralWhenAnyUseOfItDoes() {
        var literals = FACTS.read("scenarios/enum-literal-shared", graph -> EnumLiteralQuery.read(graph.handle()));
        assertThat(literals.literalFields()).containsExactlyInAnyOrder("PivotOverEnum.text_rating", "NestedOverEnum.rating");
    }
}
