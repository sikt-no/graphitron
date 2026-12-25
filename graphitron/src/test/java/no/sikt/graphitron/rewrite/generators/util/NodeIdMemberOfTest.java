package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.NodeIdEncoderQuery;
import no.sikt.graphitron.emit.NodeIdHelperNames;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The generated {@code NodeIdEncoder.memberOf<Container>} judgement, compiled and run: an id of a
 * member node answers the member's typename, and a malformed id, an id of a node outside the
 * container and a member's id at the wrong key arity are each the client error naming every member.
 */
@UnitTier
class NodeIdMemberOfTest {

    private static final String PACKAGE = "memberof";
    private static final String TABLES = "no.sikt.graphitron.rewrite.test.jooq.public_.Tables";

    private static EmittedCodeHarness harness;
    private static Method encode;
    private static Method memberOf;

    @BeforeAll
    static void compile() throws Exception {
        var nodes = List.of(
            node("Customer", "CUSTOMER", "customer_id", "CUSTOMER_ID"),
            node("Film", "FILM", "film_id", "FILM_ID"),
            node("Staff", "STAFF", "staff_id", "STAFF_ID"));
        var container = new NodeIdEncoderQuery.Container("AddressOccupant", List.of(
            new NodeIdEncoderQuery.Member("Customer", "Customer"),
            new NodeIdEncoderQuery.Member("Staff", "Staff")));
        var units = new HashMap<String, TypeSpec>();
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, List.of(), List.of(container), PACKAGE,
                List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        var encoder = harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME);
        encode = encoder.getMethod("encode", String.class, Object[].class);
        memberOf = encoder.getMethod(NodeIdHelperNames.memberOf("AddressOccupant"), String.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static NodeIdEncoderQuery.Node node(String typeName, String tableField, String column, String javaName) {
        return new NodeIdEncoderQuery.Node(typeName, typeName, TABLES, tableField,
            List.of(new ColumnRef(column, javaName, "java.lang.Integer")));
    }

    private static String id(String typeId, Object... values) throws Exception {
        return (String) encode.invoke(null, typeId, values);
    }

    private static Object judge(String id) throws Throwable {
        try {
            return memberOf.invoke(null, id);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    void anIdOfAMemberAnswersTheMember() throws Throwable {
        assertThat(judge(id("Customer", 1))).isEqualTo("Customer");
        assertThat(judge(id("Staff", 2))).isEqualTo("Staff");
    }

    @Test
    void anIdOfANodeOutsideTheContainerIsTheClientError() {
        assertThatThrownBy(() -> judge(id("Film", 1)))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessageContaining("decodes to type \"Film\", expected an id of one of: Customer, Staff");
    }

    @Test
    void aMalformedIdIsTheClientError() {
        assertThatThrownBy(() -> judge("not an id"))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessageContaining("not a valid id, expected an id of one of: Customer, Staff");
    }

    @Test
    void aMembersIdAtTheWrongArityIsTheClientError() {
        assertThatThrownBy(() -> judge(id("Customer", 1, 2)))
            .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("GraphitronClientException"))
            .hasMessageContaining("not a valid id, expected an id of one of: Customer, Staff");
    }
}
