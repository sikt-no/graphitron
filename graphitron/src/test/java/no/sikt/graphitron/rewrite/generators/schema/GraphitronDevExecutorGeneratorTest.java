package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.ContextArgumentClassifier;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.ResolvedContextArg;
import no.sikt.graphitron.emit.SessionIdentityRows;
import no.sikt.graphitron.rewrite.session.SessionIdentityFixtures;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit-tier tests for {@link GraphitronDevExecutorGenerator}: the JDK-only {@code execute}
 * signature (the reflection boundary the dev-loop host pins), the contextArgs-helper emission
 * rule, and the nested single-connection {@code DataSource} shape.
 * Structural {@code MethodSpec}/{@code TypeSpec} assertions only; code-string assertions on
 * generated method bodies are banned at every tier (development-principles.adoc,
 * review-enforced), so body behaviour is pinned where it runs instead:
 *
 * <ul>
 *   <li>ROLLBACK_ONLY engine wiring, the observable-write/no-trace mutation, variables binding,
 *       the fail-loud missing-session arm, and verbatim mount errors:
 *       {@code DevExecuteExecutionTest} (execution tier, real Postgres).</li>
 *   <li>The deferred observe-then-discard transaction topology:
 *       {@code GraphitronTransactionProviderGeneratorTest} (compiled and driven).</li>
 *   <li>Alphabetical contextArgument binding: the executor's call into the facade's typed
 *       {@code newOwnedExecutionInput} is type-checked by the L5 compile gate over the
 *       sakila-example schemas (mis-ordering fails that compile only because the bound types
 *       are distinct); signature stability is pinned by the sibling
 *       {@code GraphitronDevExecutorGeneratorPipelineTest}.</li>
 *   <li>The no-sessionState arm (a null session accepted, leasing the connection as is):
 *       compiled by the same L5 gate via sakila-example's multischema variant, which configures
 *       no {@code <sessionState>}.</li>
 * </ul>
 *
 * <p>Schemas with contextArguments are hand-built through the canonical record constructor (a
 * {@link ContextArgumentClassifier.Classification} injected directly) so signature stability under
 * declared contextArguments is testable without the classifier.
 */
@UnitTier
class GraphitronDevExecutorGeneratorTest {

    private static GraphitronSchema emptySchema() {
        return new GraphitronSchema(Map.of(), Map.of());
    }

    private static GraphitronSchema schemaWithContextArgs(ResolvedContextArg... args) {
        var resolved = new LinkedHashMap<String, ResolvedContextArg>();
        for (var arg : args) {
            resolved.put(arg.name(), arg);
        }
        return new GraphitronSchema(Map.of(), Map.of(), Map.of(), Map.of(), List.of(),
            new ContextArgumentClassifier.Classification(resolved), List.of(), Map.of(),
            null, null, null, null, null);
    }

    private static TypeSpec generate(GraphitronSchema schema, SessionIdentityRows identity) {
        return GraphitronDevExecutorGenerator.generate(schema, "com.example", identity, false).get(0);
    }

    private static MethodSpec executeMethod(TypeSpec spec) {
        return spec.methodSpecs().stream()
            .filter(m -> m.name().equals("execute"))
            .findFirst()
            .orElseThrow();
    }

