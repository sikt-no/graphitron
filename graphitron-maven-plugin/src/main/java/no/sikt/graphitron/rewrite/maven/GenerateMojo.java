package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.run.RunInputs;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import org.apache.maven.model.Resource;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Runs the rewrite code-generation pipeline and writes generated Java sources.
 * Invoke as {@code mvn graphitron:generate}.
 *
 * <p>Where nothing it reads has changed since the last run, and what that run wrote is as it left
 * it, the goal shows the last run's warnings and does nothing more; see {@link LastRun}.
 */
@Mojo(
    name = "generate",
    defaultPhase = LifecyclePhase.GENERATE_SOURCES,
    requiresDependencyResolution = ResolutionScope.COMPILE,
    threadSafe = true
)
public class GenerateMojo extends AbstractRewriteMojo {

    @Override
    protected boolean packagesRequired() {
        return true;
    }

    /**
     * Generates even where nothing has changed since the last run. For a consumer whose jOOQ classes
     * or scalars read something else while they load, which Graphitron cannot see change.
     */
    @Parameter(property = "graphitron.generate.force", defaultValue = "false")
    boolean force;

    @Override
    public void execute() throws MojoExecutionException {
        checkDependencyFloor();
        var now = new RunInputs[1];
        var record = new Path[1];
        var ctx = runGenerator(
            context -> {
                // Stamped before the run, so a file edited while it runs reads as changed next time.
                now[0] = RunInputs.of(context, pluginJars());
                record[0] = buildDirectory(context.basedir()).resolve("graphitron-generate")
                    .resolve(context.outputPackage());
                return upToDate(context, now[0], record[0]);
            },
            generator -> LastRun.of(now[0], generator.generate()).write(record[0]));
        project.addCompileSourceRoot(ctx.outputDirectory().toString());
        var resource = new Resource();
        resource.setDirectory(ctx.outputResourcesDirectory().toString());
        project.addResource(resource);
    }

    /**
     * Whether the last run stands: its warnings are shown again where it does, and its record is
     * removed where it does not.
     *
     * @param record where this execution keeps its record: one per package generated into
     */
    private boolean upToDate(RunContext ctx, RunInputs now, Path record) {
        var last = LastRun.read(record);
        if (last.isPresent()) {
            var why = force ? Optional.of("graphitron.generate.force is set")
                : last.get().outdatedBy(now, ctx.outputDirectory(), ctx.outputPackage());
            if (why.isEmpty()) {
                GraphQLRewriteGenerator.logWarnings(last.get().warnings());
                getLog().info("Nothing has changed since the last run: the generated code is up to date");
                return true;
            }
            getLog().info("Generating again: " + why.get());
        }
        LastRun.forget(record);
        return false;
    }
}
