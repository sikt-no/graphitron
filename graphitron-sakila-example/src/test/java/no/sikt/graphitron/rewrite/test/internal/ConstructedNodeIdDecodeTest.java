package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.Record1;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The decode the generated {@link NodeIdEncoder} emits for a node a {@code @construct} builds, which
 * has no table: an id of {@code ConstructedLanguage} decodes into the tuple of its key slots' values,
 * typed as the slots' components, and anything else is no such id.
 */
@UnitTier
class ConstructedNodeIdDecodeTest {

    @Test
    void anIdOfTheNodeDecodesIntoItsKeySlotsValues() {
        Record1<Integer> key = NodeIdEncoder.decodeConstructedLanguage(
            NodeIdEncoder.encode("ConstructedLanguage", 7));
        assertThat(key.value1()).isEqualTo(7);
        assertThat(key.field1().getName()).isEqualTo("language_id");
    }

    @Test
    void anIdThatIsNotOneOfTheNodesDecodesToNull() {
        assertThat(NodeIdEncoder.decodeConstructedLanguage(NodeIdEncoder.encode("LanguageNode", 7))).isNull();
        assertThat(NodeIdEncoder.decodeConstructedLanguage(NodeIdEncoder.encode("ConstructedLanguage", "x")))
            .isNull();
        assertThat(NodeIdEncoder.decodeConstructedLanguage("not-a-node-id")).isNull();
    }

    @Test
    void theStrictDecodeRefusesWhatTheDecodeFindsNone() {
        assertThat(NodeIdEncoder.decodeConstructedLanguageOrThrow(NodeIdEncoder.encode("ConstructedLanguage", 3))
            .value1()).isEqualTo(3);
        assertThatThrownBy(() -> NodeIdEncoder.decodeConstructedLanguageOrThrow("not-a-node-id"))
            .isInstanceOf(RuntimeException.class);
    }
}