    @Test
    void generate_returnsExactlyOneClassNamedGraphitronDevExecutor() {
        var result = GraphitronDevExecutorGenerator.generate(
            emptySchema(), "com.example", SessionIdentityRows.empty(), false);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).name()).isEqualTo("GraphitronDevExecutor");
        assertThat(result.get(0).modifiers()).contains(Modifier.PUBLIC, Modifier.FINAL);
    }

    @Test
    void execute_hasTheJdkOnlyReflectionBoundarySignature() {
        // The load-bearing property: one public static method, parameter and return types
        // all JDK, so the host reflects it without sharing jOOQ or graphql-java types.
        var execute = executeMethod(generate(emptySchema(), SessionIdentityRows.empty()));
        assertThat(execute.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(execute.returnType().toString()).isEqualTo("java.util.Map<java.lang.String, java.lang.Object>");
        assertThat(execute.parameters()).extracting(p -> p.name())
            .containsExactly("connection", "dialect", "query", "variables", "session", "contextArgs");
        assertThat(execute.parameters()).extracting(p -> p.type().toString())
            .containsExactly(
                "java.sql.Connection",
                "java.lang.String",
                "java.lang.String",
                "java.util.Map<java.lang.String, java.lang.Object>",
                "java.util.function.Function<javax.sql.DataSource, java.lang.Object>",
                "java.util.Map<java.lang.String, java.lang.Object>");
        assertThat(execute.exceptions()).extracting(Object::toString).contains("java.lang.Exception");
    }

    @Test
    void executeSignature_isIdenticalRegardlessOfContextArguments() {
        // The contextArgument binding is absorbed into the body; the host reflects one fixed shape
        // for a schema that mounts no identity. Compare the two extremes structurally: same
        // parameter names and types either way.
        var plain = executeMethod(generate(emptySchema(), SessionIdentityRows.empty()));
        var loaded = executeMethod(generate(
            schemaWithContextArgs(
                new ResolvedContextArg("claims", ClassName.get(String.class), List.of()),
                new ResolvedContextArg("fnr", ClassName.get(Long.class), List.of()),
                new ResolvedContextArg("userId", ClassName.get(String.class), List.of())),
            SessionIdentityRows.empty()));
        assertThat(loaded.parameters()).extracting(p -> p.name())
            .isEqualTo(plain.parameters().stream().map(p -> p.name()).toList());
        assertThat(loaded.parameters()).extracting(p -> p.type().toString())
            .isEqualTo(plain.parameters().stream().map(p -> p.type().toString()).toList());
        assertThat(loaded.returnType()).isEqualTo(plain.returnType());
    }

    @Test
    void aSchemaSupplyingIdentity_takesTheSameJdkOnlySignature() {
        // The session parameter no longer forks: in every build it is a function from the
        // single-connection DataSource to the generated ConnectionSource the dev host builds from
        // <devDatabase><session>, typed Object so the boundary stays JDK-only. The method may throw,
        // since the callbacks' own exceptions propagate verbatim.
        var plain = executeMethod(generate(emptySchema(), SessionIdentityRows.empty()));
        var identity = executeMethod(generate(emptySchema(), SessionIdentityFixtures.handleLess()));
        assertThat(identity.parameters()).extracting(p -> p.name())
            .isEqualTo(plain.parameters().stream().map(p -> p.name()).toList());
        assertThat(identity.parameters()).extracting(p -> p.type().toString())
            .isEqualTo(plain.parameters().stream().map(p -> p.type().toString()).toList());
        assertThat(identity.parameters().get(4).type().toString()).isEqualTo("java.util.function.Function<javax.sql.DataSource, java.lang.Object>");
        assertThat(identity.exceptions()).extracting(Object::toString).contains("java.lang.Exception");
        assertThat(identity.returnType().toString()).isEqualTo("java.util.Map<java.lang.String, java.lang.Object>");
    }

    @Test
    void contextArgHelper_emittedOnlyWhenTheSchemaDeclaresContextArguments() {
        var without = generate(emptySchema(), SessionIdentityRows.empty());
        assertThat(without.methodSpecs()).extracting(m -> m.name())
            .doesNotContain("requiredContextArg");

        var with = generate(
            schemaWithContextArgs(new ResolvedContextArg("userId", ClassName.get(String.class), List.of())),
            SessionIdentityRows.empty());
        assertThat(with.methodSpecs()).extracting(m -> m.name())
            .contains("requiredContextArg");
    }

    @Test
    void nestedSingleConnectionDataSource_wrapsTheHostConnection() {
        var spec = generate(emptySchema(), SessionIdentityRows.empty());
        var wrapper = spec.typeSpecs().stream()
            .filter(t -> t.name().equals("SingleConnectionDataSource"))
            .findFirst()
            .orElseThrow();
        assertThat(wrapper.modifiers()).contains(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL);
        assertThat(wrapper.superinterfaces()).extracting(Object::toString)
            .containsExactly("javax.sql.DataSource");
    }
}
