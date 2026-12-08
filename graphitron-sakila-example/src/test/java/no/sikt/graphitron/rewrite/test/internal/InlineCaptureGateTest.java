package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.model.test.InlineCaptures;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * This module's tests capture fewer schemas inline over time, never more. The example is where the
 * generated code runs, not where a schema is captured to be read: a capture here reruns the
 * generator in-process, which the module's own build already did. {@link InlineCaptures} counts the
 * capture calls, {@code CapturedGenerator}'s arms among them.
 *
 * <p>A ceiling rather than a roster, so conversions in several sessions do not collide. It may be
 * stale on the low side; what it may not do is rise. Lower it when you convert a site.
 */
@UnitTier
class InlineCaptureGateTest {

    /** Inline capture call sites at the ceiling's last lowering. */
    private static final int CEILING = 2;

    /** Where the arms are defined rather than called. */
    private static final Set<String> HARNESSES = Set.of("CapturedGenerator.java", "InlineCaptureGateTest.java");

    @Test
    @DisplayName("no test starts capturing a schema in-process")
    void inlineCapturesOnlyFall() {
        assertThat(InlineCaptures.in(Path.of("src/test/java"), HARNESSES))
            .as("capture calls in the example module; a schema read belongs to a fact document under "
                + "graphitron-model's src/test/resources/facts, read from FactGraphs where its module tests")
            .hasSizeLessThanOrEqualTo(CEILING);
    }
}
