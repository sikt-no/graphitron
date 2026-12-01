package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The id of a node another subgraph owns, from {@link NodeIdEncoderQuery#readForeign} over the
 * {@code scenarios/node-id-foreign-type} fact document to the generated
 * {@code encodeForeign<typeId>} helper, compiled and run. The helper is a typed wrapper over the
 * encoder's own {@code encode}, so the id it hands out is the one the owning subgraph issues: checked
 * against the {@code encodeFilm} a graph declaring Film as a node over film generates
 * ({@code scenarios/node-id-instruction-bases}), both in one encoder.
 */
@PipelineTier
class NodeIdForeignEncodeTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "nodeforeign";
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);

    private static List<NodeIdEncoderQuery.Foreign> foreign;
    private static EmittedCodeHarness harness;
    private static Class<?> encoder;

    @BeforeAll
    static void compile() throws Exception {
        foreign = FACTS.read("scenarios/node-id-foreign-type", graph -> NodeIdEncoderQuery.readForeign(graph.handle()));
        var nodes = FACTS.read("scenarios/node-id-instruction-bases", graph -> NodeIdEncoderQuery.read(graph.handle()));
        var units = new HashMap<String, TypeSpec>();
        var shapes = FACTS.read("scenarios/node-id-foreign-type", graph -> NodeIdEncoderQuery.readForeignShapes(graph.handle()));
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(nodes, shapes, PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        encoder = harness.load(ENCODER.reflectionName());
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Method helper(String name) {
        return Arrays.stream(encoder.getMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void eachFieldDrawsARowWithTheOwnersTypeIdAndItsColumnsInKeyOrder() {
        assertThat(foreign).extracting(NodeIdEncoderQuery.Foreign::coordinate)
            .containsExactly("Inventory.filmId", "Inventory.filmOfOwner", "Inventory.storeFilmId");
        var storeFilm = foreign.get(2);
        assertThat(storeFilm.typeId()).isEqualTo("20017");
        assertThat(storeFilm.keyColumns()).extracting(ColumnRef::sqlName).containsExactly("store_id", "film_id");
    }

    @Test
    void theEncoderDrawsOneHelperPerTypeIdAndKeyShape() {
        var shapes = FACTS.read("scenarios/node-id-foreign-type", graph -> NodeIdEncoderQuery.readForeignShapes(graph.handle()));
        assertThat(shapes).extracting(NodeIdEncoderQuery.ForeignShape::typeId).containsExactly("20017", "F", "Film");
        assertThat(shapes.getFirst().bindingTypes()).containsExactly("java.lang.Integer", "java.lang.Integer");
    }

    @Test
    void theForeignIdIsTheIdTheOwnersNodeEncodesToOverTheSameKey() throws Exception {
        var local = helper(NodeIdHelperNames.encode("Film"));
        var owned = helper(NodeIdHelperNames.encodeForeign("Film"));
        assertThat(owned.invoke(null, 7)).isEqualTo(local.invoke(null, 7)).isNotNull();
    }

    @Test
    void aCompositeKeyEncodesInTheOrderWrittenAndANullValueIsNoId() throws Exception {
        var storeFilm = helper(NodeIdHelperNames.encodeForeign("20017"));
        var encode = encoder.getMethod("encode", String.class, Object[].class);
        assertThat(storeFilm.invoke(null, 2, 7)).isEqualTo(encode.invoke(null, "20017", new Object[] {2, 7}));
        assertThat(storeFilm.invoke(null, 2, null)).isNull();
    }

    @Test
    void aTypeIdIsSpeltAsAnIdentifierThatNoOtherTypeIdOrNodeHelperShares() {
        assertThat(NodeIdHelperNames.encodeForeign("a-b")).isEqualTo("encodeForeign$a$2d$b");
        assertThat(NodeIdHelperNames.encodeForeign("a_b")).isNotEqualTo(NodeIdHelperNames.encodeForeign("a-b"));
        assertThat(NodeIdHelperNames.encodeForeign("Film")).isNotEqualTo(NodeIdHelperNames.encode("ForeignFilm"));
    }
}
