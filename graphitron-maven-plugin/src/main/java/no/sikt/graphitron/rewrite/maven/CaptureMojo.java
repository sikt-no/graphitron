package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.run.GraphitronStore;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.codehaus.plexus.util.xml.Xpp3Dom;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Fills the fact store from the build's inputs and stops: the schema documents, the jOOQ catalog,
 * the classpath and the configuration, each read by the gatherer that owns it. No lint, no
 * validation, no generated sources, and no generator: the goal orchestrates against the model
 * alone. Invoke as {@code mvn graphitron:capture}.
 *
 * <p>It never fails over the schema it read, which is what it exists for. A store is how a
 * developer debugs a schema, explores it and writes the queries the rest of graphitron is made of,
 * and a broken schema is exactly when one is wanted; what the schema's own stages thought of the
 * document is in the store as rows, not in the build's exit code. The goal fails only where it
 * cannot capture. It is also the one build goal that leaves its store behind, under
 * {@code target/graphitron-model/}: {@code generate} and {@code validate} hold theirs in memory.
 * A command line can name another store, shared with other projects' captures, and then the goal
 * refuses what would record the wrong graph there.
 *
 * <p>The {@code outputPackage} and {@code jooqPackage} parameters are optional, as they are for
 * {@code validate}, so the goal runs from the command line without a configured execution block.
 * A run that falls back to the sentinel for {@code jooqPackage} warns, because the catalog it then
 * loads is empty: the store gets its graph and no database facts, which is a poor store to hand a
 * reader.
 */
@Mojo(
    name = "capture",
    defaultPhase = LifecyclePhase.VALIDATE,
    requiresDependencyResolution = ResolutionScope.COMPILE,
    threadSafe = true
)
public class CaptureMojo extends AbstractRewriteMojo {

    /**
     * The user property naming the store to capture into, where it is not the module's own. Read
     * from the session's user properties and deliberately no mojo parameter: a value a pom gives a
     * parameter wins over the command line's, so a project could pin where another program's
     * capture goes. No pom sets a user property.
     */
    static final String STORE_PROPERTY = "graphitron.capture.store";

    @Parameter(defaultValue = "${mojoExecution}", readonly = true)
    MojoExecution mojoExecution;

    /**
     * The store the command line names with {@value #STORE_PROPERTY}, else one under the build
     * directory, like everything else a run produces, and removed by {@code mvn clean}: that one
     * holds this module's one graph, left behind for whoever wants to query the facts behind the
     * build. The store appends a compatibility-stamped subdirectory under this home.
     */
    @Override
    Path resolveStoreDirectory(Path basedir) {
        return namedStore()
            .map(named -> basedir.resolve(named).normalize())
            .orElseGet(() -> buildDirectory(basedir).resolve("graphitron-model").normalize());
    }

    private Optional<String> namedStore() {
        return Optional.ofNullable(session.getUserProperties().getProperty(STORE_PROPERTY))
            .filter(named -> !named.isBlank());
    }

    @Override
    protected boolean packagesRequired() {
        return false;
    }

    @Override
    public void execute() throws MojoExecutionException {
        boolean named = namedStore().isPresent();
        if (named) {
            refuseWhatWouldBeMissed();
        }
        if (jooqPackage == null || jooqPackage.isBlank()) {
            getLog().warn("<jooqPackage> is not configured, so this run captures no database "
                + "facts: the store will hold the graph with no tables, columns or keys behind "
                + "it. Configure <jooqPackage> to capture the catalog too.");
        }
        var ctx = named ? runCapture(GraphitronStore::capturedAmongOthers) : runCapture();
        getLog().info("Captured graph '" + ctx.graphName() + "' into " + ctx.storeDirectory());
    }

    /**
     * Fails where a capture into a named store would record the wrong graph and call it captured.
     * Whoever named the store asks about the project from outside and has no way to see it; a run
     * into the module's own store is its author's, and is left as it is.
     *
     * <p>A module without the plugin has no schema to read. And a goal run from the command line
     * is given the plugin-level {@code <configuration>} alone, so an execution that adds to it says
     * something this run cannot see. Maven has already merged the plugin-level block into each
     * execution's on the model it hands a goal, a parent's part included, so the two are compared
     * whole: an execution adding nothing is equal to it. Naming the execution is the way past.
     */
    private void refuseWhatWouldBeMissed() throws MojoExecutionException {
        String key = pluginDescriptor.getGroupId() + ":" + pluginDescriptor.getArtifactId();
        Plugin plugin = project.getPlugin(key);
        if (plugin == null) {
            throw new MojoExecutionException("graphitron:capture: " + project.getFile()
                + " does not use " + pluginDescriptor.getArtifactId() + ", so it has no graph to capture.");
        }
        if (plugin.getExecutionsAsMap().containsKey(mojoExecution.getExecutionId())) {
            return;
        }
        var unseen = plugin.getExecutions().stream()
            .filter(execution -> !sameConfiguration(execution.getConfiguration(), plugin.getConfiguration()))
            .map(PluginExecution::getId)
            .toList();
        if (!unseen.isEmpty()) {
            throw new MojoExecutionException("graphitron:capture: " + project.getFile()
                + " configures graphitron in an <execution>, which this run does not see. Name the one "
                + "to capture, as in graphitron:capture@" + unseen.getFirst()
                + ". Executions with a configuration of their own: " + String.join(", ", unseen));
        }
    }

    /** Whether two {@code <configuration>} blocks say the same, an absent one saying what an empty one does. */
    private static boolean sameConfiguration(Object one, Object other) {
        return Objects.equals(orEmpty(one), orEmpty(other));
    }

    private static Object orEmpty(Object configuration) {
        return configuration == null ? new Xpp3Dom("configuration") : configuration;
    }
}
