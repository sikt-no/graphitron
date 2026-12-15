package no.sikt.graphitron.rewrite;

import graphql.language.FieldDefinition;
import graphql.language.InterfaceTypeDefinition;
import graphql.language.ListType;
import graphql.language.NonNullType;
import graphql.language.ObjectTypeDefinition;
import graphql.language.Type;
import graphql.language.TypeDefinition;
import graphql.schema.FieldCoordinates;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.model.test.CorpusDocuments;
import no.sikt.graphitron.rewrite.classifieddsl.ClassifiedHarness;
import no.sikt.graphitron.rewrite.generators.GeneratorCoverageTest;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.rewrite.model.Target;
import no.sikt.graphitron.rewrite.model.TargetShape;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The wrapper-algebra invariant, made executable rather than prose.
 *
 * <p>The pivot keeps cardinality as a <em>wrapper bound to an endpoint</em>, never a free
 * {@code One} / {@code Many} enum: the {@link Target} arm is the field's output cardinality. This
 * test pins the algebra the {@code target} axis encodes (the wrapper algebra), walking every field the
 * spec-by-example corpus demonstrates ({@link CorpusDocuments}), the same corpus-mirror shape
 * {@link SourceShapeProjectionTest} uses for the source-shape projection.
 *
 * <p>The target wrapper is cross-checked against an <em>independent</em> source of truth rather
 * than against the producer that built the arm ({@link #targetWrapperEqualsTheFieldsOwnOutputWrapper()}):
 * {@code target.wrapper} equals the field's own GraphQL output wrapper. The independent truth is the
 * field's return type read straight off the parsed SDL ({@link TypeDefinitionRegistry}), <em>not</em>
 * the {@link OutputField#target()} switch the model builds. Connections are the one principled
 * asymmetry and are excluded from this mirror: a native Relay connection (SDL {@code FooConnection},
 * non-list) and an {@code @asConnection}-promoted field (SDL {@code [Foo]}, list) both collapse to
 * {@code Single(Connection(...))}, their many-ness riding the {@code edges} / {@code nodes} fields, so
 * they are governed by the decomposition law ({@link #connectionTargetIsAlwaysSingleWrapped()}) rather
 * than the SDL-list mirror.
 */
@PipelineTier
class WrapperAlgebraTest {

    /**
     * The scalar-projection leaves whose {@link OutputField#target()} is built via
     * {@link OutputField#single} and therefore <em>does not model output cardinality</em>: the column
     * family and the errors-list field. These leaves carry no return wrapper, so the read
     * (list or not) lands straight off the source and {@code Single} is the faithful default
     * (see {@link OutputField#single}). They are excluded from the SDL-list mirror and instead
     * pinned as always-{@code Single}; a leaf that gains a wrapper slot exits this set and
     * obeys the mirror.
     */
    private static final Set<Class<?>> CARDINALITY_NOT_MODELED = Set.of(
        no.sikt.graphitron.rewrite.model.ChildField.ColumnBackedField.class,
        no.sikt.graphitron.rewrite.model.ChildField.ColumnBackedReferenceField.class,
        no.sikt.graphitron.rewrite.model.ChildField.ParticipantColumnReferenceField.class,
        no.sikt.graphitron.rewrite.model.ChildField.ErrorsField.class);

    @Test
    void targetWrapperEqualsTheFieldsOwnOutputWrapper() {
        var observedWrappers = new HashSet<Class<?>>();
        for (var example : CorpusDocuments.documents()) {
            var registry = TestSchemaHelper.parseRegistryWithPrelude(example.sdl());
            var schema = ClassifiedHarness.classify(example.sdl()).schema();
            schema.fields().forEach((coord, field) -> {
                if (!(field instanceof OutputField out)) return;
                // Connections do not obey the SDL-list mirror; they are governed by the decomposition
                // law in connectionTargetIsAlwaysSingleWrapped instead (see class javadoc).
                if (out.target().shape() instanceof TargetShape.Connection) return;
                var declaredList = graphqlReturnsList(registry, coord);
                if (declaredList.isEmpty()) return; // synthesised coordinate with no SDL field (e.g. Relay edges)
                observedWrappers.add(out.target().getClass());
                if (CARDINALITY_NOT_MODELED.contains(field.getClass())) {
                    assertThat(out.target())
                        .as("%s: a scalar-projection leaf does not model output cardinality, so its "
                            + "target() is the faithful Single even when the GraphQL type is a list", coord)
                        .isInstanceOf(Target.Single.class);
                } else {
                    assertThat(out.target() instanceof Target.List)
                        .as("%s: a cardinality-modelling non-connection target() must be a List arm iff "
                            + "the field's GraphQL return type is a list", coord)
                        .isEqualTo(declaredList.get());
                }
            });
        }
        assertThat(observedWrappers)
            .as("the corpus must exercise both target wrapper arms for the mirror to be meaningful")
            .containsExactlyInAnyOrder(Target.Single.class, Target.List.class);
    }

    @Test
    void cardinalityNotModeledSetListsOnlyRealLeaves() {
        var leaves = GeneratorCoverageTest.sealedLeaves(no.sikt.graphitron.rewrite.model.GraphitronField.class);
        assertThat(CARDINALITY_NOT_MODELED)
            .as("the cardinality-not-modelled exemption must only name real GraphitronField leaves, so it "
                + "cannot rot into a stale escape hatch")
            .allMatch(leaves::contains);
    }

    @Test
    void connectionTargetIsAlwaysSingleWrapped() {
        var sawConnection = false;
        for (var example : CorpusDocuments.documents()) {
            var schema = ClassifiedHarness.classify(example.sdl()).schema();
            for (var entry : schema.fields().entrySet()) {
                if (!(entry.getValue() instanceof OutputField out)) continue;
                if (out.target().shape() instanceof TargetShape.Connection) {
                    sawConnection = true;
                    assertThat(out.target())
                        .as("%s: a Connection target is the decomposition of the fused TableConnection "
                            + "mapping — Single(Connection(...)), its many-ness on edges/nodes, never a List arm",
                            entry.getKey())
                        .isInstanceOf(Target.Single.class);
                }
            }
        }
        assertThat(sawConnection)
            .as("the corpus must demonstrate a Connection target for the decomposition law to be meaningful")
            .isTrue();
    }

    /**
     * Whether the field at {@code coord} returns a GraphQL list, read directly off the parsed SDL (the
     * independent truth for the target-wrapper mirror). {@link Optional#empty()} when the coordinate has
     * no SDL field definition (a synthesised coordinate), so the caller skips it rather than asserting.
     */
    private static Optional<Boolean> graphqlReturnsList(TypeDefinitionRegistry registry, FieldCoordinates coord) {
        return Optional.ofNullable(registry.types().get(coord.getTypeName()))
            .flatMap(t -> fieldDefinitions(t).stream()
                .filter(f -> f.getName().equals(coord.getFieldName()))
                .findFirst())
            .map(f -> unwrapsToList(f.getType()));
    }

    private static List<FieldDefinition> fieldDefinitions(TypeDefinition<?> type) {
        if (type instanceof ObjectTypeDefinition o) return o.getFieldDefinitions();
        if (type instanceof InterfaceTypeDefinition i) return i.getFieldDefinitions();
        return List.of();
    }

    /** Unwrap any leading {@code NonNull} and report whether the underlying type node is a list. */
    private static boolean unwrapsToList(Type<?> type) {
        if (type instanceof NonNullType nn) return unwrapsToList(nn.getType());
        return type instanceof ListType;
    }
}
