package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Structural pins for the unified emission seams: every launcher renders through
 * {@code RootLauncherRenderer.render} over a launcher command row
 * ({@code launcherRenderer_unifiedRenderSites}), and DataLoaders are built in named homes only.
 *
 * <p>Implementation: source-file scan. The render call count is asserted against the
 * generators package's source files (excluding the renderer itself). A launcher body built
 * inline instead of through the renderer moves one call site, moves the count, and trips the
 * assertion.
 *
 * <p>If a new emission site is legitimately added, update the expected count here; the
 * deliberate moment of
 * touching this test is the architectural review point the pin is designed to create.
 */
@UnitTier
class UnifiedEmissionPinsTest {

    private static final Path GENERATORS_DIR =
        Path.of("src/main/java/no/sikt/graphitron/rewrite/generators");

    private static final Path MAIN_SOURCES = Path.of("src/main/java/no/sikt/graphitron");

    @Test
    void launcherRenderer_unifiedRenderSites() throws IOException {
        // The rows-method skeleton retired with the service fold: every rows-method (and root
        // launcher) body now renders through RootLauncherRenderer.render over a launcher
        // command row. This pin is the skeleton pin's successor with a live failure mode
        // (asserting zero RowsMethodSkeleton calls after its deletion could never fail again):
        // it counts the render call sites in the generators package. Current sites (2), both in
        // TypeFetcherGenerator: the two root arms (table and interface; the routine fold merged
        // the routine-sourced root onto the table arm, the fork living in the launcher row's
        // source arm). The service arms left with the walk's service leaves, the batched pivot's
        // with the split pivot the store loads, the DML reentry companion's call with the walk's
        // DML path, and the two batched child arms with the batched children the store loads. A handcrafted bypass replaces one call
        // with inline MethodSpec construction and drops the count; a legitimately new launcher
        // family raises it, and touching this number is the review point.
        long renderSites = countAcrossGenerators(
            Pattern.compile("RootLauncherRenderer\\s*\\.render\\("),
            "RootLauncherRenderer.java");
        assertThat(renderSites)
            .as("Every launcher emit site in generators/ routes through "
                + "RootLauncherRenderer.render; a count move in either direction is a "
                + "deliberate edit here")
            .isEqualTo(2);
    }

    @Test
    void dataLoaderFactory_registrationHomes() throws IOException {
        // The DataLoader-regime census: every source file (recursively under generators/) that
        // builds a loader through LoaderConstruction is a registration home, and the homes are
        // named exactly so a new hand-rolled regime cannot hide. The one:
        // util/EntityFetcherDispatchClassGenerator (the entity loader per type, key alternative
        // and connection key that _entities reads through). The node lookup's and the child
        // loads' loaders are built in emit, outside this walk. A second match means a second
        // regime: name it here deliberately.
        Pattern construction = Pattern.compile("LoaderConstruction\\s*\\.(positional|mapped)\\(");
        var homes = new java.util.TreeMap<String, Long>();
        try (var stream = Files.walk(GENERATORS_DIR)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".java"))
                .forEach(p -> {
                    try {
                        long n = construction.matcher(Files.readString(p)).results().count();
                        if (n > 0) homes.put(p.getFileName().toString(), n);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
        }
        assertThat(homes)
            .as("DataLoader construction homes under generators/ (file -> LoaderConstruction "
                + "call count); a new entry is a new DataLoader regime and a deliberate "
                + "review point")
            .containsExactly(
                java.util.Map.entry("EntityFetcherDispatchClassGenerator.java", 1L));
    }

    @Test
    void dataLoaderFactory_isNamedByTheConstructionFragmentAlone() throws IOException {
        // A loader built anywhere else would be built without the request's options, and so
        // without the consumer's batch size limit: naming DataLoaderFactory is the tell, in
        // generators/ or in any other package that emits.
        Pattern factoryName = Pattern.compile("\\bDataLoaderFactory\\b|\\.new(Mapped)?DataLoader\\(");
        var namers = new java.util.TreeSet<String>();
        try (var stream = Files.walk(MAIN_SOURCES)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".java"))
                .forEach(p -> {
                    try {
                        if (factoryName.matcher(stripComments(Files.readString(p))).find()) {
                            namers.add(p.getFileName().toString());
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
        }
        assertThat(namers)
            .as("main sources naming DataLoaderFactory; a loader is built through "
                + "LoaderConstruction, which passes ErrorRouter.loaderOptions")
            .containsExactly("LoaderConstruction.java");
    }

    /** {@code source} without its block and line comments, which may show the emitted shape. */
    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static long countAcrossGenerators(Pattern pattern, String excludeFile) throws IOException {
        try (var stream = Files.list(GENERATORS_DIR)) {
            return stream
                .filter(p -> p.getFileName().toString().endsWith(".java"))
                .filter(p -> !p.getFileName().toString().equals(excludeFile))
                .mapToLong(p -> {
                    try {
                        return pattern.matcher(Files.readString(p)).results().count();
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .sum();
        }
    }
}
