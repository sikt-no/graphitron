package no.sikt.graphitron.rewrite;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.emit.ProjectionEmitter;
import no.sikt.graphitron.emit.ProjectionQuery;

import java.util.List;

/**
 * Test-side shorthand for the projection units a run writes for a schema: a store captured over
 * {@code sdl} against the test catalog, its units read ({@link ProjectionQuery#read}) and emitted as the generator emits them
 * ({@link ProjectionEmitter#emitEvery}).
 */
public final class ProjectionRenderTestSupport {

    private ProjectionRenderTestSupport() {}

    /** Every projection unit a run over {@code sdl} writes into {@code outputPackage}. */
    public static List<TypeSpec> renderProjections(String sdl, String outputPackage) {
        return TestSchemaHelper.withStoreOver(sdl, TestConfiguration.testContext(),
            store -> List.copyOf(ProjectionEmitter.emitEvery(
            ProjectionQuery.read(store), ProjectionQuery.reaches(store), outputPackage).values()));
    }
}
