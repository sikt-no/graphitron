package no.sikt.graphitron.model;

import graphql.language.StringValue;
import graphql.schema.GraphQLAppliedDirective;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLTypeUtil;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each side of a voucher publishes, read off the schemas capture hands back. The issuing subgraph of
 * {@code scenarios/voucher-issue} publishes its type as written with one more field, the voucher field
 * Graphitron mints, nullable and kept from clients by {@code @inaccessible}, and no key for it; the schema
 * as written has no voucher field, nobody having written one. The accepting subgraph of
 * {@code scenarios/voucher-accept-subgraph} publishes its voucher field {@code @external} beside
 * {@code @inaccessible}, and every field its type marker guards outside its key
 * {@code @requires(fields: "internalGraphitronVoucher")}, which is how a router hands it the voucher.
 */
class VoucherPublishedShapeTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static GraphQLSchema issuing;
    private static GraphQLSchema written;
    private static GraphQLSchema accepting;

    @BeforeAll
    static void read() {
        FACTS.read("scenarios/voucher-issue", graph -> {
            issuing = ((SchemaAssembly.Assembled) graph.schema().synthesised().orElseThrow()).schema();
            written = ((SchemaAssembly.Assembled) graph.schema().written().assembly()).schema();
            return null;
        });
        FACTS.read("scenarios/voucher-accept-subgraph", graph -> {
            accepting = ((SchemaAssembly.Assembled) graph.schema().synthesised().orElseThrow()).schema();
            return null;
        });
    }

    @Test
    @DisplayName("the issuing type publishes its fields as written and the minted voucher after them")
    void theFieldsAndTheVoucher() {
        var emittedType = (GraphQLObjectType) issuing.getType("FilmRef");
        assertThat(emittedType.getFieldDefinitions()).extracting(GraphQLFieldDefinition::getName)
            .containsExactly("filmId", "title", "internalGraphitronVoucher");
        var writtenType = (GraphQLObjectType) written.getType("FilmRef");
        assertThat(writtenType.getFieldDefinitions()).extracting(GraphQLFieldDefinition::getName)
            .containsExactly("filmId", "title");
    }

    @Test
    @DisplayName("the voucher is a nullable String, as on the accepting side, so a row it cannot sign keeps its place")
    void theVoucherIsNullable() {
        var type = (GraphQLObjectType) issuing.getType("FilmRef");
        assertThat(GraphQLTypeUtil.simplePrint(type.getFieldDefinition("internalGraphitronVoucher").getType()))
            .isEqualTo("String");
    }

    @Test
    @DisplayName("the issuing voucher is kept from clients and keys nothing")
    void theIssuingVoucherKeysNothing() {
        var type = (GraphQLObjectType) issuing.getType("FilmRef");
        assertThat(type.getFieldDefinition("internalGraphitronVoucher").getAppliedDirectives("inaccessible")).hasSize(1);
        assertThat(type.getAppliedDirectives("key")).isEmpty();
    }

    @Test
    @DisplayName("the accepting voucher is external and not inaccessible, which composition refuses on it, and each guarded field outside the key requires it")
    void theAcceptingTransport() {
        var type = (GraphQLObjectType) accepting.getType("VgsResultat");
        var voucher = type.getFieldDefinition("internalGraphitronVoucher");
        assertThat(voucher.getAppliedDirectives("inaccessible")).isEmpty();
        assertThat(voucher.getAppliedDirectives("external")).hasSize(1);
        assertThat(type.getFieldDefinition("id").getAppliedDirectives("requires")).isEmpty();
        for (var field : new String[] {"eierId", "grade", "details", "servicedDetails"}) {
            var requires = type.getFieldDefinition(field).getAppliedDirectives("requires");
            assertThat(requires).as(field).hasSize(1);
            assertThat(fields(requires.getFirst())).as(field).isEqualTo("internalGraphitronVoucher");
        }
        assertThat(type.getAppliedDirectives("key")).hasSize(1);
    }

    // Federation's FieldSet is no scalar graphql-java coerces, so it arrives as its literal.
    private static String fields(GraphQLAppliedDirective directive) {
        StringValue fields = directive.getArgument("fields").getValue();
        return fields.getValue();
    }
}
