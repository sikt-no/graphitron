package no.sikt.graphitron.rewrite.test.harness;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

import java.util.Objects;

/**
 * Initializes this module's two generated catalogs once, on the launcher's thread, before any test
 * class runs, so that test classes running concurrently find them initialized whichever of their
 * classes they touch first.
 *
 * <p>jOOQ's generated classes form an initialization cycle wherever a table's own initializer
 * builds an array of a generated enum, as {@code public.films_rated_any(mpaa_rating[])} does: jOOQ
 * renders the array's element type in its constructor, which reaches the schema class, and the
 * schema class holds an instance field for each of its tables. One thread completes such a cycle
 * alone. Two threads entering it from its two ends each wait for the class the other is
 * initializing, and never wake. One end is the {@code Tables} class, which generated code and a
 * test's static field read. The other is {@code DefaultCatalog}, which the generator's
 * {@code JooqCatalog} loads, or the schema itself, which rendering a qualified name reaches.
 * Entering through {@code DefaultCatalog} first, as here, is the order the generator's own path
 * takes, so a test sees the catalog in the state the generator does.
 *
 * <p>Registered with the JUnit Platform through {@code META-INF/services}. The Platform reads that
 * registration whatever Jupiter's extension autodetection is set to, so this runs in every module
 * that takes this module's test-jar.
 */
public final class FixtureCatalogFirst implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        initialize();
    }

    /** Initializes both catalogs, each through its {@code DefaultCatalog}, on the calling thread. */
    static void initialize() {
        Objects.requireNonNull(no.sikt.graphitron.rewrite.test.jooq.DefaultCatalog.DEFAULT_CATALOG);
        Objects.requireNonNull(no.sikt.graphitron.rewrite.singleschemafixture.DefaultCatalog.DEFAULT_CATALOG);
    }
}
