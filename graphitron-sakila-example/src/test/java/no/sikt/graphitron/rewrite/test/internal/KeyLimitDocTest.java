package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Drift protection between the default limits on the keys {@code _entities} and {@code nodes} are given
 * and the numbers the user manual states for them: the runtime API's hook table, the federation
 * reference's paragraph anchored {@code representation-limit}, and the global id how-to. Each is
 * pinned to the generated {@code GraphitronRuntime}'s constant, read from the federated build for the
 * representation limit and from the main build for the node id limit, so a change to either default
 * fails here until the manual says what the runtime does.
 */
@UnitTier
class KeyLimitDocTest {

    private static final String MANUAL = "docs/manual";

    private static final int REPRESENTATIONS =
        no.sikt.graphitron.generated.federated.schema.GraphitronRuntime.DEFAULT_REPRESENTATION_LIMIT;
    private static final int NODE_IDS = no.sikt.graphitron.generated.schema.GraphitronRuntime.DEFAULT_NODE_ID_LIMIT;

    @Test
    void theHookTable_namesBothDefaults() throws IOException {
        String page = read("reference/runtime-api.adoc");
        assertThat(page)
            .contains("| " + capitalised(words(REPRESENTATIONS)) + " (`GraphitronRuntime.DEFAULT_REPRESENTATION_LIMIT`)")
            .contains("| " + capitalised(words(NODE_IDS)) + " (`GraphitronRuntime.DEFAULT_NODE_ID_LIMIT`)");
    }

    @Test
    void theFederationReference_namesTheRepresentationLimit() throws IOException {
        String page = read("reference/federation.adoc");
        int at = page.indexOf("[#representation-limit]");
        assertThat(at).as("federation.adoc anchors the limit as representation-limit").isNotNegative();
        int end = page.indexOf("\n\n", at);
        assertThat(page.substring(at, end < 0 ? page.length() : end))
            .contains("A request may give `_entities` " + words(REPRESENTATIONS) + " representations.");
    }

    @Test
    void theGlobalIdHowTo_namesTheNodeIdLimit() throws IOException {
        assertThat(read("how-to/global-id.adoc"))
            .contains("A request may give `nodes` " + words(NODE_IDS) + " ids");
    }

    /** The default as the manual spells it. */
    private static String words(int limit) {
        return switch (limit) {
            case 1_000 -> "a thousand";
            case 10_000 -> "ten thousand";
            default -> throw new AssertionError("the manual has no spelling for " + limit
                + "; say how it reads, here and on the pages this test pins");
        };
    }

    private static String capitalised(String words) {
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String read(String page) throws IOException {
        return Files.readString(locateManual().resolve(page), StandardCharsets.UTF_8);
    }

    private static Path locateManual() {
        Path cwd = Path.of("").toAbsolutePath();
        for (Path p = cwd; p != null; p = p.getParent()) {
            Path candidate = p.resolve(MANUAL);
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("Could not locate " + MANUAL + " by walking up from " + cwd);
    }
}
