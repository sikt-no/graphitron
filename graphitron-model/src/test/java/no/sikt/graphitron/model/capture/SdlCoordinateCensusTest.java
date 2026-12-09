package no.sikt.graphitron.model.capture;

import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldsContainer;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.ScalarInfo;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHQL_ARGUMENT_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ENUM_VALUE_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_TYPE_ELEMENT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The coordinate census against graphql-java's own composition, which is what makes capture's
 * merge trustworthy rather than merely present.
 *
 * <p>Capture merges a type's declaration sites itself: the base definition, then each extension in
 * document order, first-wins on a coordinate two sites declare. graphql-java does the same merge
 * during assembly, from the same registry, and the two are independent implementations of one
 * specification rule. The obvious way to remove the risk of them disagreeing is to delete ours and
 * transcribe the assembled schema instead, and that is the wrong trade: the assembled schema does
 * not exist on the schemas an author is halfway through writing, and a census that vanishes with it
 * takes the editor's answers along. So both stand, and this is the anchor that holds them together:
 * wherever a document assembles, the coordinates capture claimed are exactly the coordinates
 * graphql-java composed.
 *
 * <p>Equality, not containment, and in both directions: a coordinate capture invents is a phantom
 * every relation hanging off it inherits, and a coordinate capture drops is a fact the store cannot
 * be asked about at all. Two populations are carved out of the comparison and each is carved out in
 * the open. Introspection is filtered on the assembled side, the {@code __} prefix being
 * graphql-java's own marker: those types are the engine's contribution to an executable schema, no
 * source declares them, and the census is of what sources declare. The specified scalars are left
 * out of the type grain on both sides: the registry hands all five over and capture transcribes
 * them, which the extension-merge-order scenario claims, while assembly keeps only the ones something
 * references, so the two censuses genuinely differ there and nothing is merged into a scalar.
 *
 * <p>Read over the extension-merge-order scenario, every merge shape the rule has written out of
 * document order, whose merge ordinals the scenario claims by value; the census compares the graph's
 * coordinates with the schema the same capture assembled, so it reads that one graph and no other.
 */
class SdlCoordinateCensusTest {

    private static final String MERGED = "scenarios/extension-merge-order";

    private static final String INTROSPECTION_PREFIX = "__";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    @DisplayName("the type coordinates are the assembled schema's declared types")
    void typeCoordinatesMatchTheAssembledSchema() {
        compare((handle, schema) -> {
            assertThat(declared(typeCoordinates(handle)))
                .as("capture's merge against graphql-java's, at the type grain")
                .isEqualTo(declared(assembledTypes(schema)));
            assertThat(assembledTypes(schema))
                .as("assembly keeps the specified scalars something references, which is why the "
                    + "type grain leaves them out; the scenario claims capture holds all five")
                .doesNotContain("Float", "ID");
            return null;
        });
    }

    @Test
    @DisplayName("the field coordinates are the assembled schema's effective fields")
    void fieldCoordinatesMatchTheAssembledSchema() {
        compare((handle, schema) -> {
            assertThat(fieldCoordinates(handle))
                .as("capture's merge against graphql-java's, at the field grain: a base body and "
                    + "three extensions of one type contribute one field set")
                .isEqualTo(assembledFields(schema));
            return null;
        });
    }

    /**
     * The argument grain, which is a genuine arm rather than a corollary of the field one: capture
     * numbers a field's arguments as it claims the field, across the declaration sites, so a base
     * field's arguments and an extension field's arguments arrive from different sites and the grain
     * has its own way to disagree with the composed set.
     *
     * <p>Output-field arguments only, on both sides. Input-object fields take none, and a directive
     * definition's arguments are a different relation with a different key.
     */
    @Test
    @DisplayName("the argument coordinates are the assembled schema's effective field arguments")
    void argumentCoordinatesMatchTheAssembledSchema() {
        compare((handle, schema) -> {
            assertThat(argumentCoordinates(handle))
                .as("capture's merge against graphql-java's, at the argument grain: a base field's "
                    + "arguments and an extension field's belong to one type")
                .isEqualTo(assembledArguments(schema));
            return null;
        });
    }

    @Test
    @DisplayName("the enum value coordinates are the assembled schema's effective values")
    void enumValueCoordinatesMatchTheAssembledSchema() {
        compare((handle, schema) -> {
            assertThat(enumValueCoordinates(handle))
                .as("capture's merge against graphql-java's, at the enum value grain")
                .isEqualTo(assembledEnumValues(schema));
            return null;
        });
    }

    /** The scenario's graph and the schema its capture assembled, compared by {@code body}. */
    private static void compare(BiFunction<StoreHandle, GraphQLSchema, Void> body) {
        FACTS.read(MERGED, graph -> {
            var assembly = graph.schema().written().assembly();
            assertThat(assembly)
                .as("the scenario has to assemble for this anchor to say anything")
                .isInstanceOf(SchemaAssembly.Assembled.class);
            return body.apply(graph.handle(), ((SchemaAssembly.Assembled) assembly).schema());
        });
    }

