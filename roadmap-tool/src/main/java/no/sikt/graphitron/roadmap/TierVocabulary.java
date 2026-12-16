package no.sikt.graphitron.roadmap;

import java.util.Comparator;
import java.util.List;

/**
 * The tier vocabulary, mirroring the {@code @UnitTier} / {@code @PipelineTier} /
 * {@code @CompilationTier} / {@code @ExecutionTier} annotations in {@code graphitron}'s test
 * sources. {@link SourceCoverageReport} orders its per-tier coverage columns by this list.
 */
final class TierVocabulary {

    /** Four-arm ordering: {@code unit < pipeline < compilation < execution}. */
    static final List<String> TIER_ORDER = List.of("unit", "pipeline", "compilation", "execution");

    /**
     * Deliberately off the ordering: cross-cutting marks tests that exercise many arms at once
     * and is reported as a separate flag, never as a rank.
     */
    static final String CROSS_CUTTING = "cross-cutting";

    private TierVocabulary() {}

    /** Orders tier names by {@link #TIER_ORDER}; names off the ordering sort last, alphabetically. */
    static Comparator<String> tierOrder() {
        return Comparator.<String>comparingInt(t -> {
            int i = TIER_ORDER.indexOf(t);
            return i < 0 ? Integer.MAX_VALUE : i;
        }).thenComparing(Comparator.naturalOrder());
    }
}
