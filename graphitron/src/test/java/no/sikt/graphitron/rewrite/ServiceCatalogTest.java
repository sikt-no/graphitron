package no.sikt.graphitron.rewrite;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import no.sikt.graphitron.model.config.RunContext;

/**
 * Unit coverage for {@link ServiceCatalog#reflectTableMethod}'s {@code @condition} binding and the
 * binding inference it shares. Exercises the reflection path in isolation with synthetic
 * {@link TestConditionStub} methods; the classifier does not read {@code BuildContext.schema} or
 * {@code BuildContext.catalog}, so both may be {@code null} here.
 */
@UnitTier
class ServiceCatalogTest {

    private static ServiceCatalog newCatalog() {
        return new ServiceCatalog(new BuildContext(null, null, stubRunContext()));
    }

    /**
     * Minimal {@link RunContext} for unit-tier classifier tests that don't need real schema
     * inputs or output paths. The 6-arg overload defaults {@code classpathRoots} to the empty
     * list and {@code codegenLoader} to the current thread's context classloader; in a JUnit
     * JVM that's the system classloader, the same loader bare {@code Class.forName(name)}
     * resolves through.
     */
    private static RunContext stubRunContext() {
        return new RunContext(
            java.util.List.of(),
            java.nio.file.Path.of("."), "ServiceCatalogTest",
            java.nio.file.Path.of("."),
            "unused",
            "unused");
    }

    /** Test-side shorthand: wrap a raw Java-target → GraphQL-arg map as an {@link ArgBindingMap}. */
    private static ArgBindingMap bindings(Map<String, String> map) {
        var byJavaName = new java.util.LinkedHashMap<String, PathExpr>();
        map.forEach((k, v) -> byJavaName.put(k, PathExpr.head(v)));
        return new ArgBindingMap(byJavaName, java.util.Set.copyOf(map.keySet()));
    }

    @Test
    void reflectTableMethod_overrideTargetingTableSlot_rejected() {
        // An override that points the Java target at the Table<?> parameter is rejected; the
        // Table<?> slot is reserved.
        var argByJavaName = bindings(Map.of("table", "input"));
        var result = newCatalog().reflectTableMethod(
            "no.sikt.graphitron.rewrite.TestConditionStub", "argCondition", argByJavaName, Set.of());

        assertThat(result.failed()).isTrue();
        assertThat(result.rejection().message())
            .contains("argMapping entry 'table: input'")
            .contains("Table<?>");
    }
}