    // ===== The store side =====

    private static Set<String> typeCoordinates(StoreHandle handle) {
        return new LinkedHashSet<>(handle.dsl().select(GRAPHQL_TYPE_ELEMENT.TYPE_NAME)
            .from(GRAPHQL_TYPE_ELEMENT)
            .where(GRAPHQL_TYPE_ELEMENT.GRAPH_NAME.eq(handle.graphName()))
            .orderBy(GRAPHQL_TYPE_ELEMENT.TYPE_NAME)
            .fetch(0, String.class));
    }

    private static Set<String> fieldCoordinates(StoreHandle handle) {
        return new LinkedHashSet<>(handle.dsl().select(GRAPHQL_FIELD_ELEMENT.TYPE_NAME,
                GRAPHQL_FIELD_ELEMENT.FIELD_NAME)
            .from(GRAPHQL_FIELD_ELEMENT)
            .where(GRAPHQL_FIELD_ELEMENT.GRAPH_NAME.eq(handle.graphName()))
            .orderBy(GRAPHQL_FIELD_ELEMENT.TYPE_NAME, GRAPHQL_FIELD_ELEMENT.FIELD_NAME)
            .fetch(r -> r.value1() + "." + r.value2()));
    }

    private static Set<String> argumentCoordinates(StoreHandle handle) {
        return new LinkedHashSet<>(handle.dsl().select(GRAPHQL_ARGUMENT_ELEMENT.TYPE_NAME,
                GRAPHQL_ARGUMENT_ELEMENT.FIELD_NAME, GRAPHQL_ARGUMENT_ELEMENT.ARGUMENT_NAME)
            .from(GRAPHQL_ARGUMENT_ELEMENT)
            .where(GRAPHQL_ARGUMENT_ELEMENT.GRAPH_NAME.eq(handle.graphName()))
            .orderBy(GRAPHQL_ARGUMENT_ELEMENT.TYPE_NAME, GRAPHQL_ARGUMENT_ELEMENT.FIELD_NAME,
                GRAPHQL_ARGUMENT_ELEMENT.ARGUMENT_NAME)
            .fetch(r -> r.value1() + "." + r.value2() + "(" + r.value3() + ":)"));
    }

    private static Set<String> enumValueCoordinates(StoreHandle handle) {
        return new LinkedHashSet<>(handle.dsl().select(GRAPHQL_ENUM_VALUE_ELEMENT.TYPE_NAME,
                GRAPHQL_ENUM_VALUE_ELEMENT.VALUE_NAME)
            .from(GRAPHQL_ENUM_VALUE_ELEMENT)
            .where(GRAPHQL_ENUM_VALUE_ELEMENT.GRAPH_NAME.eq(handle.graphName()))
            .orderBy(GRAPHQL_ENUM_VALUE_ELEMENT.TYPE_NAME, GRAPHQL_ENUM_VALUE_ELEMENT.VALUE_NAME)
            .fetch(r -> r.value1() + "." + r.value2()));
    }

    /** The census with the specified scalars removed, which is the population the merge shapes. */
    private static Set<String> declared(Set<String> names) {
        return names.stream().filter(name -> !ScalarInfo.isGraphqlSpecifiedScalar(name))
            .collect(Collectors.toCollection(TreeSet::new));
    }

    // ===== The assembled side =====

    private static Set<String> assembledTypes(GraphQLSchema schema) {
        return authored(schema).map(GraphQLNamedType::getName)
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> assembledFields(GraphQLSchema schema) {
        var names = new TreeSet<String>();
        authored(schema).forEach(type -> {
            switch (type) {
                case GraphQLFieldsContainer container -> container.getFieldDefinitions()
                    .forEach(field -> names.add(type.getName() + "." + field.getName()));
                case GraphQLInputObjectType input -> input.getFieldDefinitions()
                    .forEach(field -> names.add(type.getName() + "." + field.getName()));
                default -> { }
            }
        });
        return names;
    }

    /** Output-field arguments only, the population {@code graphql_argument_element} holds. */
    private static Set<String> assembledArguments(GraphQLSchema schema) {
        var names = new TreeSet<String>();
        authored(schema).forEach(type -> {
            if (type instanceof GraphQLFieldsContainer container) {
                container.getFieldDefinitions().forEach(field -> field.getArguments()
                    .forEach(argument -> names.add(
                        type.getName() + "." + field.getName() + "(" + argument.getName() + ":)")));
            }
        });
        return names;
    }

    private static Set<String> assembledEnumValues(GraphQLSchema schema) {
        var names = new TreeSet<String>();
        authored(schema).forEach(type -> {
            if (type instanceof GraphQLEnumType enumType) {
                enumType.getValues().forEach(value -> names.add(type.getName() + "." + value.getName()));
            }
        });
        return names;
    }

    private static Stream<GraphQLNamedType> authored(GraphQLSchema schema) {
        return schema.getAllTypesAsList().stream()
            .filter(type -> !type.getName().startsWith(INTROSPECTION_PREFIX));
    }
}
