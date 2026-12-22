package no.sikt.graphitron.emit;

import graphql.GraphQLContext;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.EnumTypeGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An enum's schema class rendered from the emitted schema and the store's runtime names, compiled
 * and run: the values serialize by their runtime names, and a string no value is bound by reads as null.
 */
@PipelineTier
class EnumTypeExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "enumrun";

    private static GraphQLSchema emitted;
    private static EmittedCodeHarness harness;
    private static Class<?> generated;

    @BeforeAll
    static void compile() throws Exception {
        record Read(GraphQLSchema emitted, EnumRuntimeNameQuery.Names runtimeNames) {}
        var read = FACTS.read("scenarios/enum-runtime-name", graph -> new Read(
            ((SchemaAssembly.Assembled) graph.schema().synthesised().orElseThrow()).schema(),
            EnumRuntimeNameQuery.read(graph.handle()).get("TextRating")));
        emitted = read.emitted();
        var name = PACKAGE + ".schema.TextRatingType";
        harness = EmittedCodeHarness.compileStrictly(Map.of(name,
            EnumTypeGenerator.generateFor("TextRating", emitted, read.runtimeNames(), PACKAGE)));
        generated = harness.load(name);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    void aStoredStringSerializesAsTheFirstValueBoundByIt() throws Exception {
        var type = type();
        assertThat(type.serialize("G", GraphQLContext.getDefault(), Locale.ROOT)).isEqualTo("G");
        assertThat(type.serialize("PG-13", GraphQLContext.getDefault(), Locale.ROOT)).isEqualTo("PG_13");
    }

    @Test
    void aValueSentIsHandedOnAsItsRuntimeName() throws Exception {
        assertThat(type().parseValue("PG_THIRTEEN", GraphQLContext.getDefault(), Locale.ROOT)).isEqualTo("PG-13");
    }

    @Test
    void aValueCarriesItsDeprecation() throws Exception {
        assertThat(type().getValue("PG_THIRTEEN").getDeprecationReason()).isEqualTo("PG_13 replaces it");
        assertThat(type().getValue("PG_13").isDeprecated()).isFalse();
    }

    @Test
    void aStringNoValueIsBoundByReadsAsNull() throws Exception {
        assertThat(knownOrNull("PG-13")).isEqualTo("PG-13");
        assertThat(knownOrNull("PG_13")).as("a value's name is not the string it is bound by").isNull();
        assertThat(knownOrNull("UNRATED")).isNull();
    }

    @Test
    void aValueTheStoreNamesNoRuntimeNameForFailsTheRun() {
        assertThatThrownBy(() -> EnumTypeGenerator.generateFor("TextRating", emitted, names(Map.of("G", "G")), PACKAGE))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("TextRating.PG_13");
    }

    @Test
    void aTypeTheEmittedSchemaLacksFailsTheRun() {
        assertThatThrownBy(() -> EnumTypeGenerator.generateFor("Absent", emitted, names(Map.of()), PACKAGE))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("no type of that name");
    }

    @Test
    void anEnumFederationBringsInBindsEachValueByItsOwnName() throws Exception {
        record Read(GraphQLSchema emitted, EnumRuntimeNameQuery.Names runtimeNames) {}
        var read = FACTS.read("undecided/federation-vocabulary", graph -> new Read(
            ((SchemaAssembly.Assembled) graph.schema().synthesised().orElseThrow()).schema(),
            EnumRuntimeNameQuery.read(graph.handle()).get("link__Purpose")));
        var name = PACKAGE + ".schema.link__PurposeType";
        try (var compiled = EmittedCodeHarness.compileStrictly(Map.of(name,
                EnumTypeGenerator.generateFor("link__Purpose", read.emitted(), read.runtimeNames(), PACKAGE)))) {
            var type = (GraphQLEnumType) compiled.load(name).getMethod("type").invoke(null);
            assertThat(type.serialize("SECURITY", GraphQLContext.getDefault(), Locale.ROOT)).isEqualTo("SECURITY");
        }
    }

    private static EnumRuntimeNameQuery.Names names(Map<String, String> byValue) {
        return new EnumRuntimeNameQuery.Names(byValue, false);
    }

    private static GraphQLEnumType type() throws Exception {
        return (GraphQLEnumType) generated.getMethod("type").invoke(null);
    }

    private static Object knownOrNull(String value) throws Exception {
        return generated.getMethod("knownOrNull", Object.class, String.class).invoke(null, value, "Film.textRating");
    }
}
