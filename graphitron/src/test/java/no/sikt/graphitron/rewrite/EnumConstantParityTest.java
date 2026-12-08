package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EnumMappingResolver#constantMismatches}, the constant-comparison core the GraphQL-enum
 * coercion check projects off. It compares against Java constant names because the generated code
 * calls {@code valueOf}.
 *
 * <p>{@link MpaaRating} is the subject because its database literal and constant name diverge: the
 * literal {@code PG-13} is the constant {@code PG_13}, so the dashed literal is a mismatch.
 */
@UnitTier
class EnumConstantParityTest {

    private static List<EnumMappingResolver.EnumConstantParity.Target> targets(String... values) {
        return java.util.Arrays.stream(values)
            .map(v -> new EnumMappingResolver.EnumConstantParity.Target(v, v))
            .toList();
    }

    @Test
    void javaNameSpelling_isWhatValueOfTakes() {
        assertThat(EnumMappingResolver.constantMismatches(MpaaRating.class, targets("G", "PG_13", "NC_17")))
            .as("valueOf takes the constant name, which is the GraphQL-enum caller's namespace")
            .isEmpty();

        assertThat(EnumMappingResolver.constantMismatches(MpaaRating.class, targets("PG-13")))
            .as("and the dashed literal is not a constant name")
            .singleElement()
            .satisfies(m -> assertThat(m.candidates()).containsExactly("G", "PG", "PG_13", "R", "NC_17"));
    }

    @Test
    void mismatchCarriesTheAuthoredSpellingSeparatelyFromTheComparedForm() {
        var mapped = List.of(new EnumMappingResolver.EnumConstantParity.Target("Pg13", "NOPE"));
        assertThat(EnumMappingResolver.constantMismatches(MpaaRating.class, mapped))
            .singleElement()
            .satisfies(m -> {
                assertThat(m.sdlValueName())
                    .as("the diagnostic names what the author wrote, not the mapped form")
                    .isEqualTo("Pg13");
                assertThat(m.runtimeValue()).isEqualTo("NOPE");
            });
    }

    @Test
    void constantNamesKeepDeclarationOrder() {
        assertThat(EnumMappingResolver.constantNames(MpaaRating.class))
            .as("candidate hints read best in the enum's own order, not a hash order")
            .containsExactly("G", "PG", "PG_13", "R", "NC_17");
    }
}
