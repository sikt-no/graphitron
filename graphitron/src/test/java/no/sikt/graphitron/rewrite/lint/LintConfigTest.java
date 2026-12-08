package no.sikt.graphitron.rewrite.lint;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.lint.LintConfig;

/**
 * The {@link LintConfig} carrier. Which disabled ids a build may name is the store's to judge: an
 * unknown id and an error's code are configuration defects, pinned by the fact documents
 * {@code defects/disabled-rule-unknown} and {@code defects/disabled-rule-names-error}.
 */
@UnitTier
class LintConfigTest {

    @Test
    void carriesWhatItIsGiven() {
        var config = new LintConfig(
            Set.of("input-object-name-suffix", "NODE_METADATA_UNREADABLE"), List.of("Legacy*"));
        assertThat(config.excludedTypePatterns()).containsExactly("Legacy*");
        assertThat(config.isEmpty()).isFalse();
    }

    @Test
    void empty_suppressesNothing() {
        assertThat(LintConfig.empty().isEmpty()).isTrue();
        assertThat(LintConfig.empty().disabledRuleIds()).isEmpty();
        assertThat(LintConfig.empty().excludedTypePatterns()).isEmpty();
    }
}
