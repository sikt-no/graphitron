package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tier for the {@link FetchersHelperNames} resolver. The {@code decode*} namespace is keyed on
 * GraphQL type names rather than classes and so has no disambiguation to exercise; what it keeps
 * here is the spelling of each namespace.
 */
@UnitTier
class FetchersHelperNamesTest {

    private static final String A_RECORDS = "com.acme.jooq.multischema_a.tables.records";

    @Test
    void bareResolver_answersSimpleNameForAnyClass() {
        var bare = FetchersHelperNames.bare();
        var event = ClassName.get(A_RECORDS, "EventRecord");
        assertThat(bare.createSingular(event)).isEqualTo("createEventRecord");
        assertThat(bare.decodeSingular("Event")).isEqualTo("decodeEventRecord");
    }
}
