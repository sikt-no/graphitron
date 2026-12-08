package no.sikt.graphitron.rewrite;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Input records over a custom scalar whose {@code Coercing} produces an array or a
 * parameterized list: the emitted component keeps the scalar's full Java type
 * ({@code String[]}, {@code List<String>}) rather than narrowing it. The list case is a
 * non-list SDL field whose component is nonetheless a {@code List}, so it also pins that the
 * component type comes from the scalar, not from SDL list-ness. The {@code fromMap} cases compile
 * the emitted classes with {@link EmittedCodeHarness} and drive them, so the read is pinned by
 * behaviour rather than by the emitted body's text. The three inputs share one schema, rendered and
 * compiled once for the class; the component types are read off the compiled accessors.
 */
@PipelineTier
class CollectionScalarInputRecordPipelineTest {

    private static final String SDL = """
        scalar Tags @scalarType(scalar: "no.sikt.graphitron.rewrite.scalarfixture.ScalarConstants.TAGS")
        scalar TagList @scalarType(scalar: "no.sikt.graphitron.rewrite.scalarfixture.ScalarConstants.TAG_LIST")
        input ArrayHolderFilter { tags: Tags }
        input TagListFilter { tags: TagList }
        input TagsBatch { tags: [Tags] }
        type Query {
            byArray(in: ArrayHolderFilter): String
            byList(in: TagListFilter): String
            byBatch(in: TagsBatch): String
        }
        """;

    private static EmittedCodeHarness harness;

    @BeforeAll
    static void compileTheInputRecords() {
        var bundle = TestSchemaHelper.walkBundle(SDL);
        var units = new LinkedHashMap<String, TypeSpec>();
        for (TypeSpec spec : InputRecordRenderTestSupport.renderInputRecords(SDL, bundle.model(), DEFAULT_OUTPUT_PACKAGE)) {
            units.put(DEFAULT_OUTPUT_PACKAGE + ".inputs." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
    }

    @AfterAll
    static void close() throws Exception {
        harness.close();
    }

    @Test
    void arrayScalarComponent_isStringArray() throws Exception {
        assertThat(accessorType("ArrayHolderFilter")).isEqualTo(String[].class);
    }

    @Test
    void listScalarComponent_isListOfString() throws Exception {
        var type = (ParameterizedType) accessorType("TagListFilter");
        assertThat(type.getRawType()).isEqualTo(List.class);
        assertThat(type.getActualTypeArguments()).containsExactly(String.class);
    }

    @Test
    void sdlListOfArrayScalar_isListOfStringArray() throws Exception {
        var type = (ParameterizedType) accessorType("TagsBatch");
        assertThat(type.getRawType()).isEqualTo(List.class);
        assertThat(type.getActualTypeArguments()).containsExactly(String[].class);
    }

    /**
     * A non-list SDL field whose scalar coerces to {@code List<String>} takes {@code fromMap}'s
     * list branch, which rebuilds the list element-wise. Drives the compiled emitted class: the
     * value graphql-java's coercing put in the map comes out of the accessor equal.
     */
    @Test
    void listScalarComponent_fromMapRoundTripsTheList() throws Exception {
        var tags = List.of("drama", "comedy");
        assertThat(readBack("TagListFilter", tags)).isEqualTo(tags);
        assertThat(readBack("TagListFilter", null)).isNull();
    }

    @Test
    void arrayScalarComponent_fromMapRoundTripsTheArray() throws Exception {
        var tags = new String[] {"drama", "comedy"};
        assertThat((String[]) readBack("ArrayHolderFilter", tags)).containsExactly("drama", "comedy");
    }

    @Test
    void sdlListOfArrayScalar_fromMapRoundTripsEachArray() throws Exception {
        var batch = List.of(new String[] {"a"}, new String[] {"b", "c"});
        @SuppressWarnings("unchecked")
        var read = (List<String[]>) readBack("TagsBatch", batch);
        assertThat(read).hasSize(2);
        assertThat(read.get(0)).containsExactly("a");
        assertThat(read.get(1)).containsExactly("b", "c");
    }

    private static Class<?> input(String typeName) throws Exception {
        return harness.load(DEFAULT_OUTPUT_PACKAGE + ".inputs." + typeName);
    }

    /** The declared type of {@code typeName}'s {@code tags} accessor on the compiled class. */
    private static Type accessorType(String typeName) throws Exception {
        return input(typeName).getMethod("tags").getGenericReturnType();
    }

    /** What the compiled {@code typeName.fromMap} with {@code tags -> value} reads back. */
    private static Object readBack(String typeName, Object value) throws Exception {
        var cls = input(typeName);
        Map<String, Object> in = new HashMap<>();
        in.put("tags", value);
        Object record = cls.getMethod("fromMap", Map.class).invoke(null, in);
        return cls.getMethod("tags").invoke(record);
    }
}
