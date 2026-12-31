package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Holds the places where the generator and the model read a system property or the environment to a
 * list. {@code graphitron:generate} skips a run whose inputs have not changed, and
 * {@link no.sikt.graphitron.model.run.RunInputs} knows those off the run's context: a value read
 * from the system reaches the generated code without passing it, and a build that changed only that
 * would keep the old code.
 *
 * <p>When this fires, let the value reach the generator through
 * {@link no.sikt.graphitron.model.config.RunContext}, or list it here where it cannot change what is
 * generated.
 */
@UnitTier
class SystemReadGuardTest {

    private static final Pattern READ = Pattern.compile(
        "System\\.getProperty|System\\.getProperties|System\\.getenv|Boolean\\.getBoolean|Integer\\.getInteger|Long\\.getLong");

    /** How often each file reads the system, and why no reading of it reaches generated code. */
    private static final Map<String, Integer> KNOWN = Map.of(
        // Where a dev session's store is kept and swept.
        "graphitron-model/src/main/java/no/sikt/graphitron/model/boot/StoreReaper.java", 1,
        "graphitron-model/src/main/java/no/sikt/graphitron/model/boot/UserCacheRoot.java", 4,
        // How much memory the store may use.
        "graphitron-model/src/main/java/no/sikt/graphitron/model/boot/StoreUse.java", 2,
        // The JDK's vendor, which is itself one of the run's inputs.
        "graphitron-model/src/main/java/no/sikt/graphitron/model/classpath/EntryStamp.java", 1,
        // How a path is shortened in the log.
        "graphitron/src/main/java/no/sikt/graphitron/rewrite/GraphQLRewriteGenerator.java", 1);

    @Test
    void whatIsReadFromTheSystemIsListed() throws IOException {
        Path root = GuardScope.locateRepoRoot();
        var found = new TreeMap<String, Integer>();
        for (String module : List.of("graphitron", "graphitron-model", "graphitron-store-functions")) {
            try (var files = Files.walk(root.resolve(module).resolve("src/main/java"))) {
                files.filter(file -> file.toString().endsWith(".java")).forEach(file -> {
                    int reads = reads(file);
                    if (reads > 0) {
                        found.put(root.relativize(file).toString().replace('\\', '/'), reads);
                    }
                });
            }
        }
        assertThat(found).isEqualTo(new TreeMap<>(KNOWN));
    }

    private static int reads(Path file) {
        try {
            return (int) READ.matcher(String.join("\n", JavaSourceRegions.code(Files.readString(file)))).results().count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
